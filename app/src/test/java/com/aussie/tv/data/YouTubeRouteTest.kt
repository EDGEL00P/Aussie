package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
        assertEquals(TubeRoute.Subscriptions, YouTubeRepository.route("https://www.youtube.com/feed/subscriptions"))
        assertEquals(TubeRoute.Subscriptions, YouTubeRepository.route("https://m.youtube.com/feed/subscriptions"))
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

    @Test
    fun theRoutingHintNeverReachesTheQuery() {
        // "youtube" and "yt" pick the tab; the search subject starts after them.
        assertEquals("cats", YouTubeRepository.plainSearchText("youtube cats"))
        assertEquals("cats", YouTubeRepository.plainSearchText("  YT   cats "))
        // "youtube music videos" means "music videos, on this tab": the hint goes.
        assertEquals("music videos", YouTubeRepository.plainSearchText("youtube music videos"))
        // Words that merely start with the same letters are untouched.
        assertEquals("youtube", YouTubeRepository.plainSearchText("youtube"))
        assertEquals("youtuber documentary", YouTubeRepository.plainSearchText("youtuber documentary"))
        assertEquals("yttrium", YouTubeRepository.plainSearchText("yttrium"))
        assertEquals("The.Matrix.1999.1080p", YouTubeRepository.plainSearchText("The.Matrix.1999.1080p"))
        assertEquals("", YouTubeRepository.plainSearchText("   "))
    }

    @Test
    fun signInIsNeverAPlaceBackReturnsTo() {
        val signIn = TubePage(TubeKind.SIGN_IN, "Sign in", key = "signin")
        val subs = TubePage(TubeKind.SUBSCRIPTIONS, "Subscriptions", key = "subs")

        // The blocker: Back out of the page a granted login lands on must never
        // find the sign-in page waiting, or it starts a second login.
        assertFalse(YouTubeRepository.isBackTarget(signIn, subs))
        // Home -> sign-in is not a step either; the panel is a waypoint.
        assertFalse(YouTubeRepository.isBackTarget(null, signIn))
        // Real steps are remembered.
        assertTrue(
            YouTubeRepository.isBackTarget(
                TubePage(TubeKind.SEARCH, "cats", key = "cats"),
                TubePage(TubeKind.CHANNEL, "Channel", key = "https://www.youtube.com/@x"),
            ),
        )
        // Re-selecting the same page does not stack a duplicate.
        val search = TubePage(TubeKind.SEARCH, "cats", key = "cats")
        assertFalse(YouTubeRepository.isBackTarget(search, search.copy(title = "Cats")))
        // A different subject on the same kind is a real step.
        assertTrue(
            YouTubeRepository.isBackTarget(
                TubePage(TubeKind.SEARCH, "cats", key = "cats"),
                TubePage(TubeKind.SEARCH, "dogs", key = "dogs"),
            ),
        )
    }
}
