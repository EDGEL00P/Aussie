package com.aussie.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Sign-in for YouTube, through YouTube's own TV device-code grant - the same
 * flow youtube.com/activate drives, not a Google Cloud consent screen. The
 * client id/secret are read from the public youtube.com/tv page, which
 * allowlists them for the TV scopes, so no developer OAuth project or app
 * verification is needed. The grant returns a refresh token that [TubeSession]
 * keeps and spends as a Bearer on InnerTube calls ([TubeAccount]).
 */
object TubeAuth {

    private const val OAUTH_DEVICE = "https://www.youtube.com/o/oauth2/device/code"
    private const val OAUTH_TOKEN = "https://www.youtube.com/o/oauth2/token"
    private const val OAUTH_REVOKE = "https://www.youtube.com/o/oauth2/revoke"
    private const val TV_PAGE = "https://www.youtube.com/tv"
    private const val SCOPE_TV =
        "http://gdata.youtube.com https://www.googleapis.com/auth/youtube-paid-content"
    private const val GRANT_DEVICE = "http://oauth.net/grant_type/device/1.0"
    private const val UA_TV_TIZEN =
        "Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 " +
            "(KHTML, like Gecko) Version/2.4.0 TV Safari/538.1"

    private data class OAuthClient(val id: String, val secret: String)

    @Volatile private var cached: OAuthClient? = null
    private val clientLock = Mutex()

    private fun String.unescape(): String =
        replace("\\/", "/").replace("\\u0026", "&").replace("\\u003d", "=")

    private const val CLIENT_ID_PATTERN = "\"?clientId\"?\\s*:\\s*\"([^\"]+\\.apps\\.googleusercontent\\.com)\""
    private val CLIENT_FORWARD_KNOWN = Regex("$CLIENT_ID_PATTERN\\s*,\\s*\"?(?:clientSecret|u)\"?\\s*:\\s*\"([^\"]+)\"")
    private val CLIENT_FORWARD_ANY = Regex("$CLIENT_ID_PATTERN\\s*,\\s*\"?([$\\w]+)\"?\\s*:\\s*\"([^\"]+)\"")
    private val CLIENT_REVERSED = Regex("\"?(?:clientSecret|u)\"?\\s*:\\s*\"([^\"]+)\"\\s*,\\s*$CLIENT_ID_PATTERN")
    private val BASE_JS_SRC_1 = Regex("<script[^>]+id=\"base-js\"[^>]+src=\"([^\"]+)\"")
    private val BASE_JS_SRC_2 = Regex("<script[^>]+src=\"([^\"]+)\"[^>]+id=\"base-js\"")

    /**
     * Writes the client id and secret the way SmartTube and YouTube.js read it:
     * the first client on the page, with whatever key the bundle gives the
     * secret that follows it (`u`, `clientSecret`, or any minified name).
     */
    internal fun extractClient(raw: String): Pair<String, String>? {
        // The secret after the id: a known key first, then any key at all.
        CLIENT_FORWARD_KNOWN.find(raw)?.let { m ->
            val secret = m.groupValues[2]
            if (secret.isNotBlank()) return m.groupValues[1].unescape() to secret.unescape()
        }
        CLIENT_FORWARD_ANY.find(raw)?.let { m ->
            val secret = m.groupValues[3]
            if (secret.isNotBlank()) return m.groupValues[1].unescape() to secret.unescape()
        }
        // Older builds quoted their keys and wrote the secret first.
        val reversed = CLIENT_REVERSED.find(raw)
        val secret = reversed?.groupValues?.get(1) ?: return null
        if (secret.isBlank()) return null
        return reversed.groupValues[2].unescape() to secret.unescape()
    }

