package com.aussie.tv.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers core player, on-demand, search, YouTube, tracker and platform fixes. */
class CoreBuildFixesTest {

    @Test
    fun displayModePickerSnapsAndMapsBroadcastRates() {
        assertEquals(50.0, DisplayModePicker.snap(49.87) ?: 0.0, 0.01)
        assertEquals(23.976, DisplayModePicker.snap(23.98) ?: 0.0, 0.01)
        assertNull(DisplayModePicker.snap(0.0))

        val modes = listOf(
            DisplayModePicker.Mode(1, 3840, 2160, 60.0),
            DisplayModePicker.Mode(2, 3840, 2160, 50.0),
            DisplayModePicker.Mode(3, 3840, 2160, 23.976),
            DisplayModePicker.Mode(4, 3840, 2160, 25.0),
            DisplayModePicker.Mode(5, 3840, 2160, 120.0),
        )
        val cur = modes[0]
        // 25 fps broadcast maps to 50 Hz rather than flickering 25 Hz.
        assertEquals(2, DisplayModePicker.pick(modes, cur, fps = 25.0, rate = true, only5060 = false))
        // 23.976 fps film picks 23.976 Hz when only5060=false, stays on 60 Hz when only5060=true.
        assertEquals(3, DisplayModePicker.pick(modes, cur, fps = 23.976, rate = true, only5060 = false))
        assertEquals(1, DisplayModePicker.pick(modes, cur, fps = 23.976, rate = true, only5060 = true))
        // 120 Hz panel without 24 Hz still matches 24p via 5x multiple.
        val modes120Only = listOf(
            DisplayModePicker.Mode(10, 3840, 2160, 60.0),
            DisplayModePicker.Mode(11, 3840, 2160, 120.0),
        )
        assertEquals(11, DisplayModePicker.pick(modes120Only, modes120Only[0], fps = 24.0, rate = true, only5060 = false))
    }

    @Test
    fun frameRateProbeRejectsDroppedFramesAndUnevenAlternation() {
        // Alternating 17 ms / 23 ms gaps = 20 ms average = 50 fps (median would wrongly be 17 ms = 58.8 fps).
        val times = LongArray(16)
        var t = 0L
        for (i in 1 until times.size) {
            t += if (i % 2 == 1) 17_000L else 23_000L
            times[i] = t
        }
        val fps = FrameRateProbe.fromTimes(times)
        assertTrue("Expected ~50 fps, got $fps", fps in 49.0..51.5)
    }

    @Test
    fun scrubStepsAccelerateOnHoldAndRateLimit() {
        var now = 1_000L
        val scrub = ScrubSteps(clockMs = { now })
        // Tap = configured tap step.
        assertEquals(10_000L, scrub.nextMs(10, repeat = false))
        // Repeat within 200 ms is throttled.
        now += 50L
        assertNull(scrub.nextMs(10, repeat = true))
        // After 200 ms -> 10s; after 2s hold -> 30s; after 5s hold -> 120s; after 7s hold -> 300s.
        now += 200L
        assertEquals(10_000L, scrub.nextMs(10, repeat = true))
        now = 3_000L
        assertEquals(30_000L, scrub.nextMs(10, repeat = true))
        now = 6_000L
        assertEquals(120_000L, scrub.nextMs(10, repeat = true))
        now = 8_000L
        assertEquals(300_000L, scrub.nextMs(10, repeat = true))
        scrub.reset()
        assertEquals(15_000L, scrub.nextMs(15, repeat = false))
    }

    @Test
    fun introDbParsesAndDropsOutOfBoundsSegments() {
        val json = JSONObject(
            """
            {
              "intro": {"start_sec": 30.0, "end_sec": 115.5},
              "recap": {"start_ms": 0, "end_ms": 2000},
              "outro": {"start_sec": 2400, "end_sec": 2490}
            }
            """.trimIndent(),
        )
        val segs = IntroDb.parse(json)
        assertEquals(2, segs.size)
        assertEquals("intro", segs[0].type)
        assertEquals(30_000L, segs[0].startMs)
        assertEquals(115_500L, segs[0].endMs)
        assertEquals("outro", segs[1].type)
    }

