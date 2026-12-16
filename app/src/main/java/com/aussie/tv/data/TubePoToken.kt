package com.aussie.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Optional PO token hook. Disabled by default. When configured with a provider
 * URL, AUSSIE asks it for a token bound to the video being played and attaches
 * it to Web stream URLs (as a `pot` query parameter, or a `/pot/<token>` path
 * segment before an HLS manifest). This is a best-effort compatibility hook for
 * YouTube's PO-token enforcement; the provider itself is external to the app.
 */
object TubePoToken {
    data class Token(val value: String, val type: String = "gvs")

    interface Provider {
        suspend fun token(videoId: String): Token?
    }

    object None : Provider {
        override suspend fun token(videoId: String): Token? = null
    }

    /**
     * Speaks the bgutil provider contract: `POST <base>/get_pot` with JSON
     * `{"content_binding": "<video id>"}`, answered by `{"poToken", "contentBinding",
     * "expiresAt"}`. A token is only ever read from that JSON field: a plain-text
     * "error" or "null" used to be accepted as one.
     */
    class HttpProvider(baseUrl: String) : Provider {
        /** The minting endpoint. A bare base URL gains bgutil's `/get_pot`. */
        private val endpoint = baseUrl.trim().trimEnd('/').let {
            if (it.endsWith("/get_pot", ignoreCase = true)) it else "$it/get_pot"
        }

        /** Token by content binding, kept until the provider's own expiry. */
        private val cache = ConcurrentHashMap<String, Pair<String, Long>>()

        override suspend fun token(videoId: String): Token? = withContext(Dispatchers.IO) {
            val binding = videoId.trim()
            if (binding.isBlank() || !endpoint.startsWith("http", ignoreCase = true)) return@withContext null
            cache[binding]?.let { (value, expiresAt) ->
                if (expiresAt > System.currentTimeMillis()) return@withContext Token(value)
                cache.remove(binding)
            }
            val body = JSONObject().put("content_binding", binding).toString().toByteArray()
            val text = attempt {
                Net.request("POST", endpoint, mapOf("Content-Type" to "application/json"), body, 8_000)
            }.getOrNull() ?: return@withContext null
            val root = runCatching { JSONObject(text) }.getOrNull() ?: return@withContext null
            val value = root.strOrNull("poToken") ?: return@withContext null
            // A real token is one base64 word. Anything else, or any error, is no token.
            if (!TOKEN.matches(value)) return@withContext null
            val expiresAt = runCatching { Instant.parse(root.str("expiresAt")).toEpochMilli() }.getOrNull()
            val now = System.currentTimeMillis()
            if (expiresAt != null && expiresAt > now) {
                if (cache.size >= MAX_CACHE_ENTRIES) {
                    cache.entries.removeIf { it.value.second <= now }
                    if (cache.size >= MAX_CACHE_ENTRIES) cache.clear()
                }
                cache[binding] = value to expiresAt
            }
            Token(value)
        }

        private companion object {
            const val MAX_CACHE_ENTRIES = 128
        }
    }

    private val TOKEN = Regex("""[A-Za-z0-9_+/=\-]{16,4096}""")

    private val providers = ConcurrentHashMap<String, HttpProvider>()

    fun fromUrl(url: String?): Provider {
        val v = url?.trim().orEmpty()
        if (v.isBlank()) return None
        return providers.computeIfAbsent(v) { HttpProvider(it) }
    }
}