    private suspend fun resolveClient(): OAuthClient? {
        cached?.let { return it }
        return clientLock.withLock {
            cached?.let { return@withLock it }
            val page = attempt {
                Net.get(TV_PAGE, mapOf("User-Agent" to UA_TV_TIZEN, "Accept-Language" to "en-US,en;q=0.9"))
            }.getOrNull() ?: return@withLock null
            val onPage = extractClient(page)
            // The page keeps its code in a separate base bundle; the client usually sits there.
            val bundle = if (onPage == null) {
                val src = BASE_JS_SRC_1.find(page)?.groupValues?.get(1)
                    ?: BASE_JS_SRC_2.find(page)?.groupValues?.get(1)
                val resolvedSrc = src?.unescape()?.let { raw ->
                    when {
                        raw.startsWith("http://", true) || raw.startsWith("https://", true) -> raw
                        raw.startsWith("//") -> "https:$raw"
                        raw.startsWith("/") -> "https://www.youtube.com$raw"
                        else -> "https://www.youtube.com/$raw"
                    }
                }
                if (resolvedSrc == null) null else attempt {
                    Net.get(resolvedSrc, mapOf("User-Agent" to UA_TV_TIZEN), timeoutMs = 30_000)
                }.getOrNull()
            } else null
            (onPage ?: bundle?.let { extractClient(it) })?.let { (id, secret) ->
                OAuthClient(id, secret).also { cached = it }
            }
        }
    }

    /**
     * One OAuth body, sent the way TV clients send it: JSON. Should Google's
     * endpoint refuse that encoding, the same fields go again as a form, so
     * either works. An answer that is an OAuth error at all was understood.
     */
    private suspend fun oauthPost(url: String, fields: Map<String, String>): String {
        val json = JSONObject().apply { fields.forEach { (key, value) -> put(key, value) } }.toString().toByteArray()
        try {
            return Net.request("POST", url, mapOf("Content-Type" to "application/json"), json, 25_000)
        } catch (e: HttpStatusException) {
            val understood = errorOf(e.detail) != null || e.code == 429 || e.code >= 500
            if (understood) throw e
            return Net.postForm(url, fields)
        }
    }

    /** Asks Google to retire a token. Failure is silent: the local session is cleared regardless. */
    suspend fun revoke(token: String) = withContext(Dispatchers.IO) {
        attempt {
            Net.request(
                "POST",
                OAUTH_REVOKE + "?token=" + java.net.URLEncoder.encode(token, "UTF-8"),
                mapOf("Content-Type" to "application/x-www-form-urlencoded"),
                ByteArray(0),
                10_000,
            )
        }
    }

    // ---- Step 1: begin ----

    data class DeviceCode(
        val deviceCode: String,
        val userCode: String,
        val verifyUrl: String,
        /** URL to put in the QR: lands straight on the approval screen with the code attached. */
        val scanUrl: String,
        val expiresInSec: Long,
        val intervalSec: Long,
    )

    suspend fun beginLogin(): DeviceCode? = withContext(Dispatchers.IO) {
        val oauth = resolveClient() ?: return@withContext null
        val text = attempt {
            oauthPost(
                OAUTH_DEVICE,
                mapOf(
                    "client_id" to oauth.id,
                    "scope" to SCOPE_TV,
                    "device_id" to java.util.UUID.randomUUID().toString(),
                    "device_model" to "ytlr::",
                ),
            )
        }.getOrNull() ?: return@withContext null
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return@withContext null
        val deviceCode = o.strOrNull("device_code") ?: return@withContext null
        val userCode = o.str("user_code")
        val verifyUrl = o.strOrNull("verification_url")
            ?: "https://www.youtube.com/activate"
        val sep = if ('?' in verifyUrl) '&' else '?'
        val scanUrl = o.strOrNull("verification_url_complete")
            ?: o.strOrNull("verification_url_with_code")
            ?: if (userCode.isNotBlank()) {
                "$verifyUrl${sep}user_code=${java.net.URLEncoder.encode(userCode, "UTF-8")}"
            } else verifyUrl
        DeviceCode(
            deviceCode = deviceCode,
            userCode = userCode,
            verifyUrl = verifyUrl,
            scanUrl = scanUrl,
            expiresInSec = o.optLong("expires_in", 1800L),
            intervalSec = o.optLong("interval", 5L).coerceAtLeast(1L),
        )
    }

    // ---- Step 2: poll ----

    sealed interface LoginPoll {
        data class Granted(val refreshToken: String) : LoginPoll
        /** Not approved yet; poll again after the interval. */
        data object Pending : LoginPoll
        /** Google asked for a slower poll; grow the interval. */
        data object SlowDown : LoginPoll
        /** The viewer turned the request down on the other device. */
        data object Denied : LoginPoll
        /** No OAuth client could be resolved; no code can ever be approved. */
        data object NoClient : LoginPoll
        /** The code or client was rejected; waiting longer will not help. */
        data object Rejected : LoginPoll
        /** Network or an unexpected answer; a code already approved must survive this. */
        data object Retry : LoginPoll
    }

