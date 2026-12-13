package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Every YouTube link shape must land on a page the YouTube screen can draw. */
class YouTubeRouteTest {

    @Test
    fun videoLinksRouteToThePlayer() {
        val id = "yFTvbcNhEgc"
        assertEquals(TubeRoute.Watch(id), YouTubeRepository.route("https://www.youtube.com/watch?v=$id"))
        assertEquals(
            TubeRoute.Watch(id),
            YouTubeRepository.route("https://www.youtube.com/watch?v=$id&list=PL123&index=2"),
        )
        assertEquals(TubeRoute.Watch(id), YouTubeRepository.route("https://youtu.be/$id?t=30"))
        assertEquals(TubeRoute.Watch(id), YouTubeRepository.route("https://www.youtube.com/shorts/$id"))
        assertEquals(TubeRoute.Watch(id), YouTubeRepository.route("https://www.youtube.com/live/$id"))
        assertEquals(TubeRoute.Watch(id), YouTubeRepository.route("youtube.com/watch?v=$id"))
    }

    @Test
    fun listAndChannelLinksRouteToTheirPages() {
        assertEquals(
            TubeRoute.Playlist("https://www.youtube.com/playlist?list=PL42vqeeT-FNUi3ggRdAk9mVIsfL6ZxIYH"),
            YouTubeRepository.route("https://www.youtube.com/playlist?list=PL42vqeeT-FNUi3ggRdAk9mVIsfL6ZxIYH"),
        )
        assertEquals(
            TubeRoute.Channel("https://www.youtube.com/@NettwerkMusic"),
            YouTubeRepository.route("https://www.youtube.com/@NettwerkMusic"),
        )
        assertEquals(
            TubeRoute.Channel("https://www.youtube.com/@NettwerkMusic"),
            YouTubeRepository.route("@NettwerkMusic"),
        )
        assertEquals(
            TubeRoute.Channel("https://www.youtube.com/channel/UCmVE1oDNf5IjExOGfdbL3SA"),
            YouTubeRepository.route("https://www.youtube.com/channel/UCmVE1oDNf5IjExOGfdbL3SA/videos"),
        )
    }

    @Test
    fun searchAndFeedLinksOpenInsideTheScreen() {
        assertEquals(
            TubeRoute.Search("angus and julia stone"),
            YouTubeRepository.route("https://www.youtube.com/results?search_query=angus%20and%20julia%20stone"),
        )
        assertEquals(TubeRoute.Trending("Trending"), YouTubeRepository.route("https://www.youtube.com/feed/trending"))
        assertEquals(TubeRoute.SignIn, YouTubeRepository.route("https://www.youtube.com/feed/subscriptions"))
        assertEquals(TubeRoute.SignIn, YouTubeRepository.route("https://www.youtube.com/playlist?list=WL"))
    }

    @Test
    fun rarePagesAndPlainWordsStayOut() {
        assertEquals(
            TubeRoute.Unsupported,
            YouTubeRepository.route("https://www.youtube.com/clip/Ugkx123"),
        )
        assertEquals(
            TubeRoute.Unsupported,
            YouTubeRepository.route("https://example.com/watch?v=yFTvbcNhEgc"),
        )
        assertNull(YouTubeRepository.route("big jet plane"))
        assertNull(YouTubeRepository.route(""))
    }
}
