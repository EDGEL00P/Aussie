package com.aussie.tv.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

/** Parser checks for the source pipelines: addons, Torznab, RSS and Prowlarr. */
class SourceParseTest {

    @Test
    fun addonFileIndexIsReadFromTheStreamRoot() {
        val root = JSONObject(
            """
            {"streams":[{
              "name":"Torrentio 4k",
              "title":"Big Buck Bunny (2008) 2160p",
              "infoHash":"f181e166e440b355ce73cc8b988f47ad7e8ea6ab",
              "fileIdx":3,
              "behaviorHints":{
                "filename":"Big Buck Bunny 2160p.mkv",
                "videoSize":7618000000
              }
            }]}
            """.trimIndent(),
        )
        val stream = ScraperRepository.parseAddonStreams("Torrentio", root).single()
        assertEquals(3, stream.fileIdx)
        assertEquals("Big Buck Bunny 2160p.mkv", stream.filename)
        assertEquals(7_618_000_000L, stream.sizeBytes)
        assertEquals("f181e166e440b355ce73cc8b988f47ad7e8ea6ab", stream.infoHash)
    }

    @Test
    fun addonMagnetUrlKeepsItsHash() {
        val root = JSONObject(
            """
            {"streams":[{"title":"Release","url":"magnet:?xt=urn:btih:ABCDEFGHIJKLMNOPQRSTUVWXYZ234567&dn=Release"}]}
            """.trimIndent(),
        )
        val stream = ScraperRepository.parseAddonStreams("Addon", root).single()
        assertEquals("abcdefghijklmnopqrstuvwxyz234567", stream.infoHash)
    }

    @Test
    fun addonTorrentFileUrlBecomesAMagnet() {
        val root = JSONObject(
            """
            {"streams":[{"title":"Release",
              "url":"https://addon.example/download/1.torrent",
              "infoHash":"0123456789abcdef0123456789abcdef01234567"}]}
            """.trimIndent(),
        )
        val stream = ScraperRepository.parseAddonStreams("Addon", root).single()
        assertEquals("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567", stream.url.substringBefore("&dn="))
        assertEquals(false, stream.isDebrid)
    }

    @Test
    fun torznabJsonUsesTheInfoHashAttributeNotGuid() {
        val root = JSONObject(
            """
            {"channel":{"items":[{
              "title":"Show S01E02 1080p",
              "guid":"https://indexer.example/details/123",
              "link":"https://indexer.example/download/123.torrent",
              "size":"123456",
              "attr":[
                {"@attributes":{"name":"infohash","value":"0123456789abcdef0123456789abcdef01234567"}},
                {"@attributes":{"name":"seeders","value":"42"}}
              ]
            }]}}
            """.trimIndent(),
        )
        val stream = ScraperRepository.parseTorznabJson(root).single()
        assertEquals("0123456789abcdef0123456789abcdef01234567", stream.infoHash)
        assertEquals(123_456L, stream.sizeBytes)
        assertEquals("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567", stream.url.substringBefore("&dn="))
    }

    @Test
    fun torznabXmlReadsTheHashAttribute() {
        val xml = """
            <rss><channel><item>
              <title>Show S01E02 1080p</title>
              <link>https://indexer.example/download/123.torrent</link>
              <torznab:attr name="infohash" value="0123456789abcdef0123456789abcdef01234567"/>
            </item></channel></rss>
        """.trimIndent()
        val stream = ScraperRepository.parseTorznabXml(xml).single()
        assertEquals("0123456789abcdef0123456789abcdef01234567", stream.infoHash)
    }

    @Test
    fun rssMagnetKeepsTheHash() {
        val xml = """
            <rss><channel><item>
              <title>Some.Release.1080p</title>
              <link>magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&amp;dn=Some.Release</link>
            </item></channel></rss>
        """.trimIndent()
        val stream = ScraperRepository.parseRss("Nyaa", xml).single()
        assertEquals("0123456789abcdef0123456789abcdef01234567", stream.infoHash)
    }

