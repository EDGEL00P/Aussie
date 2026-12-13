package com.aussie.tv.data

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

/** Net against a real local HTTP server: retries, mirrors and cancellation. */
class NetTest {

    private lateinit var server: HttpServer
    private lateinit var base: String
    private val hits = HashMap<String, AtomicInteger>()

    private fun route(path: String, handler: (Int) -> Pair<Int, String>) {
        val count = AtomicInteger()
        hits[path] = count
        server.createContext(path) { exchange ->
            val (code, body) = handler(count.incrementAndGet())
            if (code == 429) exchange.responseHeaders.add("Retry-After", "0")
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) } else exchange.close()
        }
    }

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = java.util.concurrent.Executors.newCachedThreadPool()
        base = "http://127.0.0.1:${server.address.port}"
        route("/flaky") { n -> if (n < 3) 503 to "busy" else 200 to "fine" }
        route("/limited") { n -> if (n == 1) 429 to "slow down" else 200 to "after wait" }
        route("/missing") { 404 to "nope" }
        route("/post") { 503 to "busy" }
        route("/good") { 200 to "mirror two" }
        route("/hang") {
            Thread.sleep(30_000)
            200 to "late"
        }
        server.start()
    }

    @After
    fun stop() = server.stop(0)

    @Test
    fun getRetriesTransientFailures() = runBlocking {
        assertEquals("fine", Net.get("$base/flaky"))
        assertEquals(3, hits["/flaky"]!!.get())
    }

    @Test
    fun getHonoursRetryAfterOn429() = runBlocking {
        assertEquals("after wait", Net.get("$base/limited"))
        assertEquals(2, hits["/limited"]!!.get())
    }

    @Test
    fun notFoundIsNotRetriedAndKeepsItsCode() = runBlocking {
        try {
            Net.get("$base/missing")
            fail("expected 404")
        } catch (error: HttpStatusException) {
            assertEquals(404, error.code)
            assertTrue(error.message!!.startsWith("HTTP 404"))
        }
        assertEquals(1, hits["/missing"]!!.get())
    }

    @Test
    fun postIsNeverRetried() = runBlocking {
        try {
            Net.request("POST", "$base/post", body = "{}".toByteArray())
            fail("expected 503")
        } catch (error: HttpStatusException) {
            assertEquals(503, error.code)
        }
        assertEquals("a repeated POST could add a torrent twice", 1, hits["/post"]!!.get())
    }

    @Test
    fun getAnyFallsThroughToTheNextMirror() = runBlocking {
        assertEquals("mirror two", Net.getAny(listOf("$base/missing", "$base/good")))
    }

    @Test
    fun cancellingALoadAbortsTheSocket() = runBlocking {
        val started = System.currentTimeMillis()
        val job = launch { runCatching { Net.get("$base/hang", timeoutMs = 60_000) } }
        delay(300)
        withTimeout(5_000) {
            job.cancel()
            job.join()
        }
        assertTrue("cancel must not wait for the server", System.currentTimeMillis() - started < 5_000)
    }

    @Test
    fun streamedLinesStopWhenCancelled() = runBlocking {
        route("/big") { 200 to (1..200_000).joinToString("\n") { "line $it" } }
        var seen = 0
        val job = launch {
            runCatching {
                Net.lines("$base/big") { lines ->
                    lines.forEach {
                        seen++
                        if (seen == 10) Thread.sleep(200)
                    }
                }
            }
        }
        delay(100)
        job.cancel()
        job.join()
        assertTrue("parser stopped early, read $seen lines", seen < 200_000)
    }
}
