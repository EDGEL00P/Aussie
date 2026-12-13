package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Release names and media keys resolve to the identity that progress and scrobbles rely on. */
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

    @Test
    fun mediaKeysResolveToTheRightIdentity() {
        fun ref(key: String?, type: String? = null) =
            PlayRequest(title = "T", subtitle = "S", url = "http://example.com/v", mediaKey = key, mediaType = type)
                .toPlaybackRequest().ref
        // "tmdb:<type>:<id>" and a bare "tmdb:<id>" are different keys (M18).
        assertEquals(MediaRef.Tmdb("tv", 456), ref("tmdb:tv:456"))
        assertEquals(MediaRef.Tmdb("movie", 123), ref("tmdb:123"))
        assertEquals(MediaRef.Imdb("tt1375666", "movie"), ref("imdb:movie:tt1375666"))
        assertEquals(MediaRef.Imdb("tt1375666", "movie"), ref("imdb:tt1375666"))
        assertEquals(MediaRef.Imdb("tt1375666", "show"), ref("imdb:tt1375666:S1E2", "show"))
        assertEquals(MediaRef.YouTube("abc123"), ref("yt:abc123"))
    }
}
