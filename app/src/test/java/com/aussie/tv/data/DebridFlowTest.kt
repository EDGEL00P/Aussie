package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Premiumize error envelope, Real-Debrid library paging, and the RD device-flow parses. */
class DebridFlowTest {

    // ------------------------------------------------- Premiumize envelope

    @Test
    fun pmJsonPassesSuccessAndBareItemEnvelopes() {
        val ok = DebridRepository.pmJson("""{"status":"success","content":[]}""", "the check")
        assertEquals("success", ok.str("status"))

        // /item/details answers without a status envelope on success.
        val bare = DebridRepository.pmJson("""{"id":"f1","link":"https://cdn.example/video.mkv"}""", "the file")
        assertEquals("f1", bare.str("id"))
    }

    @Test
    fun pmJsonTurnsAuthenticationFailureIntoItsOwnError() {
        try {
            DebridRepository.pmJson(
                """{"status":"error","message":"Authentication failed","code":"authentication_failed"}""",
                "the check",
            )
            throw AssertionError("Expected the rejected-key error")
        } catch (e: IllegalStateException) {
            assertTrue("Message should name the key: ${e.message}", "key" in e.message.orEmpty())
        }
    }

    @Test
    fun pmJsonCarriesServiceMessageAndCode() {
        try {
            DebridRepository.pmJson(
                """{"status":"error","message":"limit reached","code":"account_limit_reached"}""",
                "the check",
            )
            throw AssertionError("Expected the service error")
        } catch (e: IllegalStateException) {
            assertTrue("Message should carry the service text: ${e.message}", "limit reached" in e.message.orEmpty())
        }
    }

    // ------------------------------------------------- Real-Debrid paging

    @Test
    fun rdParsePageKeepsEveryTorrentWithAnId() {
        val page = """
            [
              {"id":"a1","filename":"Show S01","bytes":100,"status":"downloaded"},
              {"filename":"no id","bytes":5,"status":"downloaded"},
              {"id":"a2","filename":"","bytes":0,"status":"queued"}
            ]
        """.trimIndent()
        val items = DebridRepository.rdParsePage(page)
        assertEquals(listOf("rd:a1", "rd:a2"), items.map { it.key })
        assertEquals("Show S01", items[0].title)
        assertEquals("Torrent", items[1].title)
    }

    @Test
    fun rdHasNextPageStopsOnShortPageAndAtTheCap() {
        val full = "[" + List(DebridRepository.RD_PAGE) { """{"id":"x$it"}""" }.joinToString(",") + "]"
        assertTrue(DebridRepository.rdHasNextPage(full, DebridRepository.RD_PAGE))
        assertFalse(DebridRepository.rdHasNextPage("""[{"id":"last"}]""", DebridRepository.RD_PAGE))
        // 10 pages of 500 is the hard cap, whatever RD returns.
        assertFalse(DebridRepository.rdHasNextPage(full, DebridRepository.RD_PAGE * DebridRepository.RD_MAX_PAGES))
        assertFalse(DebridRepository.rdHasNextPage("not json", 0))
    }

    // ------------------------------------------------- Real-Debrid device flow

    @Test
    fun rdParseDeviceReadsCodeUrlAndInterval() {
        val device = RdAuth.parseDevice(
            """{"device_code":"DC1","user_code":"ABCD12","verification_url":"https://real-debrid.com/device","interval":5,"expires_in":900}""",
        )
        assertEquals("DC1", device.deviceCode)
        assertEquals("ABCD12", device.userCode)
        assertEquals("https://real-debrid.com/device", device.verificationUrl)
        assertEquals(5, device.intervalSeconds)
        assertEquals(900, device.expiresInSeconds)
    }

    @Test
    fun rdParseDeviceRejectsEmptyCode() {
        try {
            RdAuth.parseDevice("""{"device_code":"","user_code":"ABCD12"}""")
            throw AssertionError("Expected the empty-code error")
        } catch (e: java.io.IOException) {
            assertTrue(e.message.orEmpty().isNotBlank())
        }
    }

    @Test
    fun rdParseCredentialsNeedsBothHalves() {
        assertEquals("CID", RdAuth.parseCredentials("""{"client_id":"CID","client_secret":"SEC"}""").clientId)
        try {
            RdAuth.parseCredentials("""{"client_id":"CID"}""")
            throw AssertionError("Expected the missing-secret error")
        } catch (e: java.io.IOException) {
            // expected
        }
    }

    @Test
    fun rdParseTokensReadsAccessRefreshAndExpiry() {
        val tokens = RdAuth.parseTokens(
            """{"access_token":"AT","refresh_token":"RT","expires_in":3600}""",
        )
        assertEquals("AT", tokens?.access)
        assertEquals("RT", tokens?.refresh)
        assertEquals(3600L, tokens?.expiresInSeconds)
    }

    @Test
    fun rdParseTokensKeepsPreviousRefreshWhenServerOmitsIt() {
        val tokens = RdAuth.parseTokens("""{"access_token":"AT","expires_in":3600}""", previousRefresh = "OLD")
        assertEquals("OLD", tokens?.refresh)
    }

    @Test
    fun rdParseTokensAnswersNullWhilePending() {
        assertNull(RdAuth.parseTokens("""{"error":"authorization_pending"}"""))
        assertNull(RdAuth.parseTokens("no json at all"))
        assertNull(RdAuth.parseTokens("""{"expires_in":3600}"""))
    }

    @Test
    fun rdRefreshFormUsesRefreshTokenGrant() {
        val form = RdAuth.refreshForm("RT123", RdCredentials("CID", "SEC"))
        assertEquals("CID", form["client_id"])
        assertEquals("SEC", form["client_secret"])
        assertEquals("RT123", form["refresh_token"])
        assertEquals("refresh_token", form["grant_type"])
        assertFalse(form.containsKey("code"))
    }
}
