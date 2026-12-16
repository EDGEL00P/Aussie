package com.aussie.tv.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** A direct link that was kept, with the headers it needs. */
data class KeptLink(val url: String, val headers: Map<String, String>)

/**
 * Direct links made for playback, kept after the player closes so a resume
 * starts without asking the debrid service again.
 *
 * A link is trusted for [FRESH_MS]. After that it must answer a one-byte
 * request (200 or 206) before it is used. Nothing older than [MAX_AGE_MS] is
 * kept, and the store holds at most [MAX_ENTRIES] links, oldest dropped first.
 * This follows Nuvio Arc's ResolvedLinkStore rules.
 */
class ResolvedLinks(context: Context, private val db: CatalogDb? = CatalogDb.get(context)) {

    private val prefs = context.getSharedPreferences("aussie_links", Context.MODE_PRIVATE)

    /** The kept link for [key], or null when it is gone, old, or does not answer. */
    suspend fun get(key: String): KeptLink? = withContext(Dispatchers.IO) {
        val entry = read(key) ?: readDb(key) ?: return@withContext null
        val age = System.currentTimeMillis() - entry.savedAt
        val usable = when (keptState(age)) {
            LinkState.FRESH -> true
            LinkState.CHECK -> LinkProbe.answers(entry.url, entry.headers)
            LinkState.EXPIRED -> false
        }
        if (!usable) {
            forget(key)
            return@withContext null
        }
        KeptLink(entry.url, entry.headers)
    }

    /** Keep a link for [key]. Old entries are pruned first. */
    suspend fun put(key: String, url: String, headers: Map<String, String>) = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext
        prune()
        val headerJson = JSONObject()
        headers.forEach { (name, value) -> headerJson.put(name, value) }
        val now = System.currentTimeMillis()
        val json = JSONObject()
            .put("key", key)
            .put("url", url)
            .put("savedAt", now)
            .put("headers", headerJson)
        prefs.edit().putString(slot(key), json.toString()).apply()
        runCatching { db?.putResolvedLink(key, url, headerJson.toString(), now + MAX_AGE_MS) }
    }

    /** Drop the link for [key], e.g. after the CDN refused it. */
    fun forget(key: String) {
        val editor = prefs.edit().remove(slot(key))
        legacySlot(key)?.let { editor.remove(it) }
        editor.apply()
        db?.let { database ->
            ioExecutor.execute { runCatching { database.deleteResolvedLink(key) } }
        }
    }

    private fun readDb(key: String): Entry? = runCatching {
        val row = db?.getResolvedLink(key) ?: return null
        val headers = row.headersJson?.takeIf { it.isNotBlank() }?.let { raw ->
            val obj = JSONObject(raw)
            obj.keys().asSequence().associateWith { obj.optString(it) }
        }.orEmpty()
        Entry(row.url, headers, row.updatedAt)
    }.getOrNull()

    private fun read(key: String): Entry? {
        val current = readSlot(slot(key), key)
        if (current != null) return current
        val old = legacySlot(key) ?: return null
        val migrated = readSlot(old, key) ?: return null
        // Migrate orphaned pre-SHA256 slot so it is reachable and prunable under the new name.
        prefs.edit().remove(old).putString(slot(key), pack(key, migrated)).apply()
        return migrated
    }

    private fun readSlot(name: String, key: String): Entry? = runCatching {
        val raw = prefs.getString(name, null) ?: return null
        val json = JSONObject(raw)
        if (json.optString("key") != key) return null
        val url = json.optString("url")
        if (url.isBlank()) return null
        val headers = json.optJSONObject("headers")?.let { obj ->
            obj.keys().asSequence().associateWith { obj.optString(it) }
        }.orEmpty()
        Entry(url, headers, json.optLong("savedAt"))
    }.getOrNull()

    private fun pack(key: String, entry: Entry): String {
        val headerJson = JSONObject()
        entry.headers.forEach { (name, value) -> headerJson.put(name, value) }
        return JSONObject()
            .put("key", key)
            .put("url", entry.url)
            .put("savedAt", entry.savedAt)
            .put("headers", headerJson)
            .toString()
    }

    /** Oldest first, so the store never grows without a bound. */
    private fun prune() {
        runCatching { db?.pruneExpiredLinks() }
        val all = prefs.all
        if (all.size < MAX_ENTRIES) return
        val editor = prefs.edit()
        all.entries
            .mapNotNull { (name, value) ->
                val savedAt = runCatching {
                    JSONObject(value as? String ?: "").optLong("savedAt")
                }.getOrDefault(0L)
                name to savedAt
            }
            .sortedBy { it.second }
            .take(all.size - MAX_ENTRIES + 1)
            .forEach { (name, _) -> editor.remove(name) }
        editor.apply()
    }

    /** A slot name that is short and stable for any key, with no collisions. */
    internal fun slot(key: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    /** Pre-SHA256 slot name kept only to migrate orphaned prefs entries after upgrade. */
    private fun legacySlot(key: String): String? = runCatching {
        key.hashCode().toUInt().toString(16) + "_" + key.length
    }.getOrNull()

    private data class Entry(
        val url: String,
        val headers: Map<String, String>,
        val savedAt: Long,
    )

    internal enum class LinkState { FRESH, CHECK, EXPIRED }

    internal companion object {
        private val ioExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
        const val FRESH_MS = 15L * 60L * 1000L
        // TorBox download links expire after three hours, so a kept link is never
        // trusted past 2 h 50 whatever the provider: re-resolving is one cheap call.
        const val MAX_AGE_MS = 170L * 60L * 1000L
        const val MAX_ENTRIES = 200

        /** Fresh, needs a probe, or too old to use. */
        internal fun keptState(ageMs: Long): LinkState = when {
            ageMs < 0L -> LinkState.EXPIRED
            ageMs <= FRESH_MS -> LinkState.FRESH
            ageMs <= MAX_AGE_MS -> LinkState.CHECK
            else -> LinkState.EXPIRED
        }
    }
}

/** One-byte check for a direct link. A 401, 403 or 410 is not an answer. */
internal object LinkProbe {

    private const val TIMEOUT_MS = 1_500

    fun answers(url: String, headers: Map<String, String> = emptyMap()): Boolean = try {
        // Through the one shared client. A 401, 403 or 410 is not an answer, and
        // Net.open throws on it; only 200 and 206 reach the close below. The probe
        // keeps its own Range last so a caller header cannot ask for the whole file.
        Net.open(url, headers + ("Range" to "bytes=0-0"), TIMEOUT_MS).close()
        true
    } catch (_: Exception) {
        false
    }
}
