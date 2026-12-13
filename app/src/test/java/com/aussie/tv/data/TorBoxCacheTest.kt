package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parsing of TorBox checkcached answers, in both documented shapes. */
class TorBoxCacheTest {

    private val hash = "08ada5a7a6183aae1e09d831df6748d566095a10"

    @Test
    fun listFormReportsCachedHashes() {
        val body = """{"success":true,"data":[{"hash":"${hash.uppercase()}","name":"x.mkv"}]}"""
        assertEquals(setOf(hash), DebridRepository.parseCached(body))
    }

    @Test
    fun objectFormIsKeyedByHash() {
        val body = """{"success":true,"data":{"$hash":{"name":"x.mkv"}}}"""
        assertEquals(setOf(hash), DebridRepository.parseCached(body))
    }

    @Test
    fun emptyAnswerMeansNothingIsCached() {
        assertEquals(emptySet<String>(), DebridRepository.parseCached("""{"success":true,"data":null}"""))
        assertEquals(emptySet<String>(), DebridRepository.parseCached("""{"success":true,"data":[]}"""))
    }

    @Test
    fun failureIsUnknownNotUncached() {
        assertNull(DebridRepository.parseCached("""{"success":false,"error":"RATE_LIMIT_EXCEEDED"}"""))
        assertNull(DebridRepository.parseCached("<html>"))
    }

    @Test
    fun hashesNormalizeFromHexAndBase32() {
        assertEquals(hash, normalizeHash(hash.uppercase()))
        val base32 = normalizeHash("a".repeat(32))
        assertTrue(base32 != null && base32.length == 40)
    }
}
