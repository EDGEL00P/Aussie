package com.aussie.tv.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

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
            prefs.edit().remove(slot(key)).apply()
            db?.deleteResolvedLink(key)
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
        db?.putResolvedLink(key, url, headerJson.toString(), now + MAX_AGE_MS)
    }

    /** Drop the link for [key], e.g. after the CDN refused it. */
    fun forget(key: String) {
        prefs.edit().remove(slot(key)).apply()
        db?.deleteResolvedLink(key)
    }

    private fun readDb(key: String): Entry? = runCatching {
        val row = db?.getResolvedLink(key) ?: return null
        val headers = row.headersJson?.takeIf { it.isNotBlank() }?.let { raw ->
            val obj = JSONObject(raw)
            obj.keys().asSequence().associateWith { obj.optString(it) }
        }.orEmpty()
        Entry(row.url, headers, row.updatedAt)
    }.getOrNull()

    private fun read(key: String): Entry? = runCatching {
        val raw = prefs.getString(slot(key), null) ?: return null
        val json = JSONObject(raw)
        if (json.optString("key") != key) return null
        val url = json.optString("url")
        if (url.isBlank()) return null
        val headers = json.optJSONObject("headers")?.let { obj ->
            obj.keys().asSequence().associateWith { obj.optString(it) }
        }.orEmpty()
        Entry(url, headers, json.optLong("savedAt"))
    }.getOrNull()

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

    /** A slot name that is short and stable for any key. */
    internal fun slot(key: String): String =
        key.hashCode().toUInt().toString(16) + "_" + key.length

    private data class Entry(
        val url: String,
        val headers: Map<String, String>,
        val savedAt: Long,
    )

    internal enum class LinkState { FRESH, CHECK, EXPIRED }

    internal companion object {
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

    private const val TIMEOUT_MS = 1_500L

    fun answers(url: String, headers: Map<String, String> = emptyMap()): Boolean {
        return try {
            val builder = okhttp3.Request.Builder()
                .url(url)
                .header("Range", "bytes=0-0")
            headers.forEach { (k, v) -> builder.header(k, v) }
            Http.client(TIMEOUT_MS).newCall(builder.build()).execute().use { response ->
                response.code == 200 || response.code == 206
            }
        } catch (_: Exception) {
            false
        }
    }
}
