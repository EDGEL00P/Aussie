package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verifies the deterministic search primitives used by every vertical. */
class SearchTextTest {

    @Test
    fun releaseTagsAreStrippedBeforeSearch() {
        assertEquals("The Matrix 1999", SearchText.searchPhrase("The.Matrix.1999.1080p.BluRay.x264"))
        assertEquals("Breaking Bad", SearchText.searchPhrase("Breaking.Bad.S01E02.720p.HDTV"))
    }

    @Test
    fun matchBandsGoFromExactToFuzzy() {
        assertEquals(SearchText.BAND_EXACT, SearchText.match("matrix", "Matrix").band)
        assertEquals(SearchText.BAND_PREFIX, SearchText.match("mat", "Matrix").band)
        assertEquals(SearchText.BAND_WORD_START, SearchText.match("matr", "The Matrix").band)
        assertEquals(SearchText.BAND_SUBSTRING, SearchText.match("atri", "The Matrix").band)
        assertEquals(SearchText.BAND_ACRONYM, SearchText.match("tm", "The Matrix").band)
        assertTrue(SearchText.match("marix", "The Matrix").band >= SearchText.BAND_FUZZY)
    }

    @Test
    fun shortQueriesDoNotGetLooseFuzzyMatches() {
        assertEquals(SearchText.BAND_NONE, SearchText.match("ab", "zzzzz").band)
    }

    @Test
    fun localEditDistanceHandlesSubstringsAndTranspositions() {
        assertEquals(1, SearchText.localEditDistance("mike", "hi mcke!", 2))
        assertEquals(1, SearchText.localEditDistance("teh", "the", 1))
        assertEquals(0, SearchText.localEditDistance("abc", "xxabcxx", 4))
    }

    @Test
    fun rankKeepsStrongerMatchKindsFirst() {
        val ranked = SearchText.rank("matrix", listOf("The Matrix Reloaded", "Matrix", "My matrix notes")) {
            listOf(SearchText.Field(it))
        }
        assertEquals("Matrix", ranked.first().value)
        assertTrue(ranked.first().band >= SearchText.BAND_EXACT)
    }

    @Test
    fun reciprocalRankFusionPrefersAgreementAcrossSources() {
        val fused = SearchText.fuse(
            listOf(listOf("a", "b", "c"), listOf("b", "c", "a")),
            key = { it },
        )
        assertEquals("b", fused.first())
    }

    @Test
    fun intentRulesRouteKnownBuckets() {
        val youtube = SearchText.intents("youtube kotlin tutorials")
        assertTrue(SearchText.Intent.YOUTUBE in youtube)
        val id = SearchText.intents("tt1375666")
        assertTrue(SearchText.Intent.MOVIES in id)
        assertTrue(SearchText.Intent.STREAMS in id)
    }

    @Test
    fun pluralsStemToWordsThatReallyMatch() {
        // "movies" and "series" used to stem to "movi" and "serie", so nothing matched (H34).
        assertEquals("action movie", SearchText.normalize("Action Movies"))
        assertEquals("series", SearchText.normalize("Series"))
        assertEquals("story", SearchText.normalize("Stories"))
    }

    @Test
    fun dottedTitlesAreNotWebAddresses() {
        // "E.T." used to be classed as a domain, which hid every other result (H34).
        for (title in listOf("E.T.", "S.W.A.T.", "S.H.I.E.L.D.", "3.10 to Yuma")) {
            assertFalse(title, SearchText.isUrl(title))
            assertNull(title, SearchText.domain(title))
        }
        assertEquals("example.com", SearchText.domain("example.com"))
        assertEquals("youtube.com", SearchText.domain("https://www.youtube.com/watch?v=abc"))
        assertTrue(SearchText.isUrl("http://panel:8080/live/a.m3u8"))
    }

    @Test
    fun veryShortQueriesOnlyMatchWhatIsReallyThere() {
        // One wrong letter used to be "close enough" to every candidate (M17).
        assertTrue(SearchText.match("a", "Alpha").score > 0.0)
        assertEquals(0.0, SearchText.match("a", "Bcd").score, 0.0)
        assertEquals(0.0, SearchText.match("gi", "Gamma").score, 0.0)
        assertTrue(SearchText.match("gam", "Gamma").score > 0.0)
    }
}
