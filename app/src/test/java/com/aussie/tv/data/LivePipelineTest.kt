package com.aussie.tv.data

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Live smoke test of every keyless pipeline, through the app's own code
 * (Net, mirrors, retries, parsers) against the real hosts.
 *
 * Off by default so offline builds stay green. Run it with:
 *
 *   .\gradlew.bat :app:testDebugUnitTest -Paussie.live=true --tests "*LivePipelineTest*"
 *
 * Keyed pipelines (Xtream, Real-Debrid, TorBox, TMDB, Trakt) need the
 * viewer's own credentials and are checked on the device instead.
 */
class LivePipelineTest {

    @Before
    fun onlyWhenAsked() {
        assumeTrue("live checks off; pass -Paussie.live=true", System.getProperty("aussie.live") == "true")
    }

    private val sydney = Prefs(placeName = "Sydney", latitude = -33.8688, longitude = 151.2093)

    @Test
    fun espnScoreboardsParse() = runBlocking {
        for (key in listOf("afl", "nrl", "epl", "nba", "nfl")) {
            val league = SportsEngine.league(key) ?: error("no league $key")
            // An off-season scoreboard is legitimately empty; it must still parse.
            val matches = SportsFeed.scores(league, force = true)
            matches.forEach { assertTrue("$key: ${it.name}", it.name.isNotBlank() && it.state in setOf("pre", "in", "post")) }
            println("ESPN $key: ${matches.size} events")
        }
    }

    @Test
    fun openMeteoForecastParses() = runBlocking {
        val forecast = WeatherRepository.forecast(sydney)
        assertTrue("7-day forecast", forecast.days.size >= 5)
        assertTrue("hourly strip", forecast.hours.isNotEmpty())
        println("Weather Sydney: ${forecast.temp}°, ${forecast.days.size} days")
    }

    @Test
    fun ipLocationAnswers() = runBlocking {
        val place = WeatherRepository.locateByIp()
        assertNotNull("at least one IP locator must answer", place)
        println("IP place: ${place!!.name}, ${place.region}")
    }

    @Test
    fun rainViewerFramesAreFreeTier() = runBlocking {
        val radar = WeatherRepository.radar()
        assertTrue("past frames", radar.frames.any { !it.nowcast })
        assertTrue(radar.frames.first().tileUrl(7, 115, 76).contains("/512/7/115/76/2/1_1.png"))
    }

    @Test
    fun ytsMirrorAnswersAndFreeCatalogFills() = runBlocking {
        val root = JSONObject(Net.getAny(FreeSources.withQuery(FreeSources.YTS_MIRRORS, "limit=2")))
        assertEquals("ok", root.optString("status"))
        val titles = FreeCatalog.trending(Prefs())
        assertTrue("free catalogue row", titles.isNotEmpty())
        println("YTS: ${titles.size} free titles, first ${titles.first().title}")
    }

    @Test
    fun eztvMirrorAnswers() = runBlocking {
        val root = JSONObject(Net.getAny(FreeSources.withQuery(FreeSources.EZTV_MIRRORS, "imdb_id=0944947&limit=3")))
        assertTrue("EZTV torrents", (root.optJSONArray("torrents")?.length() ?: 0) > 0)
        val rss = Net.get(FreeSources.rssFeeds.first { it.id == "eztv-rss" }.template)
        assertTrue("EZTV RSS", rss.contains("<item"))
    }

    @Test
    fun cinemetaCatalogAndEpisodes() = runBlocking {
        val movies = CatalogRepository.movies()
        assertTrue("Cinemeta top movies", movies.size >= 20)
        val episodes = CatalogRepository.episodes("tt0944947")
        assertTrue("Game of Thrones episodes", episodes.size > 50)
    }

    @Test
    fun sourceSearchFindsStreams() = runBlocking {
        val streams = ScraperRepository.streams(Prefs(), "tt0111161", "movie")
        assertTrue("Torrentio/YTS/etc. for a classic film", streams.isNotEmpty())
        println("Sources for tt0111161: ${streams.size}, from ${streams.map { it.addon }.distinct()}")
    }

    @Test
    fun xmltvGuideDownloadsAndDecodes() = runBlocking {
        // The XmlPull parser is an Android stub on the JVM, so this checks the
        // transport (redirect, gzip sniffing, streaming) the parser sits on.
        var programmes = 0
        var channels = 0
        Net.lines("https://i.mjh.nz/au/all/epg.xml.gz", timeoutMs = 60_000) { lines ->
            lines.forEach {
                if (it.contains("<programme")) programmes++
                if (it.contains("<channel")) channels++
            }
        }
        assertTrue("AU guide channels", channels > 10)
        assertTrue("AU guide programmes", programmes > 100)
        println("XMLTV AU: $channels channels, $programmes programmes")
    }

    @Test
    fun aniSkipAnswers() = runBlocking {
        // Jikan (MAL id lookup) sits behind Cloudflare and can time out; the
        // skip-time service itself must answer.
        // AniSkip.fetch caches in android.util.LruCache (a stub on the JVM), so
        // this hits the same endpoint through Net.
        val root = JSONObject(Net.get("https://api.aniskip.com/v2/skip-times/1/1?types=op&types=ed&episodeLength=0"))
        assertTrue(root.has("found"))
        println("AniSkip: found=${root.optBoolean("found")}")
    }

    @Test
    fun freeToAirTvLoadsWithNoAccount() = runBlocking {
        val data = FreeTv.load(Prefs(placeName = "Brisbane"))
        assertTrue("free-to-air channels", data.channels.size > 20)
        assertEquals("https://i.mjh.nz/au/Brisbane/epg.xml.gz", data.epgUrl)
        assertTrue("every channel has a guide id", data.channels.all { !it.epgId.isNullOrBlank() })
        val first = data.channels.first()
        val master = Net.get(first.url, headers = first.headers)
        assertTrue("${first.name} plays as HLS", master.contains("#EXTM3U"))
        println("Free TV Brisbane: ${data.channels.size} channels, first ${first.name}")
    }

    @Test
    fun theSportsDbFreeKey() = runBlocking {
        val text = Net.get("https://www.thesportsdb.com/api/v1/json/123/searchteams.php?t=Arsenal")
        assertTrue(JSONObject(text).optJSONArray("teams")?.length() ?: 0 > 0)
    }
}
