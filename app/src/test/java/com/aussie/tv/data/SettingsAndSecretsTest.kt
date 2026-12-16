package com.aussie.tv.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SettingsAndSecretsTest {

    @Test
    fun backupExportStripsAllKeysCredentialUrlsAndCoordinates() {
        val prefs = Prefs(
            tmdbKey = "FAKE_TMDB_KEY",
            tmdbToken = "FAKE_TMDB_V4",
            rdKey = "FAKE_RD_KEY",
            tbKey = "FAKE_TB_KEY",
            pmKey = "FAKE_PM_KEY",
            traktClientId = "FAKE_TRAKT_CID",
            traktClientSecret = "FAKE_TRAKT_SEC",
            traktAccessToken = "FAKE_TRAKT_TOK",
            traktRefreshToken = "FAKE_TRAKT_REF",
            simklClientId = "FAKE_SIMKL_CID",
            simklAccessToken = "FAKE_SIMKL_TOK",
            simklRefreshToken = "FAKE_SIMKL_REF",
            m3uUrl = "http://provider.invalid/get.php?username=u&password=p",
            epgUrls = "https://epg.invalid/guide.xml?token=secret",
            xtreamHost = "http://panel.invalid:8080",
            xtreamUser = "FAKE_XT_USER",
            xtreamPass = "FAKE_XT_PASS",
            stalkerUrl = "http://portal.invalid/c/",
            stalkerMac = "00:1A:79:11:22:33",
            scraperUrls = "https://addon.invalid/rd=FAKE_EMBEDDED_KEY/manifest.json",
            prowlarrUrl = "http://192.168.1.50:9696",
            prowlarrKey = "FAKE_PROWLARR_KEY",
            llmUrl = "https://llm.invalid/v1",
            llmKey = "FAKE_LLM_KEY",
            updateUrl = "https://updates.invalid/update.json",
            tubePoTokenUrl = "http://192.168.1.50:4416",
            screensaverVideoUrl = "https://cdn.invalid/loop.mp4",
            latitude = -27.4698,
            longitude = 153.0251,
            autoLatitude = -27.4700,
            autoLongitude = 153.0250,
            seekStepSec = 15,
            subtitlesByDefault = true,
            matchFrameRate = false,
        )

        val json = ConfigImport.toJson(prefs, includeSecrets = false)
        val obj = JSONObject(json)

        for (key in ConfigImport.SECRET_KEYS) {
            assertFalse("Backup export must strip secret key '$key'", obj.has(key))
        }
        for (secretValue in listOf(
            "FAKE_TMDB_KEY", "FAKE_RD_KEY", "FAKE_XT_USER", "FAKE_XT_PASS",
            "00:1A:79:11:22:33", "FAKE_EMBEDDED_KEY", "provider.invalid",
            "epg.invalid", "panel.invalid", "portal.invalid", "updates.invalid",
            "192.168.1.50", "FAKE_TRAKT_CID", "FAKE_SIMKL_CID",
        )) {
            assertFalse("Backup export leaked '$secretValue'", secretValue in json)
        }

        // Non-secret user preferences remain intact.
        assertEquals(15, obj.getInt("seekStepSec"))
        assertTrue(obj.getBoolean("subtitlesByDefault"))
        assertFalse(obj.getBoolean("matchFrameRate"))
    }

    @Test
    fun extractSettingsObjectRejectsEmptyJsonAndUnwrapsBackupEnvelope() {
        for (bad in listOf("{}", """{"unrelated": 123}""")) {
            try {
                ConfigImport.extractSettingsObject(bad)
                fail("Expected rejection for $bad")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }

        val wrapped = """
            {
              "format": "aussie-backup",
              "version": 1,
              "settings": {
                "glassStyle": "ocean",
                "seekStepSec": 12,
                "collections": false
              }
            }
        """.trimIndent()
        val parsed = ConfigImport.extractSettingsObject(wrapped)
        val merged = ConfigImport.applyJson(parsed, Prefs())
        // A legacy backup's theme key is ignored; the palette no longer moves.
        assertEquals(12, merged.seekStepSec)
        assertFalse(merged.collectionsEnabled)
    }

    @Test
    fun prefBoundsMatchAcrossSanitizedAndConfigImport() {
        val raw = """
            {
              "streamLimit": 99,
              "skipButtonSec": 1,
              "seekStepSec": 2,
              "autoplaySec": 99
            }
        """.trimIndent()
        val imported = ConfigImport.applyJson(ConfigImport.extractSettingsObject(raw), Prefs())
        assertEquals(PrefBounds.STREAM_LIMIT.last, imported.streamLimit)
        assertEquals(PrefBounds.SKIP_SEC.first, imported.skipButtonSec)
        assertEquals(PrefBounds.SEEK_SEC.first, imported.seekStepSec)
        assertEquals(PrefBounds.AUTOPLAY_SEC.last, imported.autoplayCountdownSec)

        // Boundary round-trip preserves valid values verbatim.
        val valid = Prefs(
            streamLimit = PrefBounds.STREAM_LIMIT.last,
            skipButtonSec = PrefBounds.SKIP_SEC.first,
            seekStepSec = PrefBounds.SEEK_SEC.first,
            autoplayCountdownSec = PrefBounds.AUTOPLAY_SEC.last,
        )
        val roundTripped = ConfigImport.applyJson(
            ConfigImport.extractSettingsObject(ConfigImport.toJson(valid, includeSecrets = false)),
            Prefs(),
        )
        assertEquals(valid.streamLimit, roundTripped.streamLimit)
        assertEquals(valid.skipButtonSec, roundTripped.skipButtonSec)
        assertEquals(valid.seekStepSec, roundTripped.seekStepSec)
        assertEquals(valid.autoplayCountdownSec, roundTripped.autoplayCountdownSec)
    }

    @Test
    fun epgOverridesSanitizeEmbeddedTabsAndNewlines() {
        val formatted = SettingsStore.formatEpgOverrides(
            mapOf("ch\t1\n" to "epg\tA\r\n", "ch2" to "epgB"),
        )
        val parsed = SettingsStore.parseEpgOverrides(formatted)
        assertEquals(mapOf("ch 1" to "epg A", "ch2" to "epgB"), parsed)
    }

    @Test
    fun crashNoteRedactsBearerTokensAndCompoundSecretsWithoutManglingSafeWords() {
        val raw = """
            Header Authorization: Bearer sk-live-secret-99
            x-api-key: FAKE_API_KEY_1
            access_token=FAKE_ACCESS_2 client_secret=FAKE_CLIENT_3
            {"access_token":"J_ACCESS","refresh_token":"J_REFRESH","rd":"J_RD","bypass":"ok"}
            bypass=true
            gkey=AIzaSyD-1234567890abcdefghijklmnopqrstuv
            tmdb hex 0123456789abcdef0123456789abcdef
            mac 00:1A:79:AA:BB:CC
        """.trimIndent()

        val clean = CrashNote.redact(raw)
        for (secret in listOf(
            "sk-live-secret-99", "FAKE_API_KEY_1", "FAKE_ACCESS_2", "FAKE_CLIENT_3",
            "J_ACCESS", "J_REFRESH", "J_RD",
            "AIzaSyD-1234567890abcdefghijklmnopqrstuv",
            "0123456789abcdef0123456789abcdef",
            "00:1A:79:AA:BB:CC",
        )) {
            assertFalse("CrashNote leaked '$secret' in: $clean", secret in clean)
        }
        assertTrue("Non-secret key 'bypass=true' should remain intact", "bypass=true" in clean)
    }

    @Test
    fun crashNoteFormatKeepsOuterExceptionAndRedactsCause() {
        val cause = IllegalStateException("Authorization: Bearer super-secret-xyz")
        val outer = RuntimeException("Sync failed at https://panel.invalid/secret", cause)
        val formatted = CrashNote.format(outer)
        assertTrue("Outer exception type should be preserved", "RuntimeException" in formatted)
        assertTrue("Cause exception type should be preserved", "IllegalStateException" in formatted)
        assertFalse("super-secret-xyz" in formatted)
        assertFalse("panel.invalid" in formatted)
    }

    @Test
    fun torBoxParsePollResponseHandlesSuccessPendingRateLimitAndTerminalErrors() {
        assertEquals(
            "tb-token-123",
            TorBoxAuth.parsePollResponse("""{"success":true,"data":{"access_token":"tb-token-123"}}"""),
        )
        assertNull(TorBoxAuth.parsePollResponse("""{"success":false,"detail":"device_code_not_used"}"""))

        try {
            TorBoxAuth.parsePollResponse("""{"success":false,"detail":"slow_down"}""")
            fail("Expected HttpStatusException(429) on slow_down")
        } catch (e: HttpStatusException) {
            assertEquals(429, e.code)
        }

        try {
            TorBoxAuth.parsePollResponse("""{"success":false,"detail":"expired"}""")
            fail("Expected HttpStatusException on expired envelope")
        } catch (e: HttpStatusException) {
            assertTrue("expired" in e.detail)
        }
    }
}
