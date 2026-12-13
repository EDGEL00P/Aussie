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
            TraktDeviceCode(
                deviceCode = o.str("device_code"),
                userCode = o.str("user_code"),
                verificationUrl = o.str("verification_url").ifBlank { "https://auth.trakt.tv/activate" },
                expiresIn = o.optInt("expires_in", 600),
                interval = o.optInt("interval", 5).coerceAtLeast(1),
            )
        }

    /**
     * Step 2: poll until authorized. Returns null while the user hasn't acted
     * yet; callers should wait [TraktDeviceCode.interval] seconds between calls.
     */
    suspend fun pollTokens(clientId: String, clientSecret: String, deviceCode: String): TraktTokens? =
        withContext(Dispatchers.IO) {
            // Trakt no longer wants the client secret on the device flow.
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
                // Trakt answers HTTP 400 (empty body) while pending.
                // 404/409/410/418 are terminal errors (invalid, already used, expired, denied).
                if (e.code == 400 ||
                    e.detail.contains("authorization_pending", true) ||
                    e.detail.contains("slow_down", true)
                ) {
                    return@withContext null
                }
                // 429 asks for a slower poll: it goes up with its Retry-After.
                throw e
            } catch (e: Exception) {
                val message = e.message.orEmpty()
                if (message.contains("authorization_pending", true) ||
                    message.contains("slow_down", true)
                ) {
                    return@withContext null
                }
                throw e
            }
            val o = JSONObject(text)
            val access = o.str("access_token")
            if (access.isBlank()) null
            else TraktTokens(access, o.str("refresh_token"))
        }

    /** Older single-token helper kept for callers that only need the access token. */
    suspend fun pollToken(clientId: String, clientSecret: String, deviceCode: String): String? =
        pollTokens(clientId, clientSecret, deviceCode)?.access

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
        else TraktTokens(access, o.str("refresh_token").ifBlank { refresh })
    }
}