    @Test
    fun prowlarrSkipsUsenetAndKeepsTorrentHashes() {
        val arr = JSONArray(
            """
            [
              {"title":"Usenet release","protocol":"usenet","infoHash":null},
              {"title":"Torrent release","protocol":"torrent",
               "indexer":"MyIndexer",
               "infoHash":"0123456789ABCDEF0123456789ABCDEF01234567",
               "size":900000}
            ]
            """.trimIndent(),
        )
        val stream = ScraperRepository.parseProwlarr(arr).single()
        assertEquals("Torrent release", stream.title)
        assertEquals("MyIndexer", stream.addon)
        assertEquals("0123456789abcdef0123456789abcdef01234567", stream.infoHash)
    }

    @Test
    fun realDebridSelectedIntegerMapsLinksByPosition() {
        val info = JSONObject(
            """
            {"files":[
              {"id":"1","path":"/Show/ep1.mkv","selected":1},
              {"id":"2","path":"/Show/ep1.en.srt","selected":1},
              {"id":"3","path":"/Show/ep2.mkv","selected":1}
            ],"links":["https://rd/1","https://rd/2","https://rd/3"]}
            """.trimIndent(),
        )
        assertEquals("https://rd/3", DebridRepository.linkFor(info, "3"))
    }

    @Test
    fun nonMagnetTextHasNoHash() {
        assertNull(ScraperRepository.magnetHash("https://example.test/stream/1"))
    }

    @Test
    fun prowlarrImdbQueryUsesTheIdOperator() {
        val query = URLDecoder.decode(ScraperRepository.prowlarrQuery("tt1375666", "movie"), "UTF-8")
        assertEquals("query={ImdbId:tt1375666}&type=movie&limit=50", query)
    }

    @Test
    fun prowlarrEpisodeQueryNamesSeasonAndEpisode() {
        val query = URLDecoder.decode(ScraperRepository.prowlarrQuery("tt0944947", "series", 2, 5), "UTF-8")
        assertEquals("query={ImdbId:tt0944947} {Season:2} {Episode:5}&type=tvsearch&limit=50", query)
    }

    @Test
    fun prowlarrTitleQueryStaysABasicSearch() {
        val query = URLDecoder.decode(ScraperRepository.prowlarrQuery("Big Buck Bunny", "movie"), "UTF-8")
        assertEquals("query=Big Buck Bunny&type=search&limit=50", query)
    }

    @Test
    fun templateWithOnlyAnIdIsKept() {
        assertEquals(
            "https://host.example/stream/movie/{id}.json",
            FreeSources.fromManifestUrl("https://host.example/stream/movie/{id}.json"),
        )
    }

    @Test
    fun manifestUrlBecomesAStreamTemplate() {
        assertEquals(
            "https://host.example/config/stream/{type}/{id}.json",
            FreeSources.fromManifestUrl("https://host.example/config/manifest.json"),
        )
        assertNull(FreeSources.fromManifestUrl("https://host.example/not-a-manifest"))
    }

    @Test
    fun savedAddOnsRunWithTheFreeOnesAndAreNotDoubled() {
        val prefs = Prefs(scraperUrls = "https://torrentio.strem.fun/rd=FAKECONFIG/manifest.json")
        val templates = FreeSources.templates(prefs)
        assertEquals(
            "https://torrentio.strem.fun/rd=FAKECONFIG/stream/{type}/{id}.json",
            templates.first().template,
        )
        // The free Torrentio is skipped, because that host is already configured.
        assertEquals(
            1,
            templates.count { FreeSources.host(it.template) == "torrentio.strem.fun" },
        )
        assertTrue(templates.any { it.id == "comet" })
        assertTrue(templates.any { it.id == "mediafusion" })
    }

    @Test
    fun emptySettingKeepsTheFreeAddOns() {
        assertEquals(FreeSources.addons, FreeSources.templates(Prefs()))
    }
}
