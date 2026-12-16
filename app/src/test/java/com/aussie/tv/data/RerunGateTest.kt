package com.aussie.tv.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The re-entrancy contract loadHomeFixtures (and any other refreshed pipeline) relies on. */
class RerunGateTest {

    @Test
    fun midFlightCallRunsExactlyOneRerun() = runBlocking {
        val gate = RerunGate()
        val firstStarted = CompletableDeferred<Unit>()
        val allowFinish = CompletableDeferred<Unit>()
        val runs = mutableListOf<String>()

        val first = launch {
            gate.run(force = false) { f ->
                runs += "run:$f"
                firstStarted.complete(Unit)
                allowFinish.await()
            }
        }
        firstStarted.await()
        assertTrue(gate.busy)

        // A call that lands mid-run must not queue up: it registers one rerun and returns.
        gate.run(force = false) { _ -> }
        assertTrue("the first pass is still going", gate.busy)

        allowFinish.complete(Unit)
        first.join()
        assertEquals(listOf("run:false", "run:false"), runs)
        assertFalse(gate.busy)
    }

    @Test
    fun midFlightForceForcesTheRerun() = runBlocking {
        val gate = RerunGate()
        val firstStarted = CompletableDeferred<Unit>()
        val allowFinish = CompletableDeferred<Unit>()
        val forces = mutableListOf<Boolean>()

        val first = launch {
            gate.run(force = false) { f ->
                forces += f
                if (forces.size == 1) {
                    firstStarted.complete(Unit)
                    allowFinish.await()
                }
            }
        }
        firstStarted.await()
        gate.run(force = true) { _ -> }

        allowFinish.complete(Unit)
        first.join()
        assertEquals(listOf(false, true), forces)
    }

    @Test
    fun manyMidFlightCallsCollapseIntoOneRerun() = runBlocking {
        val gate = RerunGate()
        val firstStarted = CompletableDeferred<Unit>()
        val allowFinish = CompletableDeferred<Unit>()
        var passes = 0

        val first = launch {
            gate.run(force = false) {
                passes++
                if (passes == 1) {
                    firstStarted.complete(Unit)
                    allowFinish.await()
                }
            }
        }
        firstStarted.await()
        repeat(5) { gate.run(force = false) { _ -> } }

        allowFinish.complete(Unit)
        first.join()
        assertEquals(2, passes) // initial pass + one rerun, not six
    }

    @Test
    fun bodyExceptionClearsBusyAndSkipsTheRerun() = runBlocking {
        val gate = RerunGate()
        try {
            gate.run(force = false) { throw java.io.IOException("load blew up") }
        } catch (_: java.io.IOException) {
            // expected
        }
        assertFalse("a failed pass must release the gate", gate.busy)

        // And the gate still works afterwards.
        var ran = false
        gate.run(force = false) { ran = true }
        assertTrue(ran)
    }
}
