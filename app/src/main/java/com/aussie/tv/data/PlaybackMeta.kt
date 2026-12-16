package com.aussie.tv.data

import java.util.Locale

/** Turns a torrent/file name into the identity Trakt and AniSkip need. */
object PlaybackMeta {

    suspend fun enrich(prefs: Prefs, request: PlayRequest, hint: String): PlayRequest {
        val key = request.mediaKey ?: "file:${hint.hashCode()}"
        if (!prefs.hasMetadata) return request.copy(mediaKey = key)

        val episode = episodeOf(hint)
        // The kind of title this release is: a named episode makes it a show.
        val show = request.mediaType in SHOW_TYPES || episode != null
        // A known IMDb id is the canonical lookup: the request's own identity wins.
        val known = request.imdbId?.takeIf { it.startsWith("tt") }?.let { id ->
            attempt { MetadataRepository.byImdbId(prefs, id) }.getOrNull()
        }
        val hit = known ?: bestMatch(prefs, cleanTitle(hint), if (show) "tv" else "movie", yearOf(hint))
            ?: return request.copy(mediaKey = key)

        val isShow = hit.mediaType == "tv" || episode != null || request.season != null || request.episode != null
        val season = if (isShow) episode?.first ?: request.season else null
        val number = if (isShow) episode?.second ?: request.episode else null

        // The app's one key format (ME2). An IMDb id wins, so this file and the same
        // title on a shelf share one resume point; a search hit carries no IMDb id,
        // so it is asked for once here.
        val imdb = request.imdbId?.takeIf { it.startsWith("tt") } ?: imdbFor(prefs, hit)
        // TMDB ids are Longs: keep null instead of overflowing to a negative Int (H18).
        val tmdb = hit.id.takeIf { it in 1L..Int.MAX_VALUE.toLong() }?.toInt()
        val resolvedKey = MediaKeys.forTitle(imdb, tmdb, hit.mediaType, season, number) ?: key

        return request.copy(
            mediaKey = resolvedKey,
            mediaType = if (isShow) "show" else "movie",
            tmdbId = tmdb,
            season = season,
            episode = number,
            artUrl = hit.backdropUrl ?: request.artUrl,
        )
    }

    /** IMDb ids already looked up, by "<type>:<tmdb id>". Blank means TMDB has none. */
    private val imdbByTmdb = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * IMDb id for a TMDB title: already known, or one lookup that is kept for the
     * session. A pack of files therefore asks once, not once per file.
     */
    private suspend fun imdbFor(prefs: Prefs, hit: TmdbTitle): String? {
        hit.imdbId?.takeIf { it.startsWith("tt") }?.let { return it }
        if (hit.id <= 0L) return null
        val cacheKey = "${hit.mediaType}:${hit.id}"
        imdbByTmdb[cacheKey]?.let { return it.ifBlank { null } }
        val id = attempt { MetadataRepository.details(prefs, hit.mediaType, hit.id) }
            .getOrNull()?.imdbId?.takeIf { it.startsWith("tt") }
        if (imdbByTmdb.size > 200) imdbByTmdb.clear()
        imdbByTmdb[cacheKey] = id.orEmpty()
        return id
    }

    private val EPISODE_SE = Regex("""(?i)(?<![a-z0-9])(?:s|season\s*)(\d{1,2})[\s._-]*e(?:pisode\s*)?(\d{1,3})(?![a-z0-9])""")
    private val EPISODE_X = Regex("""(?i)(?<![a-z0-9])(\d{1,2})x(\d{2,3})(?![a-z0-9])""")
    private val EPISODE_X_SHORT = Regex("""(?i)(?<![a-z0-9])(\d{1,2})x(\d)(?![a-z0-9])""")
    private val NON_EPISODE_X = setOf("2x2", "3x3", "4x4", "4x3", "6x6", "8x8", "16x9", "21x9", "9x16")
    private val RELEASE_YEAR = Regex("""(?<!\d)(19\d{2}|20\d{2})(?!\d)""")

    /** S01E02, 1x02, s1e2 - episode numbers in release names. Rejects ratios/drivetrains like 4x4 or 16x9. */
    fun episodeOf(name: String): Pair<Int, Int>? {
        val match = EPISODE_SE.find(name)
            ?: EPISODE_X.find(name)
            ?: EPISODE_X_SHORT.find(name)?.takeUnless { it.value.lowercase(Locale.US) in NON_EPISODE_X }
            ?: return null
        val season = match.groupValues[1].toIntOrNull() ?: return null
        val number = match.groupValues[2].toIntOrNull() ?: return null
        if (season <= 0 || number <= 0) return null
        return season to number
    }

    /** Release year in a torrent or file name, e.g. "Dune.2021.2160p" -> 2021. */
    fun yearOf(name: String): Int? =
        RELEASE_YEAR.findAll(name)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .lastOrNull { it in 1900..2099 }

    private val SHOW_TYPES = setOf("show", "tv", "series")

    private class RankedTitle(val title: TmdbTitle, val score: Double, val yearDelta: Int, val index: Int)

    /**
     * The title a release name refers to. TMDB's own order often puts a popular
     * unrelated title above the exact one, so the candidates are re-ranked here:
     * the closest name wins, release year breaks remake ties (H9), the wanted
     * kind of title breaks remaining ties, and a non-match is never taken.
     */
    private suspend fun bestMatch(prefs: Prefs, phrase: String, mediaType: String, year: Int? = null): TmdbTitle? =
        attempt { MetadataRepository.searchRanked(prefs, phrase) }.getOrNull()
            ?.withIndex()
            ?.mapNotNull { (index, title) ->
                val score = SearchText.match(phrase, title.title).score
                val titleYear = title.releaseDate.take(4).toIntOrNull()
                val delta = when {
                    year == null || titleYear == null -> 10
                    year == titleYear -> 0
                    kotlin.math.abs(year - titleYear) <= 1 -> 1
                    else -> 20
                }
                if (score > 0.0) RankedTitle(title, score, delta, index) else null
            }
            ?.minWithOrNull(
                compareBy<RankedTitle> { -it.score }
                    .thenBy { it.yearDelta }
                    .thenBy { if (it.title.mediaType == mediaType) 0 else 1 }
                    .thenBy { it.index },
            )
            ?.title

    /** Strip release noise before searching TMDB - shared with every other search. */
    fun cleanTitle(raw: String): String =
        SearchText.searchPhrase(raw).take(90).lowercase(Locale.US)
}
