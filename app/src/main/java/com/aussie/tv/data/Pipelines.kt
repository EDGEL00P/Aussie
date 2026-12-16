package com.aussie.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/**
 * `runCatching` for suspend code. Plain `runCatching` also catches
 * [CancellationException], so a loader cancelled by a settings change would
 * carry on, report "cancelled" as an error, and mark itself fresh.
 */
suspend inline fun <T> attempt(crossinline block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Throwable) {
        Result.failure(error)
    }

/**
 * One load at a time per pipeline.
 *
 * A plain `if (loading) return` guard drops the newest request: change the
 * Xtream password while the old list is still downloading and the new one is
 * never fetched. With a lane, a forced load cancels the one in flight and
 * takes its place; a background refresh (`replace = false`) yields to it.
 *
 * Callers are on the main thread (Compose effects), so [job] needs no lock.
 */
class Lane {
    private val gate = kotlinx.coroutines.sync.Mutex()
    @Volatile private var job: Job? = null

    val busy: Boolean get() = job?.isActive == true

    /** Runs [block] unless a load is in flight and [replace] is false. Returns false when skipped. */
    suspend fun run(replace: Boolean, block: suspend () -> Unit): Boolean {
        val prev = gate.withLock {
            val running = job
            if (running != null && running.isActive) {
                if (!replace) return false
                running.cancel()
                running
            } else {
                null
            }
        }
        prev?.join()
        // Re-check under the gate so concurrent replacing callers serialize cleanly.
        val mine: Job
        coroutineScope {
            val started = CompletableDeferred<Unit>()
            mine = launch {
                started.await()
                block()
            }
            val superseded = gate.withLock {
                val running = job
                if (running != null && running.isActive) {
                    if (!replace) {
                        mine.cancel()
                        return@withLock null
                    }
                    running.cancel()
                }
                job = mine
                running
            }
            if (!mine.isActive) {
                started.complete(Unit)
                return@coroutineScope
            }
            superseded?.join()
            started.complete(Unit)
        }
        return mine.isCompleted && !mine.isCancelled
    }
}

/**
 * One rerun at a time, and a call that lands mid-run asks for exactly one rerun.
 *
 * A plain `if (loading) return` guard drops the newest request: the guide lands
 * while the scoreboard is loading and the new leagues are never fetched. With a
 * rerun gate the mid-flight caller registers one rerun (forced if it asked for
 * force), and the running loop executes it when the current pass ends. Further
 * calls while the rerun is pending collapse into that same rerun.
 */
class RerunGate {
    @Volatile private var running = false
    @Volatile private var rerun = false
    @Volatile private var rerunForce = false

    val busy: Boolean get() = running

    /**
     * Runs [body] now if the gate is free; a caller that lands mid-run registers
     * one rerun and returns without running. The rerun loop ends when no caller
     * asked again during the last pass. [body] defaults to nothing so a caller
     * that only wants to flag a rerun can register and return.
     */
    suspend fun run(force: Boolean, body: suspend (force: Boolean) -> Unit = {}) {
        if (running) {
            rerun = true
            if (force) rerunForce = true
            return
        }
        running = true
        try {
            var nextForce = force
            do {
                rerun = false
                rerunForce = false
                body(nextForce)
                nextForce = rerunForce
            } while (rerun)
        } finally {
            running = false
        }
    }
}

/**
 * Success/failure record for one pipeline, and when it is next due.
 *
 * A launcher runs for weeks, so data must age out on its own, and a Shield
 * boots before its Wi-Fi is up, so a failed first load must be retried
 * instead of leaving an error on screen until the viewer presses something.
 */
class FeedHealth(
    /** Refresh a good result after this long. 0 means never on a timer. */
    private val maxAgeMs: Long,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Volatile var lastOk = 0L
        private set
    @Volatile var lastFail = 0L
        private set
    @Volatile var failures = 0
        private set
    @Volatile private var retryNow = false

    fun ok() {
        lastOk = clock()
        failures = 0
        retryNow = false
    }

    fun fail() {
        lastFail = clock()
        failures++
        retryNow = false
    }

    /** Network is back: a failed pipeline may retry at once, even if it previously succeeded. */
    fun networkBack() {
        if (failures > 0) {
            retryNow = true
            lastFail = 0L
        }
    }

    val failing: Boolean get() = failures > 0 && (retryNow || lastFail >= lastOk)

    fun due(now: Long = clock()): Boolean = when {
        failing -> retryNow || now - lastFail >= backoffMs(failures)
        lastOk == 0L -> true
        maxAgeMs <= 0L -> false
        else -> now - lastOk >= maxAgeMs
    }

    companion object {
        /** 30 s, 1 min, 2 min, 4 min ... up to 15 min between retries. */
        fun backoffMs(failures: Int): Long =
            (30_000L shl (failures - 1).coerceIn(0, 5)).coerceAtMost(15 * 60_000L)
    }
}
