package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimklTest {

    @Test fun deviceCodePrefersTheCompleteUrl() {
        val code = Simkl.parseDeviceCode(
            """{"device_code":"dc","user_code":"BDWP-HQPK","verification_uri":"https://simkl.com/pin",
               "verification_uri_complete":"https://simkl.com/pin?user_code=BDWP-HQPK","expires_in":900,"interval":5}""",
        )
        assertEquals("dc", code.deviceCode)
        assertEquals("BDWP-HQPK", code.userCode)
        assertEquals("https://simkl.com/pin?user_code=BDWP-HQPK", code.verificationUrl)
        assertEquals(900, code.expiresIn)
        assertEquals(5, code.interval)
    }

    @Test fun deviceCodeFallsBackToThePlainUrl() {
        val code = Simkl.parseDeviceCode("""{"device_code":"dc","user_code":"AB12-CD34","interval":0}""")
        assertEquals("https://simkl.com/pin", code.verificationUrl)
        assertEquals(900, code.expiresIn)
        assertEquals(1, code.interval)
    }

    @Test fun tokensKeepTheOldRefreshWhenNoneIsReturned() {
        val tokens = Simkl.parseTokens("""{"access_token":"new"}""", previousRefresh = "old")!!
        assertEquals("new", tokens.access)
        assertEquals("old", tokens.refresh)
        assertNull(Simkl.parseTokens("""{"error":"authorization_pending"}""", ""))
    }

    @Test fun movieScrobbleCarriesIdsAndRoundedProgress() {
        val id = TraktScrobbler.Identity("movie", "tt1375666", 27205, null, null, null)
        val body = Simkl.scrobbleBody(id, 12.3456f)
        val ids = body.getJSONObject("movie").getJSONObject("ids")
        assertEquals("tt1375666", ids.getString("imdb"))
        assertEquals(27205, ids.getInt("tmdb"))
        assertFalse(ids.has("trakt"))
        assertEquals(12.35, body.getDouble("progress"), 0.0001)
        assertFalse(body.has("episode"))
    }

    @Test fun episodeScrobbleUsesShowAndEpisode() {
        val id = TraktScrobbler.Identity("show", "tt4574334", null, null, 1, 3)
        val body = Simkl.scrobbleBody(id, 150f)
        assertTrue(body.has("show"))
        assertEquals(1, body.getJSONObject("episode").getInt("season"))
        assertEquals(3, body.getJSONObject("episode").getInt("number"))
        assertEquals(100.0, body.getDouble("progress"), 0.0)
    }

    @Test fun settingsShowNameAndPaidPlan() {
        val pro = AccountCheck.parseSimklSettings("""{"user":{"name":"jane_doe"},"account":{"id":1,"type":"pro"}}""")
        assertEquals(Health.State.Ok, pro.state)
        assertEquals("jane_doe · Pro", pro.summary)
        val free = AccountCheck.parseSimklSettings("""{"user":{"name":"jane_doe"},"account":{"type":"free"}}""")
        assertEquals("jane_doe", free.summary)
        assertEquals(Health.State.Bad, AccountCheck.parseSimklSettings("""{"error":"x"}""").state)
    }
}
