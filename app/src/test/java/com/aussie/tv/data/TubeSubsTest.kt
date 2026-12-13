package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class TubeSubsTest {

    private val now = Instant.parse("2026-12-09T00:00:00Z").toEpochMilli()

    private val sampleFeed = """
        <feed>
          <entry>
            <yt:videoId>abc123</yt:videoId>
            <title>Hello &amp; World &lt;3</title>
            <author><name>MrBeast</name></author>
            <published>2026-12-08T10:00:00+00:00</published>
            <media:group>
              <media:thumbnail url="https://i.ytimg.com/vi/abc123/hqdefault.jpg" width="480" height="360"/>
            </media:group>
          </entry>
          <entry>
            <yt:videoId>short9</yt:videoId>
            <title>A short</title>
            <link rel="alternate" href="https://www.youtube.com/shorts/short9"/>
            <published>2026-12-08T11:00:00+00:00</published>
          </entry>
        </feed>
    """.trimIndent()

    @Test fun parsesEntriesAndSkipsShorts() {
        val entries = TubeSubs.parseFeed(sampleFeed)
        assertEquals(1, entries.size)
        val e = entries.first()
        assertEquals("abc123", e.videoId)
        assertEquals("Hello & World <3", e.title)
        assertEquals("MrBeast", e.channel)
        assertEquals("https://i.ytimg.com/vi/abc123/hqdefault.jpg", e.thumb)
        assertTrue(e.publishedMs > 0L)
    }

    @Test fun entryMapsToPlayableVideo() {
        val video = TubeSubs.parseFeed(sampleFeed).first().toVideo()
        assertEquals("abc123", video.videoId)
        assertEquals("MrBeast", video.channel)
        assertFalse(video.live)
        assertEquals("https://www.youtube.com/watch?v=abc123", video.watchUrl)
    }

    @Test fun unescapeHandlesEntities() {
        assertEquals("a & b < c > d \"e\" 'f'", TubeSubs.unescape("a &amp; b &lt; c &gt; d &quot;e&quot; &#39;f&#39;"))
    }

    @Test fun uploadAgeReadsLikeYouTube() {
        assertEquals("just now", TubeSubs.uploadAge(now, now))
        assertEquals("5 minutes ago", TubeSubs.uploadAge(now - 5 * 60_000L, now))
        assertEquals("1 hour ago", TubeSubs.uploadAge(now - 60 * 60_000L, now))
        assertEquals("3 days ago", TubeSubs.uploadAge(now - 3 * 24 * 60 * 60_000L, now))
        assertEquals("2 weeks ago", TubeSubs.uploadAge(now - 14L * 24 * 60 * 60_000L, now))
        assertEquals("", TubeSubs.uploadAge(0L, now))
    }

    @Test fun mergeDedupesAndSortsNewestFirst() {
        val older = TubeSubs.FeedEntry("v1", "Older", "A", "t1", now - 10_000L)
        val newer = TubeSubs.FeedEntry("v2", "Newer", "B", "t2", now)
        val dup = TubeSubs.FeedEntry("v1", "Older copy", "A", "t1", now - 10_000L)
        val merged = TubeSubs.merge(listOf(listOf(older), listOf(newer, dup)))
        assertEquals(2, merged.size)
        assertEquals("v2", merged[0].videoId)
        assertEquals("v1", merged[1].videoId)
    }

    @Test fun extractClientReadsTvPageShorthand() {
        val raw = """ytcfg.set({"clientId":"107.apps.googleusercontent.com","u":"GOCSPX-abc"});"""
        val client = TubeAuth.extractClient(raw)
        assertEquals("107.apps.googleusercontent.com", client?.first)
        assertEquals("GOCSPX-abc", client?.second)
    }

    @Test fun extractClientReadsQuotedJsonBothOrders() {
        val raw = """{"clientSecret":"SEC2","clientId":"202.apps.googleusercontent.com"}"""
        val client = TubeAuth.extractClient(raw)
        assertEquals("202.apps.googleusercontent.com", client?.first)
        assertEquals("SEC2", client?.second)
    }

    @Test fun extractClientReadsMinifiedSecretKey() {
        val raw = """{clientId:"404.apps.googleusercontent.com",a:"GOCSPX-minified"}"""
        val client = TubeAuth.extractClient(raw)
        assertEquals("404.apps.googleusercontent.com", client?.first)
        assertEquals("GOCSPX-minified", client?.second)
    }

    @Test fun extractClientNullWhenNoSecret() {
        val raw = """{"clientId":"303.apps.googleusercontent.com"}"""
        assertNull(TubeAuth.extractClient(raw))
    }
}
