package com.aussie.tv.data

import java.io.IOException

enum class TubeFailReason {
    RATE_LIMIT,
    NOT_AVAILABLE,
    NO_STREAMS,
    NETWORK,
    AUTH,
    UNKNOWN,
}

class TubePlayException(
    val reason: TubeFailReason,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

object TubeRateLimit {
    // Monotonic clock (nanoTime) avoids NTP wall-clock jumps; AtomicLong avoids lost updates on concurrent 429s.
    private val untilNs = java.util.concurrent.atomic.AtomicLong(0L)

    fun note429(retryAfterMs: Long?) {
        val waitMs = (retryAfterMs ?: 15_000L).coerceIn(1_000L, 120_000L)
        val target = System.nanoTime() + waitMs * 1_000_000L
        while (true) {
            val cur = untilNs.get()
            if (cur != 0L && cur - target >= 0L) return
            if (untilNs.compareAndSet(cur, target)) return
        }
    }

    fun waitMs(): Long {
        val target = untilNs.get()
        if (target == 0L) return 0L
        val remNs = target - System.nanoTime()
        return if (remNs <= 0L) 0L else (remNs + 999_999L) / 1_000_000L
    }

    fun throwIfLimited() {
        val wait = waitMs()
        if (wait > 0) throw TubePlayException(
            TubeFailReason.RATE_LIMIT,
            "YouTube is rate limiting requests. Try again in ${((wait + 999) / 1000)}s.",
        )
    }
}
