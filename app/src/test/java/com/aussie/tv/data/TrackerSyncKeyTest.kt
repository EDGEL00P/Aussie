package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** Tracker state must land on the keys the app reads: MediaKeys.forTitle / progressKey. */
class TrackerSyncKeyTest {

    @Test
    fun movieKeysMatchMediaKeys() {
        assertEquals("tmdb:movie:27205", TrackerSync.movieKey(27205))
        assertEquals(MediaKeys.forTitle(tmdbId = 27205, type = "movie"), TrackerSync.movieKey(27205))
    }

    @Test
    fun episodeKeysMatchMediaKeys() {
        assertEquals("tmdb:tv:1399:S1E2", TrackerSync.episodeKey(1399, 1, 2))
        assertEquals("tmdb:tv:1399:S10E24", TrackerSync.episodeKey(1399, 10, 24))
        assertEquals(
            MediaKeys.forTitle(tmdbId = 1399, type = "show", season = 1, episode = 2),
            TrackerSync.episodeKey(1399, 1, 2),
        )
        assertEquals(
            MediaKeys.forTitle(tmdbId = 1399, type = "show", season = 10, episode = 24),
            TrackerSync.episodeKey(1399, 10, 24),
        )
    }
}