    @Test
    fun externalPlayerExtrasRespectVlcLongAndVimuCodes() {
        val vlc = ExternalPlayerBridge.buildExtras(ExternalPlayerBridge.VLC, "Dune", null, 125_000L)
        assertEquals(125_000L, vlc["position"])
        assertNull(vlc["forcename"])

        val vimu = ExternalPlayerBridge.buildExtras("net.gtvbox.vimuhd", "Dune", mapOf("User-Agent" to "UA"), 125_000L)
        assertEquals(125_000, vimu["position"])
        assertEquals(125_000, vimu["startfrom"])
        assertEquals("Dune", vimu["forcename"])

        val completed = ExternalPlayerBridge.parseResult(1, null, mapOf("position" to 7200000), "net.gtvbox.vimuhd")
        assertTrue(completed.completed)
        val err = ExternalPlayerBridge.parseResult(4, null, emptyMap(), "net.gtvbox.vimuhd")
        assertTrue(err.failed)
    }

    @Test
    fun streamQualityAndAppleTrailersWork() {
        assertTrue(StreamQualityUtils.parseSizeBytes("14,8 GiB") > 15_000_000_000L)
        assertTrue(StreamQualityUtils.parseSizeBytes("1.2 TB") > 1_100_000_000_000L)
        assertTrue(StreamQualityUtils.isProviderErrorClip(2_000_000_000L, 420_000L))
        assertFalse(StreamQualityUtils.isProviderErrorClip(2_000_000_000L, 1_900_000_000L))

        val badges = StreamQualityUtils.formatBadges("Dune.2021.2160p.UHD.BluRay.REMUX.DV.Atmos.mkv")
        assertTrue("4K" in badges && "DV" in badges && "REMUX" in badges && "ATMOS" in badges)

        val itunes = listOf(
            JSONObject("""{"kind":"song","trackName":"Dune","previewUrl":"https://audio.example/a.m4a"}"""),
            JSONObject("""{"kind":"feature-movie","trackName":"Dune (2021)","releaseDate":"2021-10-22T07:00:00Z","previewUrl":"https://video.example/dune.m4v"}"""),
        )
        assertEquals("https://video.example/dune.m4v", AppleTrailers.pick(itunes, "Dune", 2021))
        assertNull(AppleTrailers.pick(itunes, "Dune", 1984))
    }

    @Test
    fun playbackMetaRejectsRatiosAndExtractsYear() {
        assertNull(PlaybackMeta.episodeOf("Top.Gear.4x4.Special.1080p"))
        assertNull(PlaybackMeta.episodeOf("Aspect.16x9.Demo.mp4"))
        assertNull(PlaybackMeta.episodeOf("Test.2x2.Clip.mkv"))
        assertEquals(1 to 2, PlaybackMeta.episodeOf("Show.Name.1x02.720p"))
        assertEquals(2021, PlaybackMeta.yearOf("Dune.2021.2160p.BluRay.mkv"))
    }

