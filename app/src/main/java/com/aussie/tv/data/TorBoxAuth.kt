package com.aussie.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException

data class TorBoxDevice(
    val deviceCode: String,
    val userCode: String,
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

    suspend fun start(): TorBoxDevice = withContext(Dispatchers.IO) {
        val text = Net.get("$BASE/start?app=AndroidTV", timeoutMs = 20_000)
        val root = JSONObject(text)
        if (!root.optBoolean("success", true)) {
            throw IOException(root.str("detail").ifBlank { "TorBox rejected the pairing request." })
        }
        val o = root.optJSONObject("data") ?: root
        val deviceCode = o.str("device_code")
        val userCode = o.str("code").ifBlank { o.str("user_code") }
        if (deviceCode.isBlank() || userCode.isBlank()) {
            throw IOException("TorBox returned an empty pairing code.")
        }
        TorBoxDevice(
            deviceCode = deviceCode,
            userCode = userCode,
            friendlyUrl = o.str("friendly_verification_url")
                .ifBlank { o.str("verification_url") }
                .ifBlank { "https://torbox.app/oauth/device" },
            intervalSeconds = o.optInt("interval", 5).coerceIn(1, 30),
            expiresInSeconds = o.optInt("expires_in", 600).coerceIn(60, 3600),
        )
    }

    /**
     * Returns the API key once approved, or null while still pending.
     * Throws [HttpStatusException] on rate limit (429/slow_down), permanent auth errors,
     * and server errors, or [IOException] on network failures so callers can back off or fail.
     */
    suspend fun poll(deviceCode: String): String? = withContext(Dispatchers.IO) {
        if (deviceCode.isBlank()) return@withContext null
        val body = JSONObject().put("device_code", deviceCode).toString()
        val text = try {
            Net.request("POST", "$BASE/token", mapOf("Content-Type" to "application/json"), body.toByteArray(), 20_000)
        } catch (e: HttpStatusException) {
            val detail = e.detail.lowercase()
            if (e.code == 429 || "slow_down" in detail) throw e
            if (isTerminalDetail(detail) || e.code in setOf(401, 403, 404)) throw e
            if (e.code == 400 || e.code == 428 || "pending" in detail || "device_code_not_used" in detail) {
                return@withContext null
            }
            throw e
        } catch (cancel: CancellationException) {
            throw cancel
        }
        parsePollResponse(text)
    }

    internal fun parsePollResponse(text: String): String? {
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        if (!root.optBoolean("success", true)) {
            val detail = root.str("detail")
            val lower = detail.lowercase()
            if ("slow_down" in lower) throw HttpStatusException(429, detail.ifBlank { "slow_down" })
            if (isTerminalDetail(lower)) throw HttpStatusException(400, detail)
            if ("pending" in lower || "device_code_not_used" in lower || detail.isBlank()) return null
            throw IOException(detail)
        }
        val o = root.optJSONObject("data") ?: root
        // The docs return data.access_token; the other names are kept for older servers.
        return o.str("access_token")
            .ifBlank { o.str("token") }
            .ifBlank { o.str("api_key") }
            .ifBlank { o.str("apiKey") }
            .ifBlank { null }
    }

    private fun isTerminalDetail(lower: String): Boolean =
        "denied" in lower || "expired" in lower || "device_code_used" in lower || "item_not_found" in lower
}