    // Waiting longer can never help: Google's terminal answers for the device flow
    // and the token endpoint, org refusals included.
    private val TERMINAL = setOf(
        "invalid_client", "invalid_grant", "expired_token", "invalid_request",
        "unsupported_grant_type", "admin_policy_enforced", "org_internal",
    )

    private fun errorOf(text: String?): String? =
        text?.let { Regex("\"error\"\\s*:\\s*\"([^\"]+)\"").find(it)?.groupValues?.getOrNull(1) }

    suspend fun pollLogin(deviceCode: String): LoginPoll = withContext(Dispatchers.IO) {
        val oauth = resolveClient() ?: return@withContext LoginPoll.NoClient
        val body = try {
            oauthPost(
                OAUTH_TOKEN,
                mapOf(
                    "client_id" to oauth.id,
                    "client_secret" to oauth.secret,
                    "code" to deviceCode,
                    "grant_type" to GRANT_DEVICE,
                ),
            )
        } catch (e: HttpStatusException) {
            // Google answers pending/slow_down/denied with a 4xx carrying a JSON `error`.
            return@withContext when (val err = errorOf(e.detail)) {
                "authorization_pending" -> LoginPoll.Pending
                "slow_down" -> LoginPoll.SlowDown
                "access_denied" -> LoginPoll.Denied
                else -> {
                    if (err == "invalid_client") cached = null
                    if (err in TERMINAL) LoginPoll.Rejected else LoginPoll.Retry
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            return@withContext LoginPoll.Retry
        }
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return@withContext LoginPoll.Retry
        val refresh = o.str("refresh_token")
        val err = o.strOrNull("error") ?: errorOf(body)
        // A grant with no refresh token can't outlive the hour; treat as failure so the
        // UI doesn't report success and then silently lose the session.
        when {
            o.str("access_token").isNotBlank() && refresh.isNotBlank() -> LoginPoll.Granted(refresh)
            err == "authorization_pending" -> LoginPoll.Pending
            err == "slow_down" -> LoginPoll.SlowDown
            err == "access_denied" -> LoginPoll.Denied
            err in TERMINAL -> {
                if (err == "invalid_client") cached = null
                LoginPoll.Rejected
            }
            else -> LoginPoll.Retry
        }
    }

    // ---- Refresh ----

    /** Permanent OAuth rejection (revoked grant or dead client). Retrying can never succeed. */
    class OAuthRejectedException(message: String) : Exception(message)

    private val PERMANENT_REFRESH =
        setOf("invalid_grant", "unauthorized_client", "invalid_scope")

    /** Exchanges a refresh token for (accessToken, expiresInSeconds), or null to retry later. */
    suspend fun accessToken(refreshToken: String): Pair<String, Long>? = withContext(Dispatchers.IO) {
        // Retry once on invalid_client after re-scraping the TV client credentials,
        // so a rotated YouTube TV secret never wipes out a valid user refresh token.
        for (attemptIdx in 0..1) {
            val oauth = resolveClient() ?: return@withContext null
            val body = try {
                oauthPost(
                    OAUTH_TOKEN,
                    mapOf(
                        "client_id" to oauth.id,
                        "client_secret" to oauth.secret,
                        "refresh_token" to refreshToken,
                        "grant_type" to "refresh_token",
                    ),
                )
            } catch (e: HttpStatusException) {
                val err = errorOf(e.detail)
                if (err == "invalid_client") {
                    cached = null
                    if (attemptIdx == 0) continue
                    return@withContext null
                }
                // Only Google's named permanent errors end the stored grant; a 4xx from a
                // rate limit or a bad form leaves the refresh token in place for a later try.
                if (err in PERMANENT_REFRESH) throw OAuthRejectedException("token refresh $err")
                return@withContext null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                return@withContext null
            }
            val o = runCatching { JSONObject(body) }.getOrNull() ?: return@withContext null
            val token = o.strOrNull("access_token") ?: return@withContext null
            return@withContext token to o.optLong("expires_in", 3600L).coerceAtLeast(300L)
        }
        null
    }
}
