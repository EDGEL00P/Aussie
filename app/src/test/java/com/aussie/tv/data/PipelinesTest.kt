package com.aussie.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** Single-flight lanes, cancellation-safe attempts and refresh scheduling. */
class PipelinesTest {

    // ---- attempt ----

    @Test
    fun attemptCapturesOrdinaryFailures() = runBlocking {
        val result = attempt<String> { throw IOException("HTTP 500 down") }
        assertTrue(result.isFailure)
        assertEquals("HTTP 500 down", result.exceptionOrNull()?.message)
    }

    @Test
    fun attemptRethrowsCancellation() = runBlocking {
        try {
            attempt<Unit> { throw CancellationException("settings changed") }
            fail("cancellation must not be swallowed")
        } catch (expected: CancellationException) {
            assertEquals("settings changed", expected.message)
        }
    }

    // ---- Lane ----

    @Test
    fun forcedLoadReplacesTheOneInFlight() = runBlocking {
        val lane = Lane()
        val started = CompletableDeferred<Unit>()
        var oldFinished = false
        var oldCancelled = false
        val old = launch {
            lane.run(replace = true) {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    oldCancelled = true
                }
            }
            oldFinished = true
        }
        started.await()
        var newRan = false
        assertTrue(lane.run(replace = true) { newRan = true })
        old.join()
        assertTrue("new settings must load", newRan)
        assertTrue("old load must be cancelled", oldCancelled)
        assertTrue("the replaced caller returns quietly", oldFinished)
    }

    @Test
    fun backgroundRefreshYieldsToALoadInFlight() = runBlocking {
        val lane = Lane()
        val gate = CompletableDeferred<Unit>()
        val running = launch { lane.run(replace = true) { gate.await() } }
        yield()
        assertTrue(lane.busy)
        var ran = false
        assertFalse(lane.run(replace = false) { ran = true })
        assertFalse(ran)
        gate.complete(Unit)
        running.join()
        assertFalse(lane.busy)
        assertTrue(lane.run(replace = false) { ran = true })
        assertTrue(ran)
    }

    @Test
    fun twoReplacingCallersEndWithOneRunner() = runBlocking {
        val lane = Lane()
        val gate = CompletableDeferred<Unit>()
        var active = 0
        var peak = 0
        suspend fun work() {
            active++
            peak = maxOf(peak, active)
            try { gate.await() } finally { active-- }
        }
        val a = async { lane.run(replace = true) { work() } }
        yield()
        val b = async { lane.run(replace = true) { work() } }
        val c = async { lane.run(replace = true) { work() } }
        yield(); yield()
        gate.complete(Unit)
        a.await(); b.await(); c.await()
        assertEquals("never two loads of one feed at once", 1, peak)
    }

    // ---- FeedHealth ----

    private class Clock(var now: Long = 1_000_000L) { fun read() = now }

    @Test
    fun neverLoadedIsDue() {
        assertTrue(FeedHealth(60_000L).due(5L))
    }

    @Test
    fun goodResultAgesOutAfterMaxAge() {
        val clock = Clock()
        val health = FeedHealth(60_000L, clock::read)
        health.ok()
        assertFalse(health.due(clock.now + 59_999))
        assertTrue(health.due(clock.now + 60_000))
    }

    @Test
    fun zeroMaxAgeNeverRefreshesOnATimer() {
        val clock = Clock()
        val health = FeedHealth(0L, clock::read)
        health.ok()
        assertFalse(health.due(clock.now + 30L * 24 * 3600_000))
    }

    @Test
    fun failuresBackOffAndRecover() {
        val clock = Clock()
        val health = FeedHealth(0L, clock::read)
        health.fail()
        assertTrue(health.failing)
        assertFalse(health.due(clock.now + 29_999))
        assertTrue(health.due(clock.now + 30_000))
        health.fail()
        assertFalse("second failure waits a minute", health.due(clock.now + 59_999))
        clock.now += 10
        health.ok()
        assertFalse(health.failing)
        assertEquals(0, health.failures)
    }

    @Test
    fun backoffIsCappedAtFifteenMinutes() {
        assertEquals(30_000L, FeedHealth.backoffMs(1))
        assertEquals(60_000L, FeedHealth.backoffMs(2))
        assertEquals(15 * 60_000L, FeedHealth.backoffMs(50))
    }

    @Test
    fun networkBackMakesAFailedFeedDueAtOnce() {
        val clock = Clock()
        val health = FeedHealth(0L, clock::read)
        repeat(4) { health.fail() }
        assertFalse(health.due(clock.now + 1))
        health.networkBack()
        assertTrue(health.due(clock.now + 1))
    }

    @Test
    fun networkBackLeavesAHealthyFeedAlone() {
        val clock = Clock()
        val health = FeedHealth(60_000L, clock::read)
        health.ok()
        health.networkBack()
        assertFalse(health.due(clock.now + 1))
    }

    @Test
    fun networkBackRetriesAFeedThatWorkedEarlier() {
        // A feed with an old success and a newer failure used to stop counting as
        // failing, so the returning network never made it due (FeedHealth.networkBack).
        val clock = Clock()
        val health = FeedHealth(0L, clock::read)
        health.ok()
        clock.now += 60_000
        health.fail()
        health.fail()
        assertFalse(health.due(clock.now + 1))
        health.networkBack()
        assertTrue("the network is back, so retry now", health.due(clock.now + 1))
    }

    @Test
    fun aReplacingLoadStartsOnlyAfterTheOldOneHasStopped() = runBlocking {
        val lane = Lane()
        val order = ArrayList<String>()
        val started = CompletableDeferred<Unit>()
        val old = launch {
            lane.run(replace = true) {
                order += "old start"
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    // Cleanup that must finish, such as closing a stream.
                    withContext(NonCancellable) {
                        delay(40)
                        order += "old cleaned up"
                    }
                }
            }
        }
        started.await()
        assertTrue(lane.run(replace = true) { order += "new start" })
        old.join()
        assertEquals(listOf("old start", "old cleaned up", "new start"), order)
    }
}
