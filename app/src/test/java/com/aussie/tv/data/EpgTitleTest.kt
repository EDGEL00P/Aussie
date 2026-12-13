package com.aussie.tv.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A guide id must never become a live channel's name. */
class EpgTitleTest {

    @Test
    fun idsLookLikeIds() {
        assertTrue(EpgRepository.looksLikeId("talk.uk"))
        assertTrue(EpgRepository.looksLikeId("TALK.UK"))
        assertTrue(EpgRepository.looksLikeId("skykids.uk"))
        assertTrue(EpgRepository.looksLikeId("espn2.us"))
        assertTrue(EpgRepository.looksLikeId("tsn1.ca"))
    }

    @Test
    fun realNamesDoNot() {
        assertFalse(EpgRepository.looksLikeId("TALK TV"))
        assertFalse(EpgRepository.looksLikeId("Sky Sports 1"))
        assertFalse(EpgRepository.looksLikeId("ITV 4 +1"))
        assertFalse(EpgRepository.looksLikeId("5 Action"))
        assertFalse(EpgRepository.looksLikeId("BBC One"))
        assertFalse(EpgRepository.looksLikeId("Talk TV."))
        assertFalse(EpgRepository.looksLikeId(""))
    }
}
