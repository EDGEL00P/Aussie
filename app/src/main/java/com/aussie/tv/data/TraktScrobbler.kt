package com.aussie.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Trakt scrobbling: start when playback begins, pause as a heartbeat and when
 * the user pauses, stop once the item is effectively finished. Nothing is sent
 * unless a PlayRequest carries real ids and the user enabled scrobbling.
 */
object TraktScrobbler {

    private const val BASE = "https://api.trakt.tv"

    data class Identity(
        val mediaType: String,
        val imdbId: String?,
        val tmdbId: Int?,
        val traktId: Int?,
        val season: Int?,
        val episode: Int?,
    ) {
        val valid: Boolean
            get() = (imdbId?.isNotBlank() == true || (tmdbId != null && tmdbId > 0) || (traktId != null && traktId > 0)) &&
                (mediaType == "movie" || (season != null && episode != null))
    }

    fun identityOf(request: PlayRequest): Identity? {
        val validTmdb = request.tmdbId?.takeIf { it > 0 }
        val validTrakt = request.traktId?.takeIf { it > 0 }
        val validImdb = request.imdbId?.takeIf { it.isNotBlank() }
        val type = when {
            request.mediaType == "movie" -> "movie"
            request.mediaType == "show" || request.mediaType == "tv" || request.mediaType == "series" ||
                request.season != null || request.episode != null -> "show"
            validImdb != null || validTmdb != null || validTrakt != null -> "movie"
            else -> return null
        }
        return Identity(
            mediaType = type,
            imdbId = validImdb,
            tmdbId = validTmdb,
            traktId = validTrakt,
            season = request.season,
            episode = request.episode,
        ).takeIf { it.valid }
    }

    suspend fun send(
        prefs: Prefs,
        identity: Identity,
        state: String,
        progress: Float,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!TraktRepository.hasToken(prefs) || !identity.valid) return@withContext false

        val ids = JSONObject()
        identity.traktId?.takeIf { it > 0 }?.let { ids.put("trakt", it) }
        identity.tmdbId?.takeIf { it > 0 }?.let { ids.put("tmdb", it) }
        identity.imdbId?.let { ids.put("imdb", it) }

        val safeProgress = if (progress.isFinite()) progress.coerceIn(0f, 100f) else 0f
        val payload = JSONObject()
        if (identity.mediaType == "movie") {
            payload.put("movie", JSONObject().put("ids", ids))
        } else {
            payload.put("show", JSONObject().put("ids", ids))
            payload.put(
                "episode",
                JSONObject()
                    .put("season", identity.season)
                    .put("number", identity.episode),
            )
        }
        payload.put("progress", safeProgress.toDouble())

        val action = when (state) {
            "pause" -> "pause"
            "stop" -> "stop"
            else -> "start"
        }
        // Trakt refuses (422) to stop something that has barely begun.
        if (action == "stop" && safeProgress < 1f) return@withContext true
        try {
            // Through the session, so a lapsed or rotated token is refreshed first.
            TraktSession.call(prefs) { fresh ->
                Net.request(
                    "POST",
                    "$BASE/scrobble/$action",
                    TraktRepository.headers(fresh),
                    payload.toString().toByteArray(),
                )
            }
        } catch (e: HttpStatusException) {
            // 409: Trakt already has this event, a repeated stop for example.
            if (e.code == 409) return@withContext true
            throw e
        }
        true
    }
}
