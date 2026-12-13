package com.aussie.tv.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Small private store for playback state that must survive leaving the player:
 * resume positions, manual skip ranges and the MAL id used for AniSkip lookups.
 * No keys from other services live here.
 */
class PlaybackStore(context: Context, private val db: CatalogDb? = CatalogDb.get(context)) {

    private val prefs = context.getSharedPreferences("aussie_playback", Context.MODE_PRIVATE)

    init {
        if (db != null && !prefs.getBoolean("migrated_progress_db", false)) {
            ioExecutor.execute { migratePositionsToDb() }
        }
    }

    private fun migratePositionsToDb() {
        val database = db ?: return
        if (prefs.getBoolean("migrated_progress_db", false)) return
        val all = prefs.all
        val keys = all.keys.mapNotNull { k ->
            when {
                k.startsWith("pos:") -> k.removePrefix("pos:")
                k.startsWith("dur:") -> k.removePrefix("dur:")
                k.startsWith("seen:") -> k.removePrefix("seen:")
                else -> null
            }
        }.toSet()
        keys.forEach { key ->
            val pos = (all["pos:$key"] as? Long) ?: 0L
            val dur = (all["dur:$key"] as? Long) ?: 0L
            val seen = (all["seen:$key"] as? Boolean) ?: false
            if (pos > 0L || dur > 0L || seen) {
                runCatching { database.putProgress(key, null, pos, dur, seen) }
            }
        }
        prefs.edit().putBoolean("migrated_progress_db", true).apply()
    }

    // SharedPreferences stays the instant, non-blocking read mirror; SQLite mirrors asynchronously on IO.
    fun position(key: String): Long = prefs.getLong("pos:$key", 0L)

    fun duration(key: String): Long = prefs.getLong("dur:$key", 0L)

    fun savePosition(key: String, positionMs: Long, durationMs: Long) {
        if (durationMs <= 0L || positionMs <= 0L) return
        val seen = watched(key)
        prefs.edit()
            .putLong("pos:$key", positionMs)
            .putLong("dur:$key", durationMs)
            .apply()
        db?.let { database ->
            ioExecutor.execute { runCatching { database.putProgress(key, null, positionMs, durationMs, seen) } }
        }
    }

    fun clearPosition(key: String) {
        val seen = watched(key)
        prefs.edit().remove("pos:$key").remove("dur:$key").apply()
        db?.let { database ->
            ioExecutor.execute { runCatching { database.putProgress(key, null, 0L, 0L, seen) } }
        }
    }

    fun watched(key: String): Boolean = prefs.getBoolean("seen:$key", false)

    fun markWatched(key: String, watched: Boolean = true) {
        val pos = position(key)
        val dur = duration(key)
        prefs.edit().putBoolean("seen:$key", watched).apply()
        db?.let { database ->
            ioExecutor.execute { runCatching { database.putProgress(key, null, pos, dur, watched) } }
        }
    }

    /** Auto-captured playback diagnostics (no manual input). */
    fun saveLastError(key: String, message: String) {
        prefs.edit()
            .putString("err:$key", message.take(500))
            .putLong("errAt:$key", System.currentTimeMillis())
            .apply()
    }

    fun lastError(key: String): String? = prefs.getString("err:$key", null)

    fun malId(key: String): Int? = prefs.getInt("mal:$key", 0).takeIf { it > 0 }

    fun saveMalId(key: String, id: Int) {
        prefs.edit().putInt("mal:$key", id).apply()
    }

    fun episode(key: String): Int? = prefs.getInt("ep:$key", 0).takeIf { it > 0 }

    fun saveEpisode(key: String, episode: Int) {
        prefs.edit().putInt("ep:$key", episode).apply()
    }

    fun manualSegments(key: String): List<SkipSegment> =
        readSegments(prefs.getString("manual:$key", "").orEmpty())

    fun saveManualSegments(key: String, segments: List<SkipSegment>) {
        prefs.edit().putString("manual:$key", writeSegments(segments)).apply()
    }

    fun fetchedSegments(key: String): List<SkipSegment> =
        readSegments(prefs.getString("fetched:$key", "").orEmpty())

    fun saveFetchedSegments(key: String, segments: List<SkipSegment>) {
        prefs.edit().putString("fetched:$key", writeSegments(segments)).apply()
    }

    private fun readSegments(raw: String): List<SkipSegment> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val start = o.optLong("startMs")
                val end = o.optLong("endMs")
                if (end <= start) return@mapNotNull null
                SkipSegment(
                    type = o.optString("type", "intro"),
                    startMs = start,
                    endMs = end,
                    source = o.optString("source", "manual"),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun writeSegments(segments: List<SkipSegment>): String {
        val arr = JSONArray()
        segments.forEach { s ->
            arr.put(
                JSONObject()
                    .put("type", s.type)
                    .put("startMs", s.startMs)
                    .put("endMs", s.endMs)
                    .put("source", s.source),
            )
        }
        return arr.toString()
    }

    private companion object {
        val ioExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    }
}
