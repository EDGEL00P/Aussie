package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** Xtream titles arrive as plain text or as Base64; plain words must survive. */
class EpgDecodeTest {

    @Test
    fun plainTitlesStayPlain() {
        assertEquals("Kids", EpgRepository.decode("Kids"))
        assertEquals("Film", EpgRepository.decode("Film"))
        assertEquals("News", EpgRepository.decode("News"))
        assertEquals("Football", EpgRepository.decode("Football"))
        assertEquals("Entertainment", EpgRepository.decode("Entertainment"))
        assertEquals("The Matrix", EpgRepository.decode("The Matrix"))
        assertEquals("Saturday Kitchen", EpgRepository.decode("Saturday Kitchen"))
        assertEquals("Star", EpgRepository.decode("Star"))
        assertEquals("The Bill", EpgRepository.decode("The Bill"))
    }

    @Test
    fun base64TitlesDecode() {
        val raw = java.util.Base64.getEncoder().encodeToString("Saturday Kitchen".toByteArray())
        assertEquals("Saturday Kitchen", EpgRepository.decode(raw))
        // Padded 4-char tokens are unambiguous and decode.
        assertEquals("5", EpgRepository.decode("NQ=="))
        assertEquals("E!", EpgRepository.decode("RSE="))
        // Punctuation and symbols survive the title filter.
        assertEquals("M*A*S*H", EpgRepository.decode("TSpBKlMqSA=="))
        // Bare 4-char alnum tokens decode unless the token is itself a plain word
        // (the PLAIN_4CH guard keeps "Kids"/"Star" out of the junk-decode path).
        assertEquals("BBC", EpgRepository.decode("QkJD"))
        assertEquals("CNN", EpgRepository.decode("Q05O"))
        assertEquals("Kids", EpgRepository.decode("Kids"))
        assertEquals("Star", EpgRepository.decode("Star"))
    }

    @Test
    fun realTitlesWithNonAsciiStillShowRawWhenUnguessable() {
        // A non-ASCII title's Base64 is rejected by the content guess (false negative by design);
        // the raw token is readable neither way, but junk is never invented for plain words.
        val raw = java.util.Base64.getEncoder().encodeToString("Bluey – Sleepytime".toByteArray())
        assertEquals(raw, EpgRepository.decode(raw))
    }

    @Test
    fun blankStaysBlank() {
        assertEquals("", EpgRepository.decode(""))
        assertEquals("", EpgRepository.decode("   "))
    }
}
