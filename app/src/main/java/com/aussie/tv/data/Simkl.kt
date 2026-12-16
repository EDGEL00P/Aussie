package com.aussie.tv.data

import com.aussie.tv.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder

data class SimklDeviceCode(
    val deviceCode: String,
    val userCode: String,
    /** Opens the approval page with the code already filled in. */
    val verificationUrl: String,
    val expiresIn: Int,
    val interval: Int,
)

data class SimklTokens(val access: String, val refresh: String)

/** Simkl refused the refresh token too: the viewer must pair again. */
class SimklExpiredException : java.io.IOException("Simkl sign-in expired. Pair again in Options.")

/**
 * Simkl (api.simkl.org), AUTH V2.
 *
 * The TV signs in with the device flow: it shows a code, the viewer approves it
 * on their phone at simkl.com/pin, and the TV polls for tokens. No client secret
 * is involved. Access tokens last 7 days and refresh tokens 180, so every call
 * goes through [call], which trades the refresh token once on a 401.
 *
 * Every request carries client_id, app-name and app-version, as Simkl requires.
 */
object Simkl {

    private const val API = "https://api.simkl.com"
    private const val APP = "aussie-tv"

    // ------------------------------------------------------------ sign-in

    suspend fun requestDeviceCode(clientId: String): SimklDeviceCode = withContext(Dispatchers.IO) {
        val text = Net.postForm(
            "$API/oauth2/device",
            mapOf("client_id" to clientId, "scope" to "media:read media:write"),
            headers(),
        )
        parseDeviceCode(text)
    }

    /**
     * One poll. Returns tokens once approved, null while the viewer has not
     * acted. [onSlowDown] is called when Simkl asks for a longer interval.
     * A refusal is never signalled, so the caller must stop at expiresIn.
     */
    suspend fun pollTokens(clientId: String, deviceCode: String, onSlowDown: () -> Unit = {}): SimklTokens? =
        withContext(Dispatchers.IO) {
            val text = try {
                Net.postForm(
                    "$API/oauth2/token",
                    mapOf(
                        "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
                        "client_id" to clientId,
                        "device_code" to deviceCode,
                    ),
                    headers(),
                )
            } catch (e: HttpStatusException) {
                when {
                    e.detail.contains("authorization_pending", ignoreCase = true) -> return@withContext null
                    e.detail.contains("slow_down", ignoreCase = true) -> { onSlowDown(); return@withContext null }
                    else -> throw e
                }
            }
            parseTokens(text, previousRefresh = "")
        }

    suspend fun refresh(prefs: Prefs): SimklTokens? = withContext(Dispatchers.IO) {
        val refresh = prefs.simklRefreshToken
        if (refresh.isBlank() || prefs.simklClientId.isBlank()) return@withContext null
        val text = try {
            Net.postForm(
                "$API/oauth2/token",
                mapOf("grant_type" to "refresh_token", "client_id" to prefs.simklClientId, "refresh_token" to refresh),
                headers(),
            )
        } catch (e: HttpStatusException) {
            // 400/401: the refresh token is spent or revoked. Anything else
            // (offline, 5xx) keeps the tokens so a later call can try again.
            if (e.code == 400 || e.code == 401) return@withContext null
            throw e
        }
        parseTokens(text, previousRefresh = refresh)
    }

    // ------------------------------------------------------------ session

    private val lock = Mutex()
    @Volatile private var save: (SimklTokens) -> Unit = {}
    @Volatile private var clear: () -> Unit = {}
    @Volatile private var replaced: String? = null
    @Volatile private var latest: SimklTokens? = null

    /** Called once by the UI with the settings store's writers. */
    fun install(save: (SimklTokens) -> Unit, clear: () -> Unit) {
        this.save = save
        this.clear = clear
    }

    suspend fun <T> call(prefs: Prefs, block: suspend (Prefs) -> T): T {
        val fresh0 = latest
        val used = if (fresh0 != null && prefs.simklAccessToken == replaced) {
            prefs.copy(simklAccessToken = fresh0.access, simklRefreshToken = fresh0.refresh)
        } else prefs
        try {
            return block(used)
        } catch (error: HttpStatusException) {
            // A 401 is only worth a refresh when a token was sent: with none, or
            // when Simkl says the token itself is what it wants, that is the caller's problem.
            val noToken = used.simklAccessToken.isBlank() || error.detail.contains("user_token_required", true)
            if (error.code != 401 || noToken) throw error
        }
        val fresh = lock.withLock {
            val known = latest
            if (known != null && replaced == used.simklAccessToken) known
            else {
                val next = refresh(used) ?: run {
                    replaced = null
                    latest = null
                    clear()
                    throw SimklExpiredException()
                }
                replaced = used.simklAccessToken
                latest = next
                save(next)
                next
            }
        }
        return block(used.copy(simklAccessToken = fresh.access, simklRefreshToken = fresh.refresh))
    }

