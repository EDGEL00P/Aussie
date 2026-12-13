package com.aussie.tv.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Android's org.json returns the text "null" for a JSON null. It is not blank,
 * so every "is it empty" check used to pass on it (H2). These helpers never do.
 */
class JsonExtTest {

    @Test
    fun jsonNullReadsAsEmptyOrNullNeverAsTheWordNull() {
        val o = JSONObject("""{"logo":null,"name":"Seven","id":12}""")
        assertEquals("", o.str("logo"))
        assertNull(o.strOrNull("logo"))
        assertEquals("fallback", o.str("logo", "fallback"))
        assertEquals("Seven", o.str("name"))
        assertEquals("12", o.str("id"))
    }

    @Test
    fun missingKeysReadAsEmptyOrNull() {
        val o = JSONObject("""{"a":1}""")
        assertEquals("", o.str("b"))
        assertNull(o.strOrNull("b"))
        assertEquals("x", o.str("b", "x"))
    }

    @Test
    fun arraysUseTheSameRules() {
        val a = JSONArray("""[null,"Two",3]""")
        assertEquals("", a.str(0))
        assertNull(a.strOrNull(0))
        assertEquals("Two", a.str(1))
        assertEquals("3", a.str(2))
        assertEquals("", a.str(7))
    }
}
