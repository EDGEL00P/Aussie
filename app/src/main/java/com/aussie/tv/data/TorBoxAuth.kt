package com.aussie.tv.data

import org.json.JSONObject

data class TorBoxDevice(
    val deviceCode: String,
    val userCode: String,
    val verificationUrl: String,
    val friendlyUrl: String,
    val intervalSeconds: Int,
    val expiresInSeconds: Int,
)

/**
 * TorBox device authorization: the TV shows a 6-digit code, the user approves
 * at torbox.app/oauth/device on their phone, and the token returned IS the
 * API key. No key typing on the remote.
 */
object TorBoxAuth {

    private const val BASE = "https://api.torbox.app/v1/api/user/auth/device"

    suspend fun start(): TorBoxDevice = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val text = Net.get("$BASE/start?app=AndroidTV", timeoutMs = 20_000)
        val root = JSONObject(text)
        val o = root.optJSONObject("data") ?: root
        TorBoxDevice(
            deviceCode = o.str("device_code"),
            userCode = o.str("code").ifBlank { o.str("user_code") },
            verificationUrl = o.str("verification_url").ifBlank { "https://torbox.app/oauth/device" },
            friendlyUrl = o.str("friendly_verification_url").ifBlank { "https://torbox.app/oauth/device" },
            intervalSeconds = o.optInt("interval", 5).coerceIn(1, 30),
            expiresInSeconds = o.optInt("expires_in", 600),
        )
    }

    /** Returns the API key once approved, or null while still pending. Throws on permanent auth errors. */
    suspend fun poll(deviceCode: String): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        if (deviceCode.isBlank()) return@withContext null
        val body = JSONObject().put("device_code", deviceCode).toString()
        val text = try {
            Net.request("POST", "$BASE/token", mapOf("Content-Type" to "application/json"), body.toByteArray(), 20_000)
        } catch (e: HttpStatusException) {
            val detail = e.detail.lowercase()
            if (e.code == 400 || e.code == 428 || "pending" in detail || "slow_down" in detail) {
                return@withContext null
            }
            if (e.code == 401 || e.code == 403 || "denied" in detail || "expired" in detail) {
                throw e
            }
            return@withContext null
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return@withContext null
        }
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return@withContext null
        val o = root.optJSONObject("data") ?: root
        // The docs return data.access_token; the other names are kept for older servers.
        o.str("access_token").ifBlank { o.str("token") }.ifBlank { o.str("api_key").ifBlank { o.str("apiKey") } }.ifBlank { null }
    }
}
