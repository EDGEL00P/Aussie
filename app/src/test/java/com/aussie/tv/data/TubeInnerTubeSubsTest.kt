package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TubeInnerTubeSubsTest {

    @Test
    fun parsesVideoRenderersFromBrowseFeed() {
        val json = """
        {
          "contents": {
            "section": {
              "items": [
                {
                  "videoRenderer": {
                    "videoId": "abc123def45",
                    "title": { "runs": [ { "text": "Hello World" } ] },
                    "ownerText": { "runs": [ { "text": "Channel One" } ] },
                    "publishedTimeText": { "simpleText": "2 hours ago" },
                    "viewCountText": { "simpleText": "12K views" },
                    "lengthText": { "simpleText": "3:21" },
                    "thumbnail": { "thumbnails": [ { "url": "https://i.ytimg.com/vi/abc123def45/hqdefault.jpg", "width": 480 } ] }
                  }
                },
                {
                  "gridVideoRenderer": {
                    "videoId": "zzz999yyy88",
                    "title": { "simpleText": "Second" },
                    "shortBylineText": { "runs": [ { "text": "Chan Two" } ] },
                    "viewCountText": { "simpleText": "1,234 views" },
                    "thumbnail": { "thumbnails": [ { "url": "//i.ytimg.com/vi/zzz999yyy88/hqdefault.jpg", "width": 120 }, { "url": "//i.ytimg.com/vi/zzz999yyy88/maxres.jpg", "width": 1280 } ] }
                  }
                }
              ]
            }
          }
        }
        """.trimIndent()

        val videos = TubeAccount.parseSubscriptionVideos(json)
        assertEquals(2, videos.size)
        assertEquals("abc123def45", videos[0].videoId)
        assertEquals("Hello World", videos[0].title)
        assertEquals("Channel One", videos[0].channel)
        assertEquals("2 hours ago", videos[0].published)
        assertEquals(201L, videos[0].durationSec)
        assertEquals(12_000L, videos[0].views)
        assertEquals("zzz999yyy88", videos[1].videoId)
        assertEquals("https://i.ytimg.com/vi/zzz999yyy88/maxres.jpg", videos[1].thumbnail)
        assertEquals(1234L, videos[1].views)
    }

    @Test
    fun findsContinuationToken() {
        val json = """
        {"contents": {"a": [{"continuationCommand": {"token": "NEXT"}}]}}
        """.trimIndent()
        assertEquals("NEXT", TubeAccount.findContinuation(org.json.JSONObject(json)))
    }

    @Test
    fun skipsBadEntries() {
        val json = """{"videoRenderer":{"title":{"simpleText":"No id"}}}"""
        assertTrue(TubeAccount.parseSubscriptionVideos(json).isEmpty())
    }
}
