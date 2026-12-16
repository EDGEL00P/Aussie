package com.aussie.tv.data

import com.aussie.tv.ui.lastEpisodeOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Regression guards: retry/scrobble guards, codec and label parsers, config-import
 * clamps, and the small codecs that used to swallow bad input.
 */
class RegressionGuardsTest {

    @Test
    fun retryAfterGuardsOverflowAndNegativeDelays() {
        assertNull(Retry.retryAfterMs("999999999999999999"))
        assertNull(Retry.retryAfterMs("-5"))
        assertEquals(5_000L, Retry.retryAfterMs("5"))
        val negativeRetry = HttpStatusException(429, "rate", retryAfterMs = -1_000L)
        assertNull(Retry.delayFor(negativeRetry, attempt = 1))
    }

    @Test
    fun traktScrobblerRejectsNegativeSyntheticTmdbIds() {
        val syntheticOnly = PlayRequest(
            title = "Cinemeta Title",
            subtitle = "",
            url = "https://example.invalid/v.mp4",
            mediaType = "movie",
            tmdbId = -99785,
        )
        assertNull(TraktScrobbler.identityOf(syntheticOnly))

        val withImdb = syntheticOnly.copy(imdbId = "tt1234567")
        val id = TraktScrobbler.identityOf(withImdb)
        assertNotNull(id)
        assertNull(id?.tmdbId)
        assertEquals("tt1234567", id?.imdbId)
    }

    @Test
    fun simklScrobbleBodyOmitsNonPositiveTmdbId() {
        val id = TraktScrobbler.Identity(
            mediaType = "movie",
            imdbId = "tt1234567",
            tmdbId = -500,
            traktId = null,
            season = null,
            episode = null,
        )
        val ids = Simkl.scrobbleBody(id, 42f).getJSONObject("movie").getJSONObject("ids")
        assertFalse(ids.has("tmdb"))
        assertEquals("tt1234567", ids.getString("imdb"))
    }

    @Test
    fun searchTextTitleQualityMatchesLowercaseTags() {
        assertEquals(2 to "HD", SearchText.titleQuality("Channel One 720p"))
        assertEquals(2 to "HD", SearchText.titleQuality("Channel One hd"))
        assertEquals(1 to "SD", SearchText.titleQuality("Channel One 480p"))
        assertEquals(1 to "SD", SearchText.titleQuality("Channel One sd"))
    }

    @Test
    fun remoteRemapRejectsNullJsonActionsAndProtectedKeys() {
        val raw = """
            [
              {"keyCode": 23, "scanCode": 0, "tap": "aussie:home"},
              {"keyCode": 131, "scanCode": 0, "tap": null, "double": null, "hold": null},
              {"keyCode": 132, "scanCode": 0, "tap": "aussie:search", "double": null, "hold": null}
            ]
        """.trimIndent()
        val rules = RemoteRemapCodec.fromJson(raw)
        assertEquals(1, rules.size)
        assertEquals(132, rules[0].keyCode)
        assertEquals(KeyRemapRule.ACTION_NONE, rules[0].doubleTapAction)
        assertEquals(KeyRemapRule.ACTION_NONE, rules[0].holdAction)
    }

    @Test
    fun appShelfDeduplicatesFolderIds() {
        val raw = """
            {
              "folders": [
                {"id": "dup", "name": "First", "packages": ["a.b"]},
                {"id": "dup", "name": "Second", "packages": ["c.d"]}
              ]
            }
        """.trimIndent()
        val state = AppShelfCodec.fromJson(raw)
        assertEquals(1, state.folders.size)
        assertEquals("First", state.folders[0].name)

        val s1 = AppShelfCodec.createFolder(state, "One", id = "dup")
        assertEquals(2, s1.folders.size)
        assertNotEquals(s1.folders[0].id, s1.folders[1].id)
    }

    @Test
    fun iptvExpiryAndPanelZoneHandleEdgeValues() {
        assertNull(IptvRepository.expiryLabel("0"))
        assertNull(IptvRepository.expiryLabel("999999999999999999"))
        assertNotNull(IptvRepository.expiryLabel("1798761600000")) // 13-digit ms
        assertNull(IptvRepository.panelZone("UTC+25"))
        assertNull(IptvRepository.panelZone("UTC+03:99"))
        assertNotNull(IptvRepository.panelZone("UTC+10"))
    }

    @Test
    fun xtreamZeroExpiryIsActiveNot1970Expired() {
        val json = """
            {"user_info":{"auth":1,"status":"Active","exp_date":"0","max_connections":"2","active_cons":"0"}}
        """.trimIndent()
        val health = AccountCheck.parseXtream(json, nowMs = 1_765_000_000_000L)
        assertEquals(Health.State.Ok, health.state)
    }

    @Test
    fun configImportClampsPlaybackIntsAndIgnoresInfiniteCoordinates() {
        val raw = """
            {"lat": "Infinity", "lon": "-Infinity", "seekStepSec": -10, "skipButtonSec": 0, "autoplaySec": 999}
        """.trimIndent()
        val prefs = ConfigImport.applyJson(
            ConfigImport.extractSettingsObject(raw),
            Prefs(latitude = -33.86, longitude = 151.20),
        )
        assertEquals(-33.86, prefs.latitude, 0.001)
        assertEquals(151.20, prefs.longitude, 0.001)
        // Clamps are the shared PrefBounds, asserted exactly — not a lookalike range.
        assertEquals(PrefBounds.SEEK_SEC.first, prefs.seekStepSec)
        assertEquals(PrefBounds.SKIP_SEC.first, prefs.skipButtonSec)
        assertEquals(PrefBounds.AUTOPLAY_SEC.last, prefs.autoplayCountdownSec)
    }

    @Test
    fun packPickerMatchesByPackFileIndexProperty() {
        val sparse = listOf(
            PackFile(5, DebridFile("5", "disc1.mkv", 1_000)),
            PackFile(9, DebridFile("9", "disc2.mkv", 2_000)),
        )
        assertEquals("disc1.mkv", DebridRepository.pickPackFile(sparse, null, null, fileIdx = 5, filename = null)?.file?.name)
    }

    @Test
    fun lastEpisodeOfDoesNotCrashOnIntegerOverflow() {
        assertNull(lastEpisodeOf("imdb:tt1234567:S99999999999E1"))
        assertEquals(2 to 5, lastEpisodeOf("imdb:tt1234567:S2E5"))
    }
}