    // ------------------------------------------------------------ calls

    /** The signed-in account: GET /users/settings. */
    suspend fun settings(prefs: Prefs): String = Net.get(url("/users/settings", prefs.simklClientId), authHeaders(prefs))

    /**
     * Sends one scrobble event. Simkl wants one call per player action and no
     * progress heartbeat, so callers skip their periodic updates for Simkl.
     */
    suspend fun scrobble(prefs: Prefs, identity: TraktScrobbler.Identity, state: String, progress: Float): Boolean =
        withContext(Dispatchers.IO) {
            // Simkl knows a title by IMDb or TMDB only.
            if (!prefs.hasSimkl || !identity.valid) return@withContext false
            if (identity.imdbId == null && (identity.tmdbId == null || identity.tmdbId <= 0)) return@withContext false
            val action = when (state) {
                "pause" -> "pause"
                "stop" -> "stop"
                else -> "start"
            }
            try {
                // Through the session, so a lapsed token is refreshed first.
                call(prefs) { fresh ->
                    Net.request(
                        "POST",
                        url("/scrobble/$action", fresh.simklClientId),
                        authHeaders(fresh) + ("Content-Type" to "application/json"),
                        scrobbleBody(identity, progress).toString().toByteArray(),
                    )
                }
            } catch (e: HttpStatusException) {
                when {
                    // 409: Simkl already has this one, a second stop within the hour.
                    e.code == 409 && action == "stop" -> return@withContext true
                    // Simkl locks scrobbling for 20 s after a burst: nothing was recorded.
                    e.code == 400 && e.detail.contains("RATE_LIMIT", true) -> return@withContext false
                    else -> throw e
                }
            }
            true
        }

    // ------------------------------------------------------------ parsing (unit-tested)

    internal fun parseDeviceCode(text: String): SimklDeviceCode {
        val o = JSONObject(text)
        val deviceCode = o.str("device_code")
        val code = o.str("user_code")
        if (deviceCode.isBlank() || code.isBlank()) throw java.io.IOException("Simkl returned an empty device code.")
        val plain = o.str("verification_uri").ifBlank { "https://simkl.com/pin" }
        return SimklDeviceCode(
            deviceCode = deviceCode,
            userCode = code,
            verificationUrl = o.str("verification_uri_complete").ifBlank { plain },
            expiresIn = o.optInt("expires_in", 900).coerceIn(60, 3600),
            interval = o.optInt("interval", 5).coerceAtLeast(1),
        )
    }

    internal fun parseTokens(text: String, previousRefresh: String): SimklTokens? {
        val o = JSONObject(text)
        val access = o.str("access_token")
        if (access.isBlank()) return null
        return SimklTokens(access, o.str("refresh_token").ifBlank { previousRefresh })
    }

    internal fun scrobbleBody(identity: TraktScrobbler.Identity, progress: Float): JSONObject {
        val ids = JSONObject()
        identity.tmdbId?.takeIf { it > 0 }?.let { ids.put("tmdb", it) }
        identity.imdbId?.let { ids.put("imdb", it) }
        // No numeric Trakt id: Simkl takes only a Trakt slug there, and a number is a 404.
        val body = JSONObject()
        if (identity.mediaType == "movie") {
            body.put("movie", JSONObject().put("ids", ids))
        } else {
            body.put("show", JSONObject().put("ids", ids))
            body.put("episode", JSONObject().put("season", identity.season).put("number", identity.episode))
        }
        // A float from 0 to 100 with at most two decimals.
        body.put("progress", Math.round(progress.coerceIn(0f, 100f) * 100) / 100.0)
        return body
    }

    // ------------------------------------------------------------ plumbing

    private fun url(path: String, clientId: String): String =
        "$API$path?client_id=${URLEncoder.encode(clientId, "UTF-8")}&app-name=$APP&app-version=${BuildConfig.VERSION_NAME}"

    private fun headers(): Map<String, String> = mapOf("User-Agent" to "$APP/${BuildConfig.VERSION_NAME}")

    private fun authHeaders(prefs: Prefs): Map<String, String> =
        headers() + ("Authorization" to "Bearer ${prefs.simklAccessToken}")
}
