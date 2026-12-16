package com.aussie.tv.data

import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * A non-2xx answer. The message keeps the old "HTTP <code> <body>" shape that
 * callers already match on (Trakt "401", device-code "authorization_pending").
 */
class HttpStatusException(
    val code: Int,
    val detail: String,
    /** Server-requested wait from a Retry-After header, if one was sent. */
    val retryAfterMs: Long? = null,
) : IOException("HTTP $code $detail")

/**
 * When a failed GET is worth a second try. Pure, so it is unit tested.
 *
 * Retried: dropped connections, 408, 425, 429 and 5xx, which are what a
 * Shield sees when Wi-Fi wakes slowly or a free API is briefly busy.
 * Never retried: other 4xx (bad key, missing item), a host that does not
 * resolve, a TLS failure, or a timeout, because a second try gives the same
 * answer and a timeout has already spent its full wait.
 */
object Retry {

    const val MAX_ATTEMPTS = 3
    private const val BASE_MS = 600L
    /** Above this a Retry-After is not honoured inline; the caller reports the error. */
    const val MAX_WAIT_MS = 8_000L

    fun retryable(error: Throwable): Boolean = when (error) {
        is HttpStatusException -> error.code == 408 || error.code == 425 || error.code == 429 || error.code in 500..599
        is UnknownHostException -> false
        is SSLException -> false
        // A timeout already cost the full timeout; three of them would stall a
        // parallel source search behind one dead host. Fail fast instead.
        is InterruptedIOException -> false
        is IOException -> !error.message.orEmpty().equals("Canceled", ignoreCase = true)
        else -> false
    }

    /**
     * Milliseconds to wait before attempt [attempt] + 1, or null to give up.
     * Exponential (600 ms, 1.2 s, ...) unless the server named a wait.
     */
    fun delayFor(error: Throwable, attempt: Int, maxAttempts: Int = MAX_ATTEMPTS): Long? {
        if (attempt >= maxAttempts || !retryable(error)) return null
        val asked = (error as? HttpStatusException)?.retryAfterMs
        if (asked != null) return if (asked in 0L..MAX_WAIT_MS) asked else null
        return BASE_MS shl (attempt - 1).coerceIn(0, 4)
    }

    /** Retry-After in delta-seconds. The HTTP-date form is rare on APIs and ignored. */
    fun retryAfterMs(header: String?): Long? =
        header?.trim()?.toLongOrNull()?.takeIf { it in 0L..(Long.MAX_VALUE / 1000L) }?.times(1000L)
}
