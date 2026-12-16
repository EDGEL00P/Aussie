package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** The stored source key must never carry the panel credentials its URL was built from (decisions.md). */
class EpgSourceKeyTest {
    private val credentialed = "http://panel.example/xmltv.php?username=alice&password=hunter2"

    @Test
    fun keyHidesCredentialsAndPath() {
        val key = EpgDatabase.sourceKey(credentialed)
        assertFalse(key.contains("alice"))
        assertFalse(key.contains("hunter2"))
        assertFalse(key.contains("xmltv.php"))
    }

    @Test
    fun keyIsDeterministic() {
        assertEquals(EpgDatabase.sourceKey(credentialed), EpgDatabase.sourceKey(credentialed))
    }

    @Test
    fun distinctUrlsGetDistinctKeys() {
        assertNotEquals(
            EpgDatabase.sourceKey("http://panel.example/xmltv.php?username=a&password=p"),
            EpgDatabase.sourceKey("http://panel.example/xmltv.php?username=b&password=p"),
        )
    }
}
