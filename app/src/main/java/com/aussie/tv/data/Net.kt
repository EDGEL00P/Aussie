package com.aussie.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import kotlin.coroutines.coroutineContext

object Net {

    const val UA =
        "Mozilla/5.0 (Linux; Android 11; SHIELD Android TV) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0 Safari/537.36 AndroidTV/1.0"

    suspend fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 20_000,
    ): String = request("GET", url, headers, null, timeoutMs)

    suspend fun postForm(
        url: String,
        form: Map<String, String>,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 25_000,
    ): String {
        val body = form.entries.joinToString("&") {
            "${URLEncoder.encode(it.key, "UTF-8")}=${URLEncoder.encode(it.value, "UTF-8")}"
        }
        return request(
            "POST",
            url,
            headers + ("Content-Type" to "application/x-www-form-urlencoded"),
            body.toByteArray(),
            timeoutMs,
        )
    }

    private fun buildRequest(
        url: String,
        headers: Map<String, String>,
        method: String = "GET",
        body: okhttp3.RequestBody? = null,
    ): Request = try {
        val builder = Request.Builder()
            .url(url.trim())
            .header("User-Agent", UA)
            .header("Accept", "*/*")
        headers.forEach { (key, value) ->
            val cleanKey = key.trim()
            val cleanValue = value.replace("\r", "").replace("\n", "").trim()
            if (cleanKey.isNotEmpty() && cleanValue.all { it == '\t' || it in '\u0020'..'\u007E' }) {
                builder.header(cleanKey, cleanValue)
            }
        }
        builder.method(method, body)
        builder.build()
    } catch (_: IllegalArgumentException) {
        // The message and cause would embed the full URL, which may carry credentials;
        // a URL that carries a credential is a secret (decisions.md).
        throw IOException("Invalid request URL or header")
    }

    /**
     * Header map for direct media requests (ExoPlayer sources and redirect
     * walking): a default UA when none is given, and names/values stripped to
     * printable ASCII so a bad header from a scraper can't kill the call.
     */
    internal fun mediaHeaders(headers: Map<String, String>): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            out["User-Agent"] = UA
        }
        for ((key, value) in headers) {
            val name = key.trim()
            val clean = value.replace("\r", "").replace("\n", "").trim()
            if (name.isNotEmpty() &&
                name.all { it in '\u0021'..'\u007E' && it != ':' } &&
                clean.all { it == '\t' || it in '\u0020'..'\u007E' }
            ) {
                out[name] = clean
            }
        }
        return out
    }

    suspend fun request(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        timeoutMs: Int = 20_000,
    ): String = withContext(Dispatchers.IO) {
        // Only idempotent reads are retried: a repeated POST could add a
        // torrent twice or burn a one-time device code.
        val attempts = if (method == "GET") Retry.MAX_ATTEMPTS else 1
        var attempt = 0
        while (true) {
            attempt++
            val contentType = headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value
            // OkHttp wants a body on POST/PUT even when empty.
            val requestBody = when {
                body != null -> body.toRequestBody(contentType?.toMediaTypeOrNull())
                method == "POST" || method == "PUT" || method == "PATCH" -> ByteArray(0).toRequestBody(null)
                else -> null
            }
            val req = buildRequest(url, headers, method, requestBody)
            val outcome = try {
                cancellable(Http.client(timeoutMs.toLong()).newCall(req)) { response ->
                    if (response.isSuccessful) {
                        val text = String(decompress(response.body?.bytes() ?: ByteArray(0)), Charsets.UTF_8)
                        Result.success(text)
                    } else {
                        Result.failure(
                            HttpStatusException(
                                response.code,
                                readErrorPreview(response),
                                Retry.retryAfterMs(response.header("Retry-After")),
                            )
                        )
                    }
                }
            } catch (error: IOException) {
                ensureActive()
                Result.failure(error)
            }
            val error = outcome.exceptionOrNull() ?: return@withContext outcome.getOrThrow()
            val wait = Retry.delayFor(error, attempt, attempts) ?: throw error
            delay(wait)
        }
        @Suppress("UNREACHABLE_CODE")
        error("unreachable")
    }

    /**
     * GET the first mirror that answers. Used where a public host moves
     * domain every few months (YTS, EZTV): the newest domain goes first and
     * the old ones stay as fallbacks.
     */
    suspend fun getAny(
        urls: List<String>,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 20_000,
    ): String {
        require(urls.isNotEmpty()) { "no mirrors" }
        var last: Throwable? = null
        for (url in urls) {
            try {
                return get(url, headers, timeoutMs)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                last = error
            }
        }
        throw last ?: IOException("no mirror answered")
    }

    /**
     * Runs a blocking OkHttp call so that cancelling the coroutine cancels the
     * socket immediately. CoroutineStart.UNDISPATCHED enters awaitCancellation()
     * synchronously before execute() starts, eliminating any startup race window.
     */
    internal suspend fun <T> cancellable(call: Call, read: (Response) -> T): T = coroutineScope {
        ensureActive()
        val finished = AtomicBoolean(false)
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                if (!finished.get()) call.cancel()
            }
        }
        try {
            ensureActive()
            call.execute().use(read)
        } catch (e: IOException) {
            ensureActive()
            throw e
        } finally {
            finished.set(true)
            watcher.cancel()
        }
    }

    /**
     * GET binary bytes through the shared client (and Secure DNS when on),
     * cancelling the socket if the coroutine is cancelled.
     */
    suspend fun bytes(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 15_000,
    ): ByteArray = withContext(Dispatchers.IO) {
        val req = buildRequest(url, headers)
        cancellable(Http.client(timeoutMs.toLong()).newCall(req)) { response ->
            if (!response.isSuccessful) {
                val detail = readErrorPreview(response)
                throw HttpStatusException(response.code, detail, Retry.retryAfterMs(response.header("Retry-After")))
            }
            response.body?.bytes() ?: throw IOException("Empty response")
        }
    }

    /**
     * GET a large text body and hand it to [block] line by line, never as one
     * String. A 200k-entry playlist is 60-100 MB of text: held whole (bytes,
     * then a decoded copy, then a String) it exhausts the 512 MB heap.
     */
    suspend fun <T> lines(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 60_000,
        block: (Sequence<String>) -> T,
    ): T {
        val job = coroutineContext.job
        return openStream(url, headers, timeoutMs) { raw ->
            maybeGzip(raw).use { decoded ->
                decoded.bufferedReader(Charsets.UTF_8).use { reader ->
                    // A 100 MB playlist parses for tens of seconds; stop at the next
                    // line once the loader is cancelled instead of finishing the file.
                    block(reader.lineSequence().onEach { if (!job.isActive) throw CancellationException("load cancelled") })
                }
            }
        }
    }

    /**
     * Cancellable streaming GET: opens the body through the shared client,
     * cancels the underlying socket if the coroutine cancels, and guarantees
     * the response body is closed when [block] finishes.
     */
    suspend fun <T> openStream(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 60_000,
        block: (InputStream) -> T,
    ): T = withContext(Dispatchers.IO) {
        val req = buildRequest(url, headers)
        cancellable(Http.client(timeoutMs.toLong()).newCall(req)) { response ->
            if (!response.isSuccessful) {
                val detail = readErrorPreview(response)
                throw HttpStatusException(response.code, detail, Retry.retryAfterMs(response.header("Retry-After")))
            }
            val stream = response.body?.byteStream() ?: throw IOException("Empty response")
            stream.use(block)
        }
    }

    /**
     * Opens a GET body as a stream through the shared client (and Secure DNS
     * when it is on). Throws on a non-2xx answer. The caller closes the stream.
     */
    fun open(url: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 60_000): InputStream {
        val req = buildRequest(url, headers)
        val response = Http.client(timeoutMs.toLong()).newCall(req).execute()
        if (!response.isSuccessful) {
            val detail = readErrorPreview(response)
            response.close()
            throw IOException("HTTP ${response.code} $detail")
        }
        return response.body?.byteStream() ?: run {
            response.close()
            throw IOException("Empty response")
        }
    }

    /** Reads at most 240 bytes of an error body so a huge error page cannot OOM. */
    private fun readErrorPreview(response: Response): String = runCatching {
        val body = response.body ?: return@runCatching ""
        body.byteStream().use { stream ->
            val buf = ByteArray(240)
            var total = 0
            while (total < buf.size) {
                val r = stream.read(buf, total, buf.size - total)
                if (r <= 0) break
                total += r
            }
            String(buf, 0, total, Charsets.UTF_8).replace('\n', ' ')
        }
    }.getOrDefault("")

    /**
     * Extracts a playable URL and headers from a playlist entry with a VLC-style pipe suffix.
     * Values are written percent-encoded when they have to carry `&` or `=`.
     */
    fun splitHeaders(raw: String): Pair<String, Map<String, String>> {
        val index = raw.indexOf('|')
        if (index < 0) return raw to emptyMap()
        val url = raw.substring(0, index)
        val headers = raw.substring(index + 1)
            .split('&')
            .mapNotNull { part ->
                val key = part.substringBefore('=', "").trim()
                val value = decodeOptionValue(part.substringAfter('=', ""))
                if (key.isNotEmpty() && value.isNotEmpty()) key to value else null
            }
            .toMap()
        return url to headers
    }

    /**
     * A playlist option value as Kodi writes it: percent-encoded when it has to
     * be. A value with nothing to decode is returned exactly as it came.
     */
    fun decodeOptionValue(raw: String): String {
        val value = raw.trim()
        if (!PERCENT_BYTE.containsMatchIn(value)) return value
        // `+` is a literal plus in these options, not a space.
        return runCatching { java.net.URLDecoder.decode(value.replace("+", "%2B"), "UTF-8") }.getOrDefault(value)
    }

    private val PERCENT_BYTE = Regex("%[0-9A-Fa-f]{2}")

    private fun isGzip(bytes: ByteArray): Boolean =
        bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()

    private const val MAX_DECOMPRESS_BYTES = 64 * 1024 * 1024

    /** Some panels and EPG hosts serve gzip without saying so. Decode by magic bytes (capped to prevent OOM). */
    fun decompress(bytes: ByteArray): ByteArray {
        if (!isGzip(bytes)) return bytes
        return runCatching {
            GZIPInputStream(ByteArrayInputStream(bytes)).use { gz ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = gz.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_DECOMPRESS_BYTES) throw IOException("Decompressed response exceeds limit")
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        }.getOrDefault(bytes)
    }

    /**
     * Streams a body that may be gzip (`.xml.gz` or a gzipped response) into
     * the caller. Sniffs two magic bytes (handling 1-byte short reads) and
     * pushes them back when not gzip.
     */
    fun maybeGzip(input: InputStream): InputStream {
        val probe = PushbackInputStream(input.buffered(), 2)
        val magic = ByteArray(2)
        var read = 0
        while (read < 2) {
            val r = probe.read(magic, read, 2 - read)
            if (r <= 0) break
            read += r
        }
        if (read > 0) probe.unread(magic, 0, read)
        return if (read == 2 && isGzip(magic)) GZIPInputStream(probe) else probe
    }
}
