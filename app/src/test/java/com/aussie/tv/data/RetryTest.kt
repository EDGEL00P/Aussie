package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class RetryTest {

    @Test
    fun transientStatusesAreRetried() {
        listOf(408, 425, 429, 500, 502, 503, 504).forEach {
            assertTrue("$it", Retry.retryable(HttpStatusException(it, "")))
        }
    }

    @Test
    fun clientErrorsAreNot() {
        listOf(400, 401, 403, 404, 420, 426, 451).forEach {
            assertFalse("$it", Retry.retryable(HttpStatusException(it, "")))
        }
    }

    @Test
    fun networkFailuresSplitByKind() {
        assertFalse("a timeout already spent its wait", Retry.retryable(SocketTimeoutException("timeout")))
        assertTrue(Retry.retryable(IOException("unexpected end of stream")))
        assertFalse("bad host repeats", Retry.retryable(UnknownHostException("no.such")))
        assertFalse("TLS repeats", Retry.retryable(SSLHandshakeException("cert")))
        assertFalse("a cancelled call stays cancelled", Retry.retryable(IOException("Canceled")))
    }

    @Test
    fun delaysGrowAndStopAtTheLastAttempt() {
        val error = HttpStatusException(503, "")
        assertEquals(600L, Retry.delayFor(error, 1))
        assertEquals(1_200L, Retry.delayFor(error, 2))
        assertNull(Retry.delayFor(error, 3))
        assertNull("no retries when only one attempt is allowed", Retry.delayFor(error, 1, maxAttempts = 1))
    }

    @Test
    fun retryAfterIsHonouredUpToTheCap() {
        assertEquals(2_000L, Retry.delayFor(HttpStatusException(429, "", 2_000L), 1))
        assertNull("a long Retry-After is reported, not slept on", Retry.delayFor(HttpStatusException(429, "", 60_000L), 1))
    }

    @Test
    fun retryAfterHeaderParsing() {
        assertEquals(3_000L, Retry.retryAfterMs("3"))
        assertEquals(0L, Retry.retryAfterMs(" 0 "))
        assertNull(Retry.retryAfterMs("Wed, 21 Oct 2026 07:28:00 GMT"))
        assertNull(Retry.retryAfterMs(null))
        assertNull(Retry.retryAfterMs("-5"))
    }

    @Test
    fun statusExceptionKeepsTheMessageCallersMatchOn() {
        val error = HttpStatusException(401, "invalid_token")
        assertEquals("HTTP 401 invalid_token", error.message)
        assertTrue(error is IOException)
    }
}
