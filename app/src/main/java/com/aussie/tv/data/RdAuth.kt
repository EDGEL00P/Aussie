package com.aussie.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class RdDevice(
    val deviceCode: String,
    val userCode: String,
    val verificationUrl: String,
    val intervalSeconds: Int,
    val expiresInSeconds: Int,
)

/** The user-bound OAuth client the open-source device flow hands out. */
data class RdCredentials(val clientId: String, val clientSecret: String)

data class RdTokens(val access: String, val refresh: String, val expiresInSeconds: Long)

/**
 * Real-Debrid device authorization, its open-source flow: the TV shows a code,
 * the user approves at real-debrid.com/device, and the app receives an
 * OAuth token pair plus a client bound to that one account. The refresh token
 * is the durable secret; the access token is kept in [Prefs.rdKey] and
 * refreshed by [DebridRepository] when it ages out. A hand-pasted private API
 * token still works and simply has no refresh token.
 */
object RdAuth {

    private const val OAUTH = "https://api.real-debrid.com/oauth/v2"

    /** Real-Debrid's shared open-source client (scopes: unrestrict, torrents, downloads, user). */
    const val PUBLIC_CLIENT = "X245A4XAIBGVM"

    private const val DEVICE_GRANT = "http://oauth.net/grant_type/device/1.0"

    /** Step 1: a device code, and a request for credentials bound to whoever approves it. */
    suspend fun start(): RdDevice = withContext(Dispatchers.IO) {
        val text = Net.get("$OAUTH/device/code?client_id=$PUBLIC_CLIENT&new_credentials=yes")
        parseDevice(text)
    }

    internal fun parseDevice(text: String): RdDevice {
        val o = JSONObject(text)
        val deviceCode = o.str("device_code")
        val userCode = o.str("user_code")
        if (deviceCode.isBlank() || userCode.isBlank()) {
            throw java.io.IOException("Real-Debrid returned an empty pairing code.")
        }
        return RdDevice(
            deviceCode = deviceCode,
            userCode = userCode,
            verificationUrl = o.str("verification_url").ifBlank { "https://real-debrid.com/device" },
            intervalSeconds = o.optInt("interval", 5).coerceIn(1, 30),
            expiresInSeconds = o.optInt("expires_in", 600).coerceIn(60, 3600),
        )
    }

    /** Step 2: pick up the client credentials created for the account that approved the code. */
    suspend fun credentials(deviceCode: String): RdCredentials = withContext(Dispatchers.IO) {
        val text = Net.get(
            "$OAUTH/device/credentials?client_id=$PUBLIC_CLIENT&code=" +
                java.net.URLEncoder.encode(deviceCode, "UTF-8"),
        )
        parseCredentials(text)
    }

    internal fun parseCredentials(text: String): RdCredentials {
        val o = JSONObject(text)
        val clientId = o.str("client_id")
        val clientSecret = o.str("client_secret")
        if (clientId.isBlank() || clientSecret.isBlank()) {
            throw java.io.IOException("Real-Debrid didn't hand out its sign-in credentials.")
        }
        return RdCredentials(clientId, clientSecret)
    }

    /**
     * Step 3: poll until authorized. Returns null while the user hasn't acted
     * yet; throws [HttpStatusException] with code 429 on slow_down so callers
     * can widen their interval.
     */
    suspend fun poll(deviceCode: String, creds: RdCredentials): RdTokens? =
        withContext(Dispatchers.IO) {
            token(
                mapOf(
                    "client_id" to creds.clientId,
                    "client_secret" to creds.clientSecret,
                    "code" to deviceCode,
                    "grant_type" to DEVICE_GRANT,
                ),
            )
        }

    internal fun refreshForm(refreshToken: String, creds: RdCredentials): Map<String, String> = mapOf(
        "client_id" to creds.clientId,
        "client_secret" to creds.clientSecret,
        "refresh_token" to refreshToken,
        "grant_type" to "refresh_token",
    )

    /** Exchange a refresh token for a fresh access/refresh pair. Null once the sign-in is gone. */
    suspend fun refresh(refreshToken: String, creds: RdCredentials): RdTokens? =
        withContext(Dispatchers.IO) {
            token(refreshForm(refreshToken, creds), previousRefresh = refreshToken)
        }

    private suspend fun token(form: Map<String, String>, previousRefresh: String = ""): RdTokens? {
        val text = try {
            Net.postForm("$OAUTH/token", form)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: HttpStatusException) {
            if (e.code == 429 || e.detail.contains("slow_down", true)) throw e
            // Pending polls answer 400 with authorization_pending; a refresh that
            // answers 400/401 means the token is spent or revoked and is reported
            // as null so callers can ask for a fresh sign-in.
            if (e.detail.contains("authorization_pending", true)) return null
            if (previousRefresh.isNotBlank() && e.code in setOf(400, 401)) return null
            throw e
        }
        return parseTokens(text, previousRefresh)
    }

    internal fun parseTokens(text: String, previousRefresh: String = ""): RdTokens? {
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (o.str("error").contains("authorization_pending", true)) return null
        val access = o.str("access_token")
        if (access.isBlank()) return null
        return RdTokens(access, o.str("refresh_token").ifBlank { previousRefresh }, o.optLong("expires_in", 604_800L))
    }
}
