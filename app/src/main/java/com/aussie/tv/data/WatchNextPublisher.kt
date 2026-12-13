package com.aussie.tv.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.net.Uri
import android.util.Log
import java.util.concurrent.Executors

/**
 * Publishes AUSSIE's in-progress movies and episodes to Android TV's system
 * Watch Next channel (`TvContract.WatchNextPrograms`), so titles started in
 * AUSSIE stay synced with the OS recommendation surface and deep-link back.
 */
object WatchNextPublisher {

    const val EXTRA_WATCH_NEXT_KEY = "aussie_watch_next_key"
    const val SCHEME = "aussie"
    const val HOST_PLAY = "play"

    private const val TAG = "AussieWatchNext"
    private const val PREF_FILE = "aussie_watch_next"
    private const val WATCH_NEXT_URI_STR = "content://android.media.tv/watch_next_program"

    // TvContract.WatchNextPrograms column names (API 26+, inlined to avoid deprecated/hidden lint issues).
    private const val COL_TYPE = "type"
    private const val COL_WATCH_NEXT_TYPE = "watch_next_type"
    private const val COL_LAST_ENGAGEMENT_TIME_UTC_MILLIS = "last_engagement_time_utc_millis"
    private const val COL_TITLE = "title"
    private const val COL_SHORT_DESCRIPTION = "short_description"
    private const val COL_POSTER_ART_URI = "poster_art_uri"
    private const val COL_INTENT_URI = "intent_uri"
    private const val COL_INTERNAL_PROVIDER_ID = "internal_provider_id"
    private const val COL_DURATION_MILLIS = "duration_millis"
    private const val COL_LAST_PLAYBACK_POSITION_MILLIS = "last_playback_position_millis"
    private const val COL_SEASON_DISPLAY_NUMBER = "season_display_number"
    private const val COL_EPISODE_DISPLAY_NUMBER = "episode_display_number"

    private const val TYPE_MOVIE = 0
    private const val TYPE_TV_EPISODE = 3
    private const val WATCH_NEXT_TYPE_CONTINUE = 0

    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "aussie-watch-next").apply { isDaemon = true }
    }

    /** Deep link URI stored in Watch Next and parsed by MainActivity. */
    fun deepLinkFor(request: PlayRequest): String {
        val key = request.tmdbId?.takeIf { it > 0 }?.let { id ->
            val kind = if (request.mediaType == "show" || request.season != null) "tv" else "movie"
            "$kind:$id"
        } ?: request.channelId?.let { "ch:$it" } ?: request.progressKey
        return Uri.Builder()
            .scheme(SCHEME)
            .authority(HOST_PLAY)
            .appendQueryParameter("key", key)
            .build()
            .toString()
    }

    /** Extracts the playback/title key from an incoming Watch Next deep-link Intent. */
    fun parseDeepLink(intent: Intent?): String? {
        if (intent == null) return null
        intent.getStringExtra(EXTRA_WATCH_NEXT_KEY)?.takeIf { it.isNotBlank() }?.let { return it }
        val data = intent.data ?: return null
        if (data.scheme == SCHEME && data.host == HOST_PLAY) {
            return data.getQueryParameter("key")?.takeIf { it.isNotBlank() }
        }
        return null
    }

    fun publishProgress(
        context: Context,
        request: PlayRequest,
        positionMs: Long,
        durationMs: Long,
        enabled: Boolean,
    ) {
        if (!enabled || request.isLive || durationMs <= 0L || positionMs <= 0L) return
        val appCtx = context.applicationContext
        val progressRatio = positionMs.toFloat() / durationMs.toFloat()
        if (progressRatio >= 0.90f) {
            remove(appCtx, request.progressKey)
            return
        }
        io.execute {
            runCatching {
                val watchNextUri = Uri.parse(WATCH_NEXT_URI_STR)
                val prefs = appCtx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                val providerId = request.progressKey
                val values = ContentValues().apply {
                    val isShow = request.mediaType == "show" || request.season != null
                    put(COL_TYPE, if (isShow) TYPE_TV_EPISODE else TYPE_MOVIE)
                    put(COL_WATCH_NEXT_TYPE, WATCH_NEXT_TYPE_CONTINUE)
                    put(COL_LAST_ENGAGEMENT_TIME_UTC_MILLIS, System.currentTimeMillis())
                    put(COL_TITLE, request.title)
                    if (request.subtitle.isNotBlank()) put(COL_SHORT_DESCRIPTION, request.subtitle)
                    request.artUrl?.takeIf { it.isNotBlank() }?.let { put(COL_POSTER_ART_URI, it) }
                    put(COL_INTENT_URI, deepLinkFor(request))
                    put(COL_INTERNAL_PROVIDER_ID, providerId)
                    put(COL_DURATION_MILLIS, durationMs.toInt())
                    put(COL_LAST_PLAYBACK_POSITION_MILLIS, positionMs.toInt())
                    request.season?.let { put(COL_SEASON_DISPLAY_NUMBER, it.toString()) }
                    request.episode?.let { put(COL_EPISODE_DISPLAY_NUMBER, it.toString()) }
                }
                val existingId = prefs.getLong("wn:$providerId", -1L)
                val resolver = appCtx.contentResolver
                if (existingId > 0L) {
                    val itemUri = Uri.withAppendedPath(watchNextUri, existingId.toString())
                    val updated = resolver.update(itemUri, values, null, null)
                    if (updated > 0) return@runCatching
                }
                val inserted = resolver.insert(watchNextUri, values)
                val newId = inserted?.lastPathSegment?.toLongOrNull() ?: -1L
                if (newId > 0L) {
                    prefs.edit().putLong("wn:$providerId", newId).apply()
                }
            }.onFailure { e ->
                Log.d(TAG, "Watch Next publish skipped: ${e.message}")
            }
        }
    }

    fun remove(context: Context, progressKey: String) {
        val appCtx = context.applicationContext
        io.execute {
            runCatching {
                val prefs = appCtx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                val existingId = prefs.getLong("wn:$progressKey", -1L)
                if (existingId > 0L) {
                    val itemUri = Uri.withAppendedPath(Uri.parse(WATCH_NEXT_URI_STR), existingId.toString())
                    appCtx.contentResolver.delete(itemUri, null, null)
                    prefs.edit().remove("wn:$progressKey").apply()
                }
            }.onFailure { e ->
                Log.d(TAG, "Watch Next remove skipped: ${e.message}")
            }
        }
    }

    /** Useful for diagnostics in Settings: returns how many items AUSSIE tracks in Watch Next. */
    fun publishedCount(context: Context): Int =
        context.applicationContext
            .getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .all.keys.count { it.startsWith("wn:") }
}
