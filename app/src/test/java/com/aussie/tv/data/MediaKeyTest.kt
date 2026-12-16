package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * One resume-key format for the whole app (ME2). A title that is opened from a shelf,
 * from a cloud file or from the tracker must land on the same key.
 */
class MediaKeyTest {

    @Test
    fun anImdbIdWinsOverATmdbId() {
        assertEquals("imdb:tt0133093", MediaKeys.forTitle(imdbId = "tt0133093", tmdbId = 603, type = "movie"))
        assertEquals("imdb:tt0133093", MediaKeys.forTitle(imdbId = "tt0133093", tmdbId = 1399, type = "tv"))
    }

    @Test
    fun tmdbIsTheFallbackAndTheKindIsAlwaysMovieOrTv() {
        assertEquals("tmdb:movie:603", MediaKeys.forTitle(tmdbId = 603, type = "movie"))
        // "show", "series" and "tv" are the same kind, so one show has one key.
        assertEquals("tmdb:tv:1399", MediaKeys.forTitle(tmdbId = 1399, type = "show"))
        assertEquals("tmdb:tv:1399", MediaKeys.forTitle(tmdbId = 1399, type = "series"))
        assertEquals("tmdb:tv:1399", MediaKeys.forTitle(tmdbId = 1399, type = "tv"))
        // A film request that names an episode is a show.
        assertEquals("tmdb:tv:1399:S1E2", MediaKeys.forTitle(tmdbId = 1399, type = "movie", season = 1, episode = 2))
    }

    @Test
    fun anEpisodeAddsItsOwnSuffix() {
        assertEquals("imdb:tt0903747:S5E14", MediaKeys.forTitle(imdbId = "tt0903747", type = "show", season = 5, episode = 14))
        // No episode number: the title-level key, which is what track memory uses.
        assertEquals("imdb:tt0903747", MediaKeys.forTitle(imdbId = "tt0903747", type = "show"))
    }

    @Test
    fun aNameIsTheLastResortAndNothingGivesNull() {
        assertEquals("name:movie:the fall guy", MediaKeys.forTitle(name = "  The Fall Guy  ", type = "movie"))
        assertNull(MediaKeys.forTitle())
        assertNull(MediaKeys.forTitle(imdbId = "  ", tmdbId = 0, type = "movie", name = "  "))
        // A non-IMDb provider id is not an IMDb id.
        assertNull(MediaKeys.forTitle(imdbId = "xv:1234"))
    }

    @Test
    fun requestsAndRefsUseTheSameFormat() {
        val film = PlayRequest(title = "T", subtitle = "S", url = "http://example.com/v", imdbId = "tt0133093", tmdbId = 603)
        assertEquals("imdb:tt0133093", film.progressKey)

        val show = PlayRequest(title = "T", subtitle = "S", url = "http://example.com/v", tmdbId = 1399, mediaType = "show")
        assertEquals("tmdb:tv:1399", show.progressKey)

        val episode = PlayRequest(
            title = "T", subtitle = "S", url = "http://example.com/v",
            tmdbId = 1399, mediaType = "show", season = 1, episode = 2,
        )
        assertEquals("tmdb:tv:1399:S1E2", episode.progressKey)

        // An explicit key still wins: a channel or a provider title keeps its own.
        assertEquals("xv:1234", film.copy(mediaKey = "xv:1234").progressKey)
    }

    @Test
    fun legacyBareTmdbKeysMapToTheirNewSpelling() {
        assertEquals("tmdb:603", MediaKeys.legacyKey("tmdb:movie:603"))
        assertEquals("tmdb:1399:S1E2", MediaKeys.legacyKey("tmdb:tv:1399:S1E2"))
        // The bare form itself is not legacy: it is what old builds stored.
        assertNull(MediaKeys.legacyKey("tmdb:603"))
        assertNull(MediaKeys.legacyKey("tmdb:603:S1E2"))
        assertNull(MediaKeys.legacyKey("imdb:tt0133093"))
        assertNull(MediaKeys.legacyKey("name:movie:the fall guy"))
    }
}
