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
    fun readsTvHtml5TileHeaderAndMetadata() {
        // The TV layout keeps title, artwork and duration in nested renderers.
        val json = """
        {
          "contents": {
            "items": [
              {
                "tileRenderer": {
                  "onSelectCommand": { "watchEndpoint": { "videoId": "tvh5tile001" } },
                  "header": {
                    "tileHeaderRenderer": {
                      "thumbnail": { "thumbnails": [
                        { "url": "https://i.ytimg.com/vi/tvh5tile001/default.jpg", "width": 120 },
                        { "url": "https://i.ytimg.com/vi/tvh5tile001/hq720.jpg", "width": 1280 }
                      ] },
                      "thumbnailOverlays": [
                        { "thumbnailOverlayTimeStatusRenderer": {
                          "text": { "simpleText": "14:05" }, "style": "DEFAULT"
                        } }
                      ]
                    }
                  },
                  "metadata": {
                    "tileMetadataRenderer": {
                      "title": { "simpleText": "TV Tile" },
                      "lines": [
                        { "lineRenderer": { "items": [
                          { "lineItemRenderer": { "text": { "simpleText": "Tile Channel" } } }
                        ] } },
                        { "lineRenderer": { "items": [
                          { "lineItemRenderer": { "text": { "simpleText": "2.1M views" } } }
                        ] } },
                        { "lineRenderer": { "items": [
                          { "lineItemRenderer": { "text": { "simpleText": "3 days ago" } } }
                        ] } }
                      ]
                    }
                  }
                }
              },
              {
                "tileRenderer": {
                  "onSelectCommand": { "watchEndpoint": { "videoId": "tvh5tile002" } },
                  "metadata": {
                    "tileMetadataRenderer": {
                      "title": { "simpleText": "Shuffled Tile" },
                      "lines": [
                        { "lineRenderer": { "items": [
                          { "lineItemRenderer": { "text": { "simpleText": "870K views" } } }
                        ] } },
                        { "lineRenderer": { "items": [
                          { "lineItemRenderer": { "text": { "simpleText": "Other Channel" } } }
                        ] } },
                        { "lineRenderer": { "items": [
                          { "lineItemRenderer": { "text": { "simpleText": "Streamed 1 month ago" } } }
                        ] } }
                      ]
                    }
                  }
                }
              }
            ]
          }
        }
        """.trimIndent()

        val videos = TubeAccount.parseSubscriptionVideos(json)
        assertEquals(2, videos.size)
        val v = videos[0]
        assertEquals("tvh5tile001", v.videoId)
        assertEquals("TV Tile", v.title)
        assertEquals("Tile Channel", v.channel)
        assertEquals("https://i.ytimg.com/vi/tvh5tile001/hq720.jpg", v.thumbnail)
        assertEquals(845L, v.durationSec)
        assertEquals(2_100_000L, v.views)
        assertEquals("3 days ago", v.published)
        // The same three lines in a different order must still read correctly.
        assertEquals("Other Channel", videos[1].channel)
        assertEquals(870_000L, videos[1].views)
        assertEquals("Streamed 1 month ago", videos[1].published)
    }

    @Test
    fun readsTvHtml5LiveOverlayAsLive() {
        val json = """
        {"tileRenderer": {
          "onSelectCommand": { "watchEndpoint": { "videoId": "tvlive00001" } },
          "header": { "tileHeaderRenderer": {
            "thumbnail": { "thumbnails": [ { "url": "https://i.ytimg.com/vi/tvlive00001/hq720.jpg", "width": 1280 } ] },
            "thumbnailOverlays": [
              { "thumbnailOverlayTimeStatusRenderer": { "text": { "simpleText": "LIVE" }, "style": "LIVE" } }
            ]
          } },
          "metadata": { "tileMetadataRenderer": { "title": { "simpleText": "A Live Thing" } } }
        }}
        """.trimIndent()

        val videos = TubeAccount.parseSubscriptionVideos(json)
        assertEquals(1, videos.size)
        assertTrue(videos[0].live)
        assertEquals("A Live Thing", videos[0].title)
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
