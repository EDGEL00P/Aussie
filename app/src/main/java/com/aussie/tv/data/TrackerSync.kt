package com.aussie.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Inbound watch-state sync for Trakt and Simkl.
 *
 * - Trakt: paginates `/sync/watched/movies`, `/sync/watched/shows?extended=progress`,
 *   and `/sync/playback` (handling post-July-2026 100-item default truncation and
 *   explicit `extended=progress` requirement for season/episode arrays).
 * - Simkl: reads `/sync/all-items/movies/completed`, `/sync/all-items/shows/completed`,
 *   and `/sync/playback`.
 * - Merges watched marks and cross-device pause fractions into [PlaybackStore] without
 *   overwriting newer local progress. Local progress is not pushed outbound.
 */
object TrackerSync {

    private const val TRAKT_BASE = "https://api.trakt.tv"
    private const val SIMKL_BASE = "https://api.simkl.com"
    private const val SYNC_COOLDOWN_MS = 5L * 60L * 1000L
    private const val PAGE_LIMIT = 250
    private const val MAX_PAGES = 100

    private val syncMutex = Mutex()
    @Volatile private var lastSyncAt = 0L
    @Volatile private var lastCredKey: String? = null

    internal fun resetForTest() {
        lastSyncAt = 0L
        lastCredKey = null
    }

    data class SyncSummary(
        val watchedMovies: Int = 0,
        val watchedEpisodes: Int = 0,
        val pausedItems: Int = 0,
    )

    /**
     * Pulls Trakt & Simkl watched history + playback pauses into local [PlaybackStore].
     *
     * Throws when a configured service fails so callers can mark health/backoff honestly.
     * Partial merges that already succeeded are kept (merge is idempotent); the thrown
     * failure causes the next refresh to retry rather than waiting the normal freshness window.
     */
    suspend fun syncIfDue(
        prefs: Prefs,
        playback: PlaybackStore,
        force: Boolean = false,
    ): SyncSummary = syncIfDue(
        hasTrakt = prefs.hasTrakt,
        hasSimkl = prefs.hasSimkl,
        // Plain string key, not a hashCode: two credential pairs could collide on a
        // hash and silently skip a due sync.
        credKey = "${prefs.traktAccessToken}|${prefs.simklAccessToken}",
        force = force,
        runTrakt = { syncTrakt(prefs, playback) },
        runSimkl = { syncSimkl(prefs, playback) },
    )

    internal suspend fun syncIfDue(
        hasTrakt: Boolean,
        hasSimkl: Boolean,
        credKey: String,
        force: Boolean = false,
        nowMs: () -> Long = System::currentTimeMillis,
        runTrakt: suspend () -> SyncSummary,
        runSimkl: suspend () -> SyncSummary,
    ): SyncSummary = withContext(Dispatchers.IO) {
        if (!hasTrakt && !hasSimkl) return@withContext SyncSummary()
        val now = nowMs()
        if (!force && credKey == lastCredKey && now - lastSyncAt < SYNC_COOLDOWN_MS) {
            return@withContext SyncSummary()
        }
        syncMutex.withLock {
            val checkNow = nowMs()
            if (!force && credKey == lastCredKey && checkNow - lastSyncAt < SYNC_COOLDOWN_MS) {
                return@withLock SyncSummary()
            }
            var movies = 0
            var episodes = 0
            var paused = 0
            val failures = ArrayList<Throwable>()
            var anySucceeded = false
            if (hasTrakt) {
                attempt { runTrakt() }
                    .onSuccess { s ->
                        anySucceeded = true
                        movies += s.watchedMovies
                        episodes += s.watchedEpisodes
                        paused += s.pausedItems
                    }
                    .onFailure { failures += it }
            }
            if (hasSimkl) {
                attempt { runSimkl() }
                    .onSuccess { s ->
                        anySucceeded = true
                        movies += s.watchedMovies
                        episodes += s.watchedEpisodes
                        paused += s.pausedItems
                    }
                    .onFailure { failures += it }
            }
            if (anySucceeded && failures.isEmpty()) {
                lastCredKey = credKey
                lastSyncAt = nowMs()
            }
            if (failures.isNotEmpty()) {
                val err = java.io.IOException(
                    "Tracker sync failed (${failures.size} service(s)): ${failures.first().message}",
                    failures.first(),
                )
                failures.drop(1).forEach { err.addSuppressed(it) }
                throw err
            }
            SyncSummary(movies, episodes, paused)
        }
    }

    // ------------------------------------------------------------ Trakt

