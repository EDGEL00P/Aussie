package com.aussie.tv.data

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Small offline-first JSON cache for catalog/shelf/detail/episode payloads.
 */
class CatalogCache(context: Context) {
    private val dir = File(context.cacheDir, "catalog-cache")

    fun read(key: String, maxAgeMs: Long): String? {
        val file = file(key)
        if (!file.exists()) return null
        return try {
            val o = JSONObject(file.readText())
            val fetchedAt = o.optLong("fetchedAt", 0L)
            if (maxAgeMs > 0 && System.currentTimeMillis() - fetchedAt > maxAgeMs) return null
            o.strOrNull("payload")
        } catch (_: Exception) {
            null
        }
    }

    fun readStale(key: String): String? {
        val file = file(key)
        if (!file.exists()) return null
        return try {
            JSONObject(file.readText()).strOrNull("payload")
        } catch (_: Exception) {
            null
        }
    }

    fun write(key: String, payload: String) {
        var tmp: File? = null
        try {
            dir.mkdirs()
            val target = file(key)
            tmp = File.createTempFile(target.name, ".tmp", dir)
            val o = JSONObject().put("fetchedAt", System.currentTimeMillis()).put("payload", payload)
            tmp.writeText(o.toString())
            if (!tmp.renameTo(target)) {
                tmp.delete()
            } else {
                tmp = null
            }
            prune()
        } catch (_: Exception) {
        } finally {
            runCatching { tmp?.delete() }
        }
    }

    private fun prune() {
        val files = dir.listFiles()?.filter { it.name.endsWith(".json") } ?: return
        if (files.size <= MAX_FILES) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_FILES)
            .forEach { runCatching { it.delete() } }
    }

    fun file(key: String): File {
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
            .take(16)
            .joinToString("") { "%02x".format(it) }
        return File(dir, "$hash.json")
    }

    companion object {
        private const val MAX_FILES = 200
        const val SHELF_TTL_MS = 6 * 60 * 60_000L
        const val DETAIL_TTL_MS = 7 * 24 * 60 * 60_000L
        const val EPISODE_TTL_MS = 24 * 60 * 60_000L
    }
}
