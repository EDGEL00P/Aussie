package com.aussie.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/**
 * Multi-connection native download speed test for Options > Network diagnostics.
 *
 * Every stream goes through [Net.openStream], so the test uses the one OkHttp
 * client, Secure DNS and socket cancellation that the rest of the app uses.
 * `Accept-Encoding: identity` keeps the byte count equal to what a stream
 * would move, which is the number a viewer cares about.
 */
object SpeedTest {
    private const val TEST_URL = "https://speed.cloudflare.com/__down?bytes=25000000"
    private const val DURATION_MS = 8_000L
    private const val DURATION_NS = DURATION_MS * 1_000_000L
    private const val HARD_CAP_MS = DURATION_MS + 1_500L
    private const val STREAMS = 4
    private const val SOCKET_TIMEOUT_MS = 4_000
    private const val PROGRESS_INTERVAL_NS = 200_000_000L
    private const val MAX_CONSECUTIVE_ERRORS = 4

    private val IDENTITY = mapOf("Accept-Encoding" to "identity")

    data class Result(val mbps: Double, val megabytes: Double)

    /** No stream moved a byte in the test window: the network is down or the host is blocked. */
    class NoData : IOException()

    suspend fun run(onProgress: (Double) -> Unit = {}): Result = withContext(Dispatchers.IO) {
        val totalBytes = AtomicLong(0L)
        val lastEmitNs = AtomicLong(0L)
        val startNs = System.nanoTime()
        val deadlineNs = startNs + DURATION_NS

        withTimeoutOrNull(HARD_CAP_MS) {
            coroutineScope {
                (1..STREAMS).map {
                    async(Dispatchers.IO) {
                        val buf = ByteArray(64 * 1024)
                        var consecutiveErrors = 0
                        while (System.nanoTime() < deadlineNs) {
                            try {
                                Net.openStream(TEST_URL, IDENTITY, SOCKET_TIMEOUT_MS) { input ->
                                    while (System.nanoTime() < deadlineNs) {
                                        val n = input.read(buf)
                                        if (n <= 0) break
                                        consecutiveErrors = 0
                                        val sum = totalBytes.addAndGet(n.toLong())
                                        val nowNs = System.nanoTime()
                                        val prevNs = lastEmitNs.get()
                                        if (nowNs - prevNs >= PROGRESS_INTERVAL_NS && lastEmitNs.compareAndSet(prevNs, nowNs)) {
                                            val sec = ((nowNs - startNs) / 1_000_000_000.0).coerceAtLeast(0.2)
                                            onProgress((sum * 8.0) / (sec * 1_000_000.0))
                                        }
                                    }
                                }
                            } catch (c: CancellationException) {
                                throw c
                            } catch (_: IOException) {
                                if (System.nanoTime() >= deadlineNs) break
                                if (++consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) break
                                delay(250L * consecutiveErrors)
                            }
                        }
                    }
                }.awaitAll()
            }
        }

        val elapsedSec = ((System.nanoTime() - startNs).coerceAtMost(DURATION_NS) / 1_000_000_000.0).coerceAtLeast(0.1)
        val bytes = totalBytes.get()
        if (bytes <= 0L) throw NoData()
        val mbps = (bytes * 8.0) / (elapsedSec * 1_000_000.0)
        Result(mbps = mbps, megabytes = bytes / 1_048_576.0)
    }
}