    private suspend fun syncTrakt(prefs: Prefs, playback: PlaybackStore): SyncSummary {
        var watchedMovies = 0
        var watchedEpisodes = 0
        var pausedItems = 0
        var succeeded = 0

        val movies = attempt { traktPages(prefs, "/sync/watched/movies") }.getOrNull()
        if (movies != null) {
            succeeded++
            watchedMovies = mergeTraktWatchedMovies(movies) { key -> playback.markWatched(key, true) }
        }

        val shows = attempt { traktPages(prefs, "/sync/watched/shows", extraQuery = "extended=progress") }.getOrNull()
        if (shows != null) {
            succeeded++
            watchedEpisodes = mergeTraktWatchedShows(shows) { key -> playback.markWatched(key, true) }
        }

        val pauses = attempt { traktPages(prefs, "/sync/playback") }.getOrNull()
        if (pauses != null) {
            succeeded++
            pausedItems = mergeTraktPlayback(pauses) { key, frac, at -> playback.saveRemoteFraction(key, frac, at) }
        }
        if (succeeded == 0) throw java.io.IOException("Trakt sync failed")
        return SyncSummary(watchedMovies, watchedEpisodes, pausedItems)
    }

    /**
     * Paginates Trakt endpoints (`page` + `limit=250`), stopping on empty page,
     * short page, or repeated first item (guards against endpoints that ignore pagination).
     */
    internal suspend fun traktPages(
        prefs: Prefs,
        path: String,
        extraQuery: String = "",
    ): List<JSONObject> = traktPages(path, extraQuery) { queryPath ->
        TraktSession.call(prefs) { fresh -> Net.get("$TRAKT_BASE$queryPath", TraktRepository.headers(fresh)) }
    }

