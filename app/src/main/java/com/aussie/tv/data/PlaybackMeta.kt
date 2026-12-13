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
        val hit = known ?: bestMatch(prefs, cleanTitle(hint), if (show) "tv" else "movie")
            ?: return request.copy(mediaKey = key)

        val isShow = hit.mediaType == "tv" || episode != null
        val season = if (isShow) episode?.first else null
        val number = if (isShow) episode?.second else null

        return request.copy(
            mediaKey = "tmdb:${hit.id}:S${season ?: 0}E${number ?: 0}",
            mediaType = if (isShow) "show" else "movie",
            // TMDB ids are Longs: clamp instead of overflowing to a negative Int (H18).
            tmdbId = hit.id.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
            season = season,
            episode = number,
            artUrl = hit.backdropUrl ?: request.artUrl,
        )
    }

    private val EPISODE_SE = Regex("""(?i)(?<![a-z0-9])(?:s|season\s*)(\d{1,2})[\s._-]*e(?:pisode\s*)?(\d{1,3})(?![a-z0-9])""")
    private val EPISODE_X = Regex("""(?i)(?<![a-z0-9])(\d{1,2})x(\d{1,3})(?![a-z0-9])""")

    /** S01E02, 1x02, s1e2 - episode numbers in release names. */
    fun episodeOf(name: String): Pair<Int, Int>? {
        val match = EPISODE_SE.find(name) ?: EPISODE_X.find(name) ?: return null
        val season = match.groupValues[1].toIntOrNull() ?: return null
        val number = match.groupValues[2].toIntOrNull() ?: return null
        if (season <= 0 || number <= 0) return null
        return season to number
    }

    private val SHOW_TYPES = setOf("show", "tv", "series")

    private class RankedTitle(val title: TmdbTitle, val score: Double, val index: Int)

    /**
     * The title a release name refers to. TMDB's own order often puts a popular
     * unrelated title above the exact one, so the candidates are re-ranked here:
     * the closest name wins, the wanted kind of title breaks a tie between
     * same-named ones, and a name that does not match at all is never taken (H9).
     */
    private suspend fun bestMatch(prefs: Prefs, phrase: String, mediaType: String): TmdbTitle? =
        attempt { MetadataRepository.searchRanked(prefs, phrase) }.getOrNull()
            ?.withIndex()
            ?.mapNotNull { (index, title) ->
                val score = SearchText.match(phrase, title.title).score
                if (score > 0.0) RankedTitle(title, score, index) else null
            }
            ?.minWithOrNull(
                compareBy<RankedTitle> { -it.score }
                    .thenBy { if (it.title.mediaType == mediaType) 0 else 1 }
                    .thenBy { it.index },
            )
            ?.title

    /** Strip release noise before searching TMDB - shared with every other search. */
    fun cleanTitle(raw: String): String =
        SearchText.searchPhrase(raw).take(90).lowercase(Locale.US)
}
