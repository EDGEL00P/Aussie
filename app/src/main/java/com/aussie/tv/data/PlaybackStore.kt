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
    // Reads fall back to the pre-80 bare-tmdb spelling (`tmdb:603`), so progress saved by
    // an older build survives the typed key (`tmdb:movie:603`) without a rewrite.
    fun position(key: String): Long = readLong("pos", key)

    fun duration(key: String): Long = readLong("dur", key)

    private fun readLong(prefix: String, key: String): Long {
        val direct = prefs.getLong("$prefix:$key", Long.MIN_VALUE)
        if (direct != Long.MIN_VALUE) return direct
        val old = MediaKeys.legacyKey(key) ?: return 0L
        return prefs.getLong("$prefix:$old", 0L)
    }

    fun savePosition(key: String, positionMs: Long, durationMs: Long) {
        if (durationMs <= 0L || positionMs <= 0L) return
        val seen = watched(key)
        prefs.edit()
            .putLong("pos:$key", positionMs)
            .putLong("dur:$key", durationMs)
            .putLong("posAt:$key", System.currentTimeMillis())
            .apply()
        db?.let { database ->
            ioExecutor.execute { runCatching { database.putProgress(key, null, positionMs, durationMs, seen) } }
        }
    }

    fun clearPosition(key: String) {
        val seen = watched(key)
        val editor = prefs.edit().remove("pos:$key").remove("dur:$key")
        val old = MediaKeys.legacyKey(key)
        if (old != null) editor.remove("pos:$old").remove("dur:$old")
        editor.apply()
        db?.let { database ->
            ioExecutor.execute {
                runCatching { database.putProgress(key, null, 0L, 0L, seen) }
                if (old != null) runCatching { database.putProgress(old, null, 0L, 0L, seen) }
            }
        }
    }

    fun watched(key: String): Boolean {
        if (prefs.contains("seen:$key")) return prefs.getBoolean("seen:$key", false)
        val old = MediaKeys.legacyKey(key) ?: return false
        return prefs.getBoolean("seen:$old", false)
    }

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

    /**
     * Per-series / per-title / per-channel track & sync memory. The title part is
     * the same key as resume ([MediaKeys]) with no episode suffix, so every episode
     * of a show remembers one set of tracks and one speed.
     */
    fun trackScopeKey(request: PlayRequest): String {
        request.channelId?.takeIf { it.isNotBlank() }?.let { return "ch:$it" }
        MediaKeys.forTitle(request.imdbId, request.tmdbId, request.mediaType)?.let { return it }
        return request.progressKey
    }

    /**
     * A/V delay memory is per video, so episode 1's correction never bleeds into
     * episode 2; track choice and playback speed stay per show ([trackScopeKey]).
     */
    fun delayScopeKey(request: PlayRequest): String {
        val base = trackScopeKey(request)
        val s = request.season
        val e = request.episode
        return if (s != null && e != null) "$base:S${s}E$e" else base
    }

    fun audioPref(scopeKey: String): String? = prefs.getString("aud:$scopeKey", null)?.takeIf { it.isNotBlank() }

    fun saveAudioPref(scopeKey: String, value: String) {
        prefs.edit().putString("aud:$scopeKey", value).apply()
    }

    /** Returns null if never chosen, "off" if explicitly disabled, else "lang|label". */
    fun subtitlePref(scopeKey: String): String? = prefs.getString("sub:$scopeKey", null)?.takeIf { it.isNotBlank() }

    fun saveSubtitlePref(scopeKey: String, value: String) {
        prefs.edit().putString("sub:$scopeKey", value).apply()
    }

    fun subtitleDelayMs(scopeKey: String): Int = prefs.getInt("subDelay:$scopeKey", 0)

    fun saveSubtitleDelayMs(scopeKey: String, ms: Int) {
        val clamped = ms.coerceIn(-SubtitleDelayRenderer.MAX_MS, SubtitleDelayRenderer.MAX_MS)
        if (clamped == 0) prefs.edit().remove("subDelay:$scopeKey").apply()
        else prefs.edit().putInt("subDelay:$scopeKey", clamped).apply()
    }

    fun audioDelayMs(scopeKey: String): Int = prefs.getInt("audDelay:$scopeKey", 0)

    fun saveAudioDelayMs(scopeKey: String, ms: Int) {
        val clamped = ms.coerceIn(-AudioDelaySink.MAX_MS, AudioDelaySink.MAX_MS)
        if (clamped == 0) prefs.edit().remove("audDelay:$scopeKey").apply()
        else prefs.edit().putInt("audDelay:$scopeKey", clamped).apply()
    }

    /** Remembered playback speed scoped to a show (or title). */
    fun playbackSpeed(scopeKey: String): Float =
        prefs.getFloat("spd:$scopeKey", 1f).takeIf { it.isFinite() }?.coerceIn(0.5f, 3f) ?: 1f

    fun savePlaybackSpeed(scopeKey: String, speed: Float) {
        if (!speed.isFinite() || kotlin.math.abs(speed - 1f) < 0.01f) prefs.edit().remove("spd:$scopeKey").apply()
        else prefs.edit().putFloat("spd:$scopeKey", speed.coerceIn(0.5f, 3f)).apply()
    }

    /** Removes all saved progress/watched state for one title key. */
    fun removeHistory(key: String) {
        val old = MediaKeys.legacyKey(key)
        prefs.edit().apply {
            remove("pos:$key"); remove("dur:$key"); remove("seen:$key"); remove("rfrac:$key"); remove("posAt:$key")
            if (old != null) {
                remove("pos:$old"); remove("dur:$old"); remove("seen:$old"); remove("rfrac:$old"); remove("posAt:$old")
            }
        }.apply()
        db?.let { database ->
            ioExecutor.execute {
                runCatching { database.putProgress(key, null, 0L, 0L, false) }
                if (old != null) runCatching { database.putProgress(old, null, 0L, 0L, false) }
            }
        }
    }

    /** Remote tracker fractional resume (0.0..1.0) when local duration is not yet known. */
    fun saveRemoteFraction(key: String, fraction: Float, remoteUpdatedAtMs: Long = 0L) {
        if (fraction <= 0.01f || fraction >= 0.92f) return
        if (watched(key)) return
        // Newer local state always wins ("merge without overwriting newer local").
        // An undated remote (remoteUpdatedAtMs = 0) never displaces local progress.
        val localAt = prefs.getLong("posAt:$key", 0L)
        val hasLocal = position(key) > 0L
        if (hasLocal && localAt > remoteUpdatedAtMs) return
        val dur = duration(key)
        if (hasLocal && dur > 0L && remoteUpdatedAtMs > 0L) {
            // The remote state is newer: turn the fraction into a real position using
            // the local duration, so resume follows the remote, not the stale local.
            savePosition(key, (fraction * dur).toLong(), dur)
        } else {
            prefs.edit().putFloat("rfrac:$key", fraction).apply()
        }
    }

    fun remoteFraction(key: String): Float {
        val direct = prefs.getFloat("rfrac:$key", Float.NaN)
        if (!direct.isNaN()) return direct
        val old = MediaKeys.legacyKey(key) ?: return 0f
        return prefs.getFloat("rfrac:$old", 0f)
    }

    fun clearRemoteFraction(key: String) {
        val editor = prefs.edit().remove("rfrac:$key")
        MediaKeys.legacyKey(key)?.let { editor.remove("rfrac:$it") }
        editor.apply()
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
