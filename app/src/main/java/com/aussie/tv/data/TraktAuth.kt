package com.aussie.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class TraktDeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUrl: String,
    val expiresIn: Int,
    val interval: Int,
)

data class TraktTokens(
    val access: String,
    val refresh: String,
    val expiresIn: Long = 604_800L,
)

object TraktAuth {

    private const val AUTH = "https://auth.trakt.tv"

    /** Trakt wants the API key and its version on every request, sign-in included. */
    private fun headers(clientId: String) = mapOf(
        "Content-Type" to "application/json",
        "trakt-api-key" to clientId,
        "trakt-api-version" to "2",
    )

    /** Step 1: ask Trakt for a device code the user enters on their phone. */
    suspend fun requestDeviceCode(clientId: String): TraktDeviceCode =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("client_id", clientId).toString()
            val text = Net.request(
                "POST", "$AUTH/oauth/device/code",
                headers(clientId),
                body.toByteArray(),
            )
            val o = JSONObject(text)
            val deviceCode = o.str("device_code")
            val userCode = o.str("user_code")
            if (deviceCode.isBlank() || userCode.isBlank()) {
                throw java.io.IOException("Trakt returned an empty device code.")
            }
            TraktDeviceCode(
                deviceCode = deviceCode,
                userCode = userCode,
                verificationUrl = o.str("verification_url").ifBlank { "https://auth.trakt.tv/activate" },
                expiresIn = o.optInt("expires_in", 600).coerceIn(60, 3600),
                interval = o.optInt("interval", 5).coerceIn(1, 30),
            )
        }

    /**
     * Step 2: poll until authorized. Returns null while the user hasn't acted
     * yet; callers should wait [TraktDeviceCode.interval] seconds between calls.
     */
    suspend fun pollTokens(clientId: String, deviceCode: String): TraktTokens? =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("code", deviceCode)
                .put("client_id", clientId)
                .toString()
            val text = try {
                Net.request(
                    "POST", "$AUTH/oauth/device/token",
                    headers(clientId),
                    body.toByteArray(),
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: HttpStatusException) {
                // 429 or slow_down asks for a slower poll: surface so the caller increases its interval.
                if (e.code == 429 || e.detail.contains("slow_down", true)) throw e
                // Trakt answers HTTP 400 (empty body) while pending.
                // 404/409/410/418 are terminal errors (invalid, already used, expired, denied).
                if (e.code == 400 || e.detail.contains("authorization_pending", true)) {
                    return@withContext null
                }
                throw e
            } catch (e: Exception) {
                if (e.message.orEmpty().contains("authorization_pending", true)) {
                    return@withContext null
                }
                throw e
            }
            val o = JSONObject(text)
            val access = o.str("access_token")
            if (access.isBlank()) null
            else TraktTokens(access, o.str("refresh_token"), o.optLong("expires_in", 604_800L))
        }

    /** Exchange a refresh token for a fresh access/refresh pair. */
    suspend fun refresh(prefs: Prefs): TraktTokens? = withContext(Dispatchers.IO) {
        val refresh = prefs.traktRefreshToken
        if (refresh.isBlank() || prefs.traktClientId.isBlank()) return@withContext null
        val body = JSONObject()
            .put("refresh_token", refresh)
            .put("client_id", prefs.traktClientId)
            .put("grant_type", "refresh_token")
            // The client secret is deprecated on this flow: sent only where one was entered.
            .apply { prefs.traktClientSecret.takeIf { it.isNotBlank() }?.let { put("client_secret", it) } }
            .toString()
        val text = try {
            Net.request(
                "POST", "$AUTH/oauth/token",
                headers(prefs.traktClientId),
                body.toByteArray(),
            )
        } catch (e: HttpStatusException) {
            // 400/401: the refresh token is spent or revoked, so the sign-in is
            // gone. Anything else (offline, 5xx) is thrown so the caller keeps
            // the tokens and tries again later instead of signing the viewer out.
            if (e.code == 400 || e.code == 401) return@withContext null
            throw e
        }
        val o = JSONObject(text)
        val access = o.str("access_token")
        if (access.isBlank()) null
        else TraktTokens(access, o.str("refresh_token").ifBlank { refresh }, o.optLong("expires_in", 604_800L))
    }
}
