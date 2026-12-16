package com.aussie.tv.data

import java.util.Locale

/**
 * The one key format for a title: resume position, watched flag, skip ranges and
 * per-title track memory all use it, so a title cannot end up with two keys.
 *
 * - An IMDb id wins: `imdb:tt0133093`. The Debrid, Cinema and tracker pipelines
 *   already key on it, so the same title opened from a shelf and from a cloud
 *   file shares one resume point.
 * - TMDB is the fallback, because a shelf title with no IMDb id still needs a key
 *   of its own: `tmdb:movie:603`, `tmdb:tv:1399`.
 * - An episode adds `:S1E2`.
 * - The kind is always `movie` or `tv`, never `series` or `show`.
 */
object MediaKeys {

    private val SHOW_TYPES = setOf("show", "shows", "tv", "series", "anime", "episode")

    /** `tv` for a show or any request that names an episode, else `movie`. */
    fun kind(type: String?, season: Int? = null, episode: Int? = null): String {
        if (season != null || episode != null) return "tv"
        val label = type?.trim()?.lowercase(Locale.US) ?: return "movie"
        return if (label in SHOW_TYPES) "tv" else "movie"
    }

    /** The key, or null when the title has no id at all and the caller has its own fallback. */
    fun forTitle(
        imdbId: String? = null,
        tmdbId: Int? = null,
        type: String? = null,
        season: Int? = null,
        episode: Int? = null,
        name: String? = null,
    ): String? {
        val kindName = kind(type, season, episode)
        val base = imdbId?.trim()?.takeIf { it.startsWith("tt") && it.length > 2 }?.let { "imdb:$it" }
            ?: tmdbId?.takeIf { it > 0 }?.let { "tmdb:$kindName:$it" }
            ?: name?.trim()?.takeIf { it.isNotBlank() }?.let { "name:$kindName:${it.lowercase(Locale.US)}" }
            ?: return null
        return if (season != null && episode != null) "$base:S${season}E$episode" else base
    }

    private val LEGACY_TMDB_RE = Regex("""tmdb:(movie|tv):(\d+)(:S\d+E\d+)?""")

    /**
     * The pre-80 storage spelling of a tmdb key, without the kind segment
     * (`tmdb:603`). Older builds wrote resume and watched state under it, so
     * reads fall back to this alias; null when [key] is not a typed tmdb key.
     */
    fun legacyKey(key: String): String? {
        val m = LEGACY_TMDB_RE.matchEntire(key.trim()) ?: return null
        return "tmdb:" + m.groupValues[2] + m.groupValues[3]
    }
}