    @Test
    fun searchTextHandlesUnicodeCompoundsAndCleanTitles() {
        assertEquals("amelie", SearchText.normalize("Amélie"))
        assertEquals("東京", SearchText.normalize("東京"))
        assertEquals("species", SearchText.normalize("Species"))
        assertTrue(SearchText.match("spiderman", "Spider-Man").band >= SearchText.BAND_EXACT)
        assertTrue(SearchText.match("bad breaking", "Breaking Bad").band >= SearchText.BAND_WORD_START)
        assertEquals("Dune (2021)", SearchText.cleanDisplayTitle("4KDV: Dune (2021)"))
        assertEquals("CSI: Miami", SearchText.cleanDisplayTitle("CSI: Miami"))
        // Region and language prefixes must not eat real titles that begin the same way.
        assertEquals("IT: Chapter Two", SearchText.cleanDisplayTitle("IT: Chapter Two"))
        assertEquals("US - 2019", SearchText.cleanDisplayTitle("US - 2019"))
        assertEquals("CA: Every Day", SearchText.cleanDisplayTitle("CA: Every Day"))
        assertEquals("Chapter Two", SearchText.cleanDisplayTitle("ENG: Chapter Two"))
        assertEquals("a bare quality tag without a separator is a title, not a prefix", "4K", SearchText.cleanDisplayTitle("4K"))
        assertEquals("4K DV", SearchText.titleQuality("4KDV: Dune (2021)").second)
    }

    @Test
    fun playlistMatchKeepsEnglishNetworksAndDropsForeignTags() {
        assertTrue(PlaylistMatch.isEnglish("HBO Movies"))
        assertTrue(PlaylistMatch.isEnglish("BBC Drama"))
        assertTrue(PlaylistMatch.isEnglish("FOX Sci-Fi"))
        assertTrue(PlaylistMatch.isEnglish("A24 Collection"))
        assertTrue(PlaylistMatch.isEnglish("War Movies"))
        assertTrue(PlaylistMatch.isEnglish("VIP | 4K Movies"))
        assertFalse(PlaylistMatch.isEnglish("[FR] Films"))
        assertFalse(PlaylistMatch.isEnglish("DE | Kino"))
        assertFalse(PlaylistMatch.isEnglish("AR - Movies"))
        assertFalse(PlaylistMatch.isEnglish("Turkish Series"))
    }

    @Test
    fun tubeHttpDetectsPathEncodedHlsClients() {
        assertTrue(TubeHttp.isVisionOsUrl("https://rr1.googlevideo.com/api/manifest/hls_variant/c/VISIONOS/file/index.m3u8"))
        assertTrue(TubeHttp.isWebUrl("https://rr1.googlevideo.com/api/manifest/hls_variant/c/WEB/file/index.m3u8"))
        assertFalse(TubeHttp.isWebUrl("https://rr1.googlevideo.com/api/manifest/hls_variant/c/VISIONOS/file/index.m3u8"))
    }

    @Test
    fun tubeAccountSkipsFilterChipsForContinuation() {
        val lastPageWithChips = JSONObject(
            """
            {
              "contents": {
                "chipCloudRenderer": {
                  "chips": [
                    {"chipCloudChipRenderer": {"navigationEndpoint": {"continuationCommand": {"token": "CHIP_TOKEN"}}}}
                  ]
                }
              }
            }
            """.trimIndent(),
        )
        assertNull(TubeAccount.findContinuation(lastPageWithChips))
    }

    @Test
    fun crashNoteRedactsUrlsAndSecrets() {
        val raw = "IOException at https://panel.example.com/get.php?user=a&password=secret123 token=abcdef"
        val clean = CrashNote.redact(raw)
        assertFalse("secret123" in clean)
        assertFalse("abcdef" in clean)
        assertTrue("<url>" in clean)
    }

    @Test
    fun watchNextAndFormatOutputsAreCorrect() {
        val req = PlayRequest(
            title = "Fight Club",
            subtitle = "MOVIE",
            url = "https://cdn.example/f.mkv",
            mediaType = "movie",
            tmdbId = 550,
        )
        assertEquals("tm:movie:550", WatchNextPublisher.providerKeyFor(req))
        assertTrue(WatchNextPublisher.deepLinkFor(req).contains("tm%3Amovie%3A550") || WatchNextPublisher.deepLinkFor(req).contains("tm:movie:550"))
        assertEquals("0:00", timecodeLabel(0))
        assertEquals("", durationLabel(0))
        assertEquals("24\u00B0C", tempLabel(24))
    }
}