    /** Test seam: [fetch] receives a path+query like "/sync/watched/movies?page=1&limit=250". */
    internal suspend fun traktPages(
        path: String,
        extraQuery: String = "",
        fetch: suspend (pathAndQuery: String) -> String,
    ): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        var firstSignature: String? = null
        for (page in 1..MAX_PAGES) {
            val query = buildString {
                append("page=").append(page).append("&limit=").append(PAGE_LIMIT)
                if (extraQuery.isNotBlank()) append('&').append(extraQuery)
            }
            val body = fetch("$path?$query")
            val arr = runCatching { JSONArray(body) }.getOrNull() ?: break
            if (arr.length() == 0) break
            val sig = arr.optJSONObject(0)?.toString().orEmpty()
            if (page > 1 && sig.isNotEmpty() && sig == firstSignature) break
            if (page == 1) firstSignature = sig
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { out += it }
            }
            if (arr.length() < PAGE_LIMIT) break
        }
        return out
    }

    // ------------------------------------------------------------ Simkl

    private suspend fun syncSimkl(prefs: Prefs, playback: PlaybackStore): SyncSummary {
        var watchedMovies = 0
        var watchedEpisodes = 0
        var pausedItems = 0

        var succeeded = 0
        val headers: (Prefs) -> Map<String, String> = { p ->
            mapOf(
                "Authorization" to "Bearer ${p.simklAccessToken.trim()}",
                "simkl-api-key" to p.simklClientId.trim(),
            )
        }

        val moviesBody = attempt {
            Simkl.call(prefs) { fresh ->
                val cid = java.net.URLEncoder.encode(fresh.simklClientId.trim(), "UTF-8")
                Net.get("$SIMKL_BASE/sync/all-items/movies/completed?client_id=$cid", headers(fresh))
            }
        }.getOrNull()
        if (!moviesBody.isNullOrBlank()) {
            succeeded++
            val root = runCatching { JSONObject(moviesBody) }.getOrNull()
            if (root != null) watchedMovies = mergeSimklWatchedMovies(root) { key -> playback.markWatched(key, true) }
        }

        val showsBody = attempt {
            Simkl.call(prefs) { fresh ->
                val cid = java.net.URLEncoder.encode(fresh.simklClientId.trim(), "UTF-8")
                Net.get(
                    // `completed` only: `all` would return plan_to_watch, hold and dropped
                    // shows too, and the merge marks every episode of every returned show
                    // watched — a single planned show would become fully seen locally.
                    "$SIMKL_BASE/sync/all-items/shows/completed?extended=full&include_all_episodes=yes&client_id=$cid",
                    headers(fresh),
                )
            }
        }.getOrNull()
        if (!showsBody.isNullOrBlank()) {
            succeeded++
            val root = runCatching { JSONObject(showsBody) }.getOrNull()
            if (root != null) watchedEpisodes = mergeSimklWatchedShows(root) { key -> playback.markWatched(key, true) }
        }

        val pausesBody = attempt {
            Simkl.call(prefs) { fresh ->
                val cid = java.net.URLEncoder.encode(fresh.simklClientId.trim(), "UTF-8")
                Net.get("$SIMKL_BASE/sync/playback?client_id=$cid", headers(fresh))
            }
        }.getOrNull()
        if (!pausesBody.isNullOrBlank()) {
            succeeded++
            val arr = runCatching { JSONArray(pausesBody) }.getOrNull()
            if (arr != null) {
                pausedItems = mergeSimklPlayback(arr) { key, frac, at -> playback.saveRemoteFraction(key, frac, at) }
            }
        }
        if (succeeded == 0) throw java.io.IOException("Simkl sync failed")
        return SyncSummary(watchedMovies, watchedEpisodes, pausedItems)
    }

    // ------------------------------------------------------------ parsed merge helpers (test seam)

    internal fun mergeTraktWatchedMovies(
        items: List<JSONObject>,
        markWatched: (String) -> Unit,
    ): Int {
        var count = 0
        for (item in items) {
            val ids = item.optJSONObject("movie")?.optJSONObject("ids") ?: continue
            applyWatchedMovie(ids.optInt("tmdb"), ids.strOrNull("imdb"), markWatched)
            count++
        }
        return count
    }

    internal fun mergeTraktWatchedShows(
        items: List<JSONObject>,
        markWatched: (String) -> Unit,
    ): Int {
        var count = 0
        for (item in items) {
            val ids = item.optJSONObject("show")?.optJSONObject("ids") ?: continue
            val tmdb = ids.optInt("tmdb")
            val imdb = ids.strOrNull("imdb")
            val seasons = item.optJSONArray("seasons") ?: continue
            for (s in 0 until seasons.length()) {
                val seasonObj = seasons.optJSONObject(s) ?: continue
                val seasonNo = seasonObj.optInt("number", -1)
                if (seasonNo < 0) continue
                val eps = seasonObj.optJSONArray("episodes") ?: continue
                for (e in 0 until eps.length()) {
                    val epNo = eps.optJSONObject(e)?.optInt("number", 0) ?: 0
                    if (epNo <= 0) continue
                    applyWatchedEpisode(tmdb, imdb, seasonNo, epNo, markWatched)
                    count++
                }
            }
        }
        return count
    }

    internal fun mergeTraktPlayback(
        items: List<JSONObject>,
        saveRemoteFraction: (String, Float, Long) -> Unit,
    ): Int {
        var count = 0
        for (item in items) {
            val at = item.strOrNull("updated_at")?.takeIf { it.isNotBlank() }
                ?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }
                ?: 0L
            val frac = (item.optDouble("progress", 0.0) / 100.0).toFloat()
            if (!frac.isFinite() || frac <= 0.01f || frac >= 0.92f) continue
            when (item.str("type")) {
                "movie" -> {
                    val ids = item.optJSONObject("movie")?.optJSONObject("ids") ?: continue
                    applyPausedMovie(ids.optInt("tmdb"), ids.strOrNull("imdb"), frac, at, saveRemoteFraction)
                    count++
                }
                "episode" -> {
                    val ids = item.optJSONObject("show")?.optJSONObject("ids") ?: continue
                    val ep = item.optJSONObject("episode") ?: continue
                    val sNo = ep.optInt("season", -1)
                    val eNo = ep.optInt("number", 0)
                    if (sNo >= 0 && eNo > 0) {
                        applyPausedEpisode(ids.optInt("tmdb"), ids.strOrNull("imdb"), sNo, eNo, frac, at, saveRemoteFraction)
                        count++
                    }
                }
            }
        }
        return count
    }

    internal fun mergeSimklWatchedMovies(
        root: JSONObject,
        markWatched: (String) -> Unit,
    ): Int {
        val arr = root.optJSONArray("movies") ?: return 0
        var count = 0
        for (i in 0 until arr.length()) {
            val ids = arr.optJSONObject(i)?.optJSONObject("movie")?.optJSONObject("ids") ?: continue
            val tmdb = ids.str("tmdb").toIntOrNull() ?: ids.optInt("tmdb")
            applyWatchedMovie(tmdb, ids.strOrNull("imdb"), markWatched)
            count++
        }
        return count
    }

    internal fun mergeSimklWatchedShows(
        root: JSONObject,
        markWatched: (String) -> Unit,
    ): Int {
        val arr = root.optJSONArray("shows") ?: return 0
        var count = 0
        for (i in 0 until arr.length()) {
            val entry = arr.optJSONObject(i) ?: continue
            // Belt and braces for the endpoint filter: a non-completed status in the
            // payload must not turn into watched episodes. The status can sit on the
            // entry or inside the show object depending on the extended fields.
            val status = (entry.strOrNull("status") ?: entry.optJSONObject("show")?.strOrNull("status"))
                .orEmpty()
                .lowercase(java.util.Locale.US)
            if (status.isNotBlank() && status != "completed") continue
            val ids = entry.optJSONObject("show")?.optJSONObject("ids") ?: continue
            val tmdb = ids.str("tmdb").toIntOrNull() ?: ids.optInt("tmdb")
            val imdb = ids.strOrNull("imdb")
            val seasons = entry.optJSONArray("seasons") ?: continue
            for (s in 0 until seasons.length()) {
                val sObj = seasons.optJSONObject(s) ?: continue
                val sNo = sObj.optInt("number", -1)
                if (sNo < 0) continue
                val eps = sObj.optJSONArray("episodes") ?: continue
                for (e in 0 until eps.length()) {
                    val epObj = eps.optJSONObject(e) ?: continue
                    val eNo = epObj.optInt("number", epObj.optInt("episode", 0))
                    if (eNo <= 0) continue
                    applyWatchedEpisode(tmdb, imdb, sNo, eNo, markWatched)
                    count++
                }
            }
        }
        return count
    }

    internal fun mergeSimklPlayback(
        arr: JSONArray,
        saveRemoteFraction: (String, Float, Long) -> Unit,
    ): Int {
        var count = 0
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val frac = (item.optDouble("progress", 0.0) / 100.0).toFloat()
            if (!frac.isFinite() || frac <= 0.01f || frac >= 0.92f) continue
            // Simkl's playback list carries no per-item timestamp: 0 keeps the
            // store's fail-closed rule (undated remote never overwrites local).
            val at = 0L
            when (item.str("type")) {
                "movie" -> {
                    val ids = item.optJSONObject("movie")?.optJSONObject("ids") ?: continue
                    val tmdb = ids.str("tmdb").toIntOrNull() ?: ids.optInt("tmdb")
                    applyPausedMovie(tmdb, ids.strOrNull("imdb"), frac, at, saveRemoteFraction)
                    count++
                }
                "episode" -> {
                    val ids = item.optJSONObject("show")?.optJSONObject("ids") ?: continue
                    val tmdb = ids.str("tmdb").toIntOrNull() ?: ids.optInt("tmdb")
                    val ep = item.optJSONObject("episode") ?: continue
                    val sNo = ep.optInt("season", -1)
                    val eNo = ep.optInt("number", ep.optInt("episode", 0))
                    if (sNo >= 0 && eNo > 0) {
                        applyPausedEpisode(tmdb, ids.strOrNull("imdb"), sNo, eNo, frac, at, saveRemoteFraction)
                        count++
                    }
                }
            }
        }
        return count
    }

    // ------------------------------------------------------------ local merge helpers

    // Keys match the app's own play keys (OnDemandHome.playKey): "imdb:tt...",
    // "tmdb:movie:<id>", "tmdb:tv:<id>" and an episode suffix "S1E2".
    internal fun movieKey(tmdbId: Int): String = "tmdb:movie:$tmdbId"

    internal fun episodeKey(tmdbId: Int, season: Int, episode: Int): String =
        "tmdb:tv:$tmdbId:S${season}E$episode"

    internal fun applyWatchedMovie(tmdbId: Int, imdbId: String?, markWatched: (String) -> Unit) {
        if (tmdbId > 0) markWatched(movieKey(tmdbId))
        imdbId?.takeIf { it.startsWith("tt") }?.let { markWatched("imdb:$it") }
    }

    internal fun applyWatchedEpisode(
        tmdbId: Int,
        imdbId: String?,
        season: Int,
        episode: Int,
        markWatched: (String) -> Unit,
    ) {
        val tag = "S${season}E$episode"
        if (tmdbId > 0) markWatched(episodeKey(tmdbId, season, episode))
        imdbId?.takeIf { it.startsWith("tt") }?.let { markWatched("imdb:$it:$tag") }
    }

    internal fun applyPausedMovie(
        tmdbId: Int,
        imdbId: String?,
        fraction: Float,
        at: Long,
        saveRemoteFraction: (String, Float, Long) -> Unit,
    ) {
        if (tmdbId > 0) saveRemoteFraction(movieKey(tmdbId), fraction, at)
        imdbId?.takeIf { it.startsWith("tt") }?.let { saveRemoteFraction("imdb:$it", fraction, at) }
    }

    internal fun applyPausedEpisode(
        tmdbId: Int,
        imdbId: String?,
        season: Int,
        episode: Int,
        fraction: Float,
        at: Long,
        saveRemoteFraction: (String, Float, Long) -> Unit,
    ) {
        val tag = "S${season}E$episode"
        if (tmdbId > 0) saveRemoteFraction(episodeKey(tmdbId, season, episode), fraction, at)
        imdbId?.takeIf { it.startsWith("tt") }?.let { saveRemoteFraction("imdb:$it:$tag", fraction, at) }
    }

}
