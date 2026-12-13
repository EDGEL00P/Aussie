package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * A guide writes one channel under several names. The key must agree on the
 * pairs a real guide uses: `BBC One` and `BBC1`, `TSN 1` and `TSN1`.
 */
class EpgKeyTest {

    @Test
    fun aJoinedNumberReadsAsTwoWords() {
        assertEquals("1 bbc", EpgExact.key("BBC1"))
        assertEquals("1 tsn", EpgExact.key("TSN1"))
        assertEquals("12 tsn", EpgExact.key("TSN 12"))
    }

    @Test
    fun numberWordsEqualDigits() {
        assertEquals(EpgExact.key("BBC One"), EpgExact.key("BBC1"))
        assertEquals(EpgExact.key("BBC One"), EpgExact.key("BBC 1"))
        assertEquals(EpgExact.key("Eurosport Three"), EpgExact.key("EUROSPORT 3"))
        assertEquals(EpgExact.key("TSN 1"), EpgExact.key("TSN1"))
    }

    @Test
    fun tagsQualityAndSpacingDoNotMatter() {
        assertEquals(EpgExact.key("BBC One HD"), EpgExact.key("UK: BBC1 FHD"))
        assertEquals(EpgExact.key("Sky Sports 1"), EpgExact.key("Sky-Sports-One"))
        assertEquals(EpgExact.key("BBC1"), EpgExact.key("|UK| BBC One [HD]"))
    }

    @Test
    fun differentNumbersStayApart() {
        assertNotEquals(EpgExact.key("ESPN 2"), EpgExact.key("ESPN"))
        assertNotEquals(EpgExact.key("TSN 1"), EpgExact.key("TSN 2"))
        assertNotEquals(EpgExact.key("BBC One"), EpgExact.key("BBC Two"))
    }

    @Test
    fun plusAndPlainStayApart() {
        assertNotEquals(EpgExact.key("ESPN+"), EpgExact.key("ESPN"))
    }
}
