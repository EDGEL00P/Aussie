package com.aussie.tv.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException

/** Trakt access tokens last 24 h; a 401 must refresh, not sign the viewer out. */
class TraktSessionTest {

    private val signedIn = Prefs(traktClientId = "cid", traktAccessToken = "old", traktRefreshToken = "r1")
    private val saved = ArrayList<TraktTokens>()
    private var cleared = 0

    @Before
    fun setUp() {
        TraktSession.reset()
        TraktSession.install(save = { saved += it }, clear = { cleared++ })
    }

    @After
    fun tearDown() = TraktSession.reset()

    /** Answers 401 for any token but [valid]. */
    private fun api(valid: String): suspend (Prefs) -> String = { p ->
        if (p.traktAccessToken != valid) throw HttpStatusException(401, "invalid_token")
        "ok:${p.traktAccessToken}"
    }

    @Test
    fun expiredTokenIsRefreshedSavedAndRetried() = runBlocking {
        val result = TraktSession.call(signedIn, refresher = { TraktTokens("new", "r2") }, block = api("new"))
        assertEquals("ok:new", result)
        assertEquals(listOf(TraktTokens("new", "r2")), saved)
        assertEquals(0, cleared)
    }

    @Test
    fun concurrent401sShareOneRefresh() = runBlocking {
        var refreshes = 0
        val refresher: suspend (Prefs) -> TraktTokens? = {
            refreshes++
            delay(20)
            TraktTokens("new", "r2")
        }
        val results = (1..3).map { async { TraktSession.call(signedIn, refresher, api("new")) } }.awaitAll()
        assertEquals(listOf("ok:new", "ok:new", "ok:new"), results)
        assertEquals("refresh tokens are single-use", 1, refreshes)
    }

    @Test
    fun stalePrefsAreUpgradedToTheRefreshedToken() = runBlocking {
        TraktSession.call(signedIn, refresher = { TraktTokens("new", "r2") }, block = api("new"))
        var refreshes = 0
        val result = TraktSession.call(signedIn, refresher = { refreshes++; null }, block = api("new"))
        assertEquals("ok:new", result)
        assertEquals(0, refreshes)
    }

    @Test
    fun aNewPairingIsNotOverwrittenByAnOldRefresh() {
        runBlocking { TraktSession.call(signedIn, refresher = { TraktTokens("new", "r2") }, block = api("new")) }
        val repaired = signedIn.copy(traktAccessToken = "paired-again", traktRefreshToken = "r9")
        assertEquals("paired-again", TraktSession.upgrade(repaired).traktAccessToken)
    }

    @Test
    fun rejectedRefreshClearsTheSignIn() = runBlocking {
        try {
            TraktSession.call(signedIn, refresher = { null }, block = api("never"))
            fail("expected TraktExpiredException")
        } catch (expected: TraktExpiredException) {
            assertEquals(1, cleared)
        }
    }

    @Test
    fun offlineRefreshKeepsTheTokens() = runBlocking {
        try {
            TraktSession.call(signedIn, refresher = { throw IOException("offline") }, block = api("never"))
            fail("expected IOException")
        } catch (expected: IOException) {
            assertTrue(expected !is TraktExpiredException)
            assertEquals("a network blip must not sign the viewer out", 0, cleared)
        }
    }

    @Test
    fun otherErrorsPassThroughWithoutRefreshing() = runBlocking {
        var refreshes = 0
        try {
            TraktSession.call(signedIn, refresher = { refreshes++; null }) { throw HttpStatusException(420, "limit") }
            fail("expected 420")
        } catch (expected: HttpStatusException) {
            assertEquals(420, expected.code)
            assertEquals(0, refreshes)
        }
    }
}
