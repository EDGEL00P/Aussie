package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The spoiler switch must hide every score while leaving "no score yet" (null) untouched. */
class SpoilerTest {

    @Test fun maskPassesScoresThroughWhenOff() {
        assertEquals("3", Spoiler.mask("3", hide = false))
        assertEquals(null, Spoiler.mask(null, hide = false))
        assertEquals("", Spoiler.mask("", hide = false))
    }

    @Test fun maskReplacesKnownScoresWhenOn() {
        assertEquals("-", Spoiler.mask("3", hide = true))
        assertEquals("-", Spoiler.mask("12", hide = true))
        assertNull(Spoiler.mask(null, hide = true))
        assertEquals("", Spoiler.mask("", hide = true))
    }

    @Test fun spoilerFreeSurvivesConfigRoundTrip() {
        val restored = ConfigImport.applyJson(org.json.JSONObject("""{"spoilerFree":true}"""), Prefs())
        assertTrue(restored.spoilerFree)
        val plain = ConfigImport.applyJson(org.json.JSONObject("""{}"""), Prefs())
        assertFalse(plain.spoilerFree)
        val out = org.json.JSONObject(ConfigImport.toJson(restored)).optBoolean("spoilerFree", false)
        assertTrue(out)
    }
}
