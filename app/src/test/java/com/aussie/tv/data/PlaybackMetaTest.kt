package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Release names in torrent and file names resolve to the episode progress relies on. */
class PlaybackMetaTest {

    @Test
    fun episodeMarkersNeedCleanEdges() {
        assertEquals(1 to 2, PlaybackMeta.episodeOf("Show.Name.S01E02.1080p.WEB"))
        assertEquals(1 to 2, PlaybackMeta.episodeOf("Show Name 1x02 720p"))
        assertEquals(3 to 4, PlaybackMeta.episodeOf("Show.Name.s03e04"))
        // A frame size or a year is not an episode (L22).
        assertNull(PlaybackMeta.episodeOf("Show.Name.1920x1080.mp4"))
        assertNull(PlaybackMeta.episodeOf("Movie.2024.1080p"))
        assertNull(PlaybackMeta.episodeOf("No markers here"))
    }
}
