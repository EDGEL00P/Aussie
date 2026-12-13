package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import kotlin.concurrent.thread

/** The kept-link rules and the probe that decides whether a link still works. */
class ResolvedLinksTest {

    @Test
    fun freshForFifteenMinutes() {
        assertEquals(ResolvedLinks.LinkState.FRESH, ResolvedLinks.keptState(0L))
        assertEquals(ResolvedLinks.LinkState.FRESH, ResolvedLinks.keptState(15L * 60_000L))
        assertEquals(ResolvedLinks.LinkState.CHECK, ResolvedLinks.keptState(15L * 60_000L + 1L))
    }

    @Test
    fun droppedBeforeTorBoxLinksExpire() {
        // TorBox download links live three hours, so a kept link is never trusted that long.
        assertEquals(ResolvedLinks.LinkState.CHECK, ResolvedLinks.keptState(ResolvedLinks.MAX_AGE_MS))
        assertTrue(ResolvedLinks.MAX_AGE_MS < 3L * 3_600_000L)
        assertEquals(ResolvedLinks.LinkState.EXPIRED, ResolvedLinks.keptState(ResolvedLinks.MAX_AGE_MS + 1L))
    }

    @Test
    fun aClockThatWentBackwardsIsNotTrusted() {
        assertEquals(ResolvedLinks.LinkState.EXPIRED, ResolvedLinks.keptState(-1L))
    }

    @Test
    fun probeAcceptsPartialContent() {
        val (server, url) = respond("206 Partial Content")
        try {
            assertTrue(LinkProbe.answers(url))
        } finally {
            server.close()
        }
    }

    @Test
    fun probeRejectsForbidden() {
        val (server, url) = respond("403 Forbidden")
        try {
            assertFalse(LinkProbe.answers(url))
        } finally {
            server.close()
        }
    }

    /** A one-request HTTP server that answers with [status]. */
    private fun respond(status: String): Pair<ServerSocket, String> {
        val server = ServerSocket(0)
        val url = "http://127.0.0.1:${server.localPort}/probe"
        thread(isDaemon = true) {
            runCatching {
                server.accept().use { socket ->
                    val input = socket.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) {
                        val next = input.read()
                        if (next < 0) break
                        head.append(next.toChar())
                    }
                    val body = "x"
                    val response = "HTTP/1.1 $status\r\n" +
                        "Content-Length: ${body.length}\r\n" +
                        "Connection: close\r\n\r\n$body"
                    socket.getOutputStream().apply {
                        write(response.toByteArray())
                        flush()
                    }
                }
            }
        }
        return server to url
    }
}
