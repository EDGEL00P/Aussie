package com.aussie.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * On-demand stream utilities:
 * - Single-pass redirect pre-resolution + `Content-Range` size check
 * - Provider error-clip detection & season-pack guards
 * - Format badge extraction
 * - Keyless Apple iTunes movie trailers
 */
object StreamResolver {
    data class ResolvedLink(
        val url: String,
        val totalBytes: Long? = null,
        val headers: Map<String, String> = emptyMap(),
    )

    private val SENSITIVE_HEADERS = setOf("authorization", "cookie", "proxy-authorization")

    /**
     * Walks addon -> debrid -> CDN redirects once with `Range: bytes=0-0` so ExoPlayer
     * receives the final CDN URL directly (avoiding multi-hop stalls on MKV header/cues/seek).
     * Never throws: returns the original [url] on any failure.
     */
    suspend fun resolve(
        url: String,
        headers: Map<String, String> = emptyMap(),
        maxHops: Int = 8,
        timeoutMs: Long = 8_000L,
    ): ResolvedLink = withContext(Dispatchers.IO) {
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return@withContext ResolvedLink(url, headers = headers)
        }
        val client = Http.client(timeoutMs).newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        var currentUrl = url
        var reqHeaders = Net.mediaHeaders(headers)
        try {
            repeat(maxHops) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val builder = Request.Builder()
                    .url(currentUrl)
                    .header("Range", "bytes=0-0")
                reqHeaders.forEach { (k, v) -> builder.header(k, v) }
                val call = client.newCall(builder.build())
                // Net.cancellable pairs the call's socket with this coroutine: if the
                // scope dies mid-hop, the request is cancelled, not left running.
                val outcome: Pair<Boolean, ResolvedLink?> = Net.cancellable(call) { res ->
                    val code = res.code
                    val location = res.header("Location")
                    if (code in 301..308 && !location.isNullOrBlank()) {
                        val nextUrl = res.request.url.resolve(location)
                            ?: return@cancellable false to ResolvedLink(url, headers = headers)
                        val scheme = nextUrl.scheme.lowercase(Locale.US)
                        if (scheme != "http" && scheme != "https") {
                            return@cancellable false to ResolvedLink(url, headers = headers)
                        }
                        val prevUrl = res.request.url
                        val hostChanged = !prevUrl.host.equals(nextUrl.host, ignoreCase = true)
                        val portChanged = prevUrl.port != nextUrl.port
                        val downgraded = prevUrl.isHttps && !nextUrl.isHttps
                        if (hostChanged || portChanged || downgraded) {
                            reqHeaders = LinkedHashMap(
                                reqHeaders.filterKeys { it.lowercase(Locale.US) !in SENSITIVE_HEADERS },
                            )
                        }
                        currentUrl = nextUrl.toString()
                        return@cancellable true to null
                    }
                    if (code >= 400) return@cancellable false to ResolvedLink(url, headers = headers)
                    val total = when (code) {
                        206 -> res.header("Content-Range")
                            ?.substringAfterLast('/')
                            ?.trim()
                            ?.toLongOrNull()
                        200 -> res.header("Content-Length")?.trim()?.toLongOrNull()?.takeIf { it > 0L }
                        else -> null
                    }
                    false to ResolvedLink(currentUrl, totalBytes = total, headers = reqHeaders)
                }
                if (!outcome.first) return@withContext outcome.second ?: ResolvedLink(url, headers = headers)
            }
            ResolvedLink(currentUrl, headers = reqHeaders)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            ResolvedLink(url, headers = headers)
        }
    }
}

object StreamQualityUtils {
    private val SIZE_RE = Regex("""(?i)(\d+(?:[.,]\d+)?)\s*(TiB|GiB|MiB|TB|GB|MB)\b""")

    private const val MIN_CLAIMED_BYTES = 500L * 1024L * 1024L
    private const val MAX_ERROR_CLIP_BYTES = 5L * 1024L * 1024L

    /** Parses TiB/GiB/MiB/TB/GB/MB (including decimal commas like "14,8 GiB"). */
    fun parseSizeBytes(text: String): Long {
        val m = SIZE_RE.find(text) ?: return 0L
        val num = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return 0L
        val unit = m.groupValues[2].uppercase(Locale.US)
        val mult = when (unit) {
            "TIB" -> 1_099_511_627_776.0
            "TB" -> 1_000_000_000_000.0
            "GIB" -> 1_073_741_824.0
            "GB" -> 1_000_000_000.0
            "MIB" -> 1_048_576.0
            "MB" -> 1_000_000.0
            else -> return 0L
        }
        return (num * mult).toLong()
    }

    /**
     * Detects provider error videos (e.g. Comet's ~0.4 MB error clip) served in place
     * of a claimed multi-hundred-MB film or episode.
     */
    fun isProviderErrorClip(claimedBytes: Long, actualBytes: Long?): Boolean =
        actualBytes != null &&
            actualBytes > 0L &&
            claimedBytes >= MIN_CLAIMED_BYTES &&
            actualBytes <= MAX_ERROR_CLIP_BYTES

    /** Concise format tags for StreamFinder / SourcesDialog rows. */
    fun formatBadges(text: String): List<String> {
        val lower = text.lowercase(Locale.US)
        val out = ArrayList<String>(4)
        when {
            "2160p" in lower || "4k" in lower || "uhd" in lower -> out += "4K"
            "1440p" in lower -> out += "1440P"
            "1080p" in lower -> out += "1080P"
            "720p" in lower -> out += "720P"
        }
        when {
            Regex("""\b(dv|dovi|dolby.?vision)\b""").containsMatchIn(lower) -> out += "DV"
            "hdr10+" in lower || "hdr10plus" in lower -> out += "HDR10+"
            Regex("""\bhdr10?\b""").containsMatchIn(lower) -> out += "HDR"
            Regex("""\bhlg\b""").containsMatchIn(lower) -> out += "HLG"
        }
        if ("remux" in lower) out += "REMUX"
        if ("atmos" in lower) out += "ATMOS"
        return out
    }

    // ------------------------------------------------- shared source picking

    /** True when the stream plays as a plain URL: no magnet hash, or a debrid link already served over HTTP. */
    fun isDirectHttp(stream: ScrapedStream): Boolean {
        val hash = stream.infoHash?.takeIf { it.isNotBlank() }
        return hash == null ||
            (
                stream.isDebrid &&
                    (stream.url.startsWith("http://", ignoreCase = true) || stream.url.startsWith("https://", ignoreCase = true))
                )
    }

    /**
     * Pre-resolves redirects once and rejects provider error clips.
     * Returns null when the source is an error clip, not real video.
     */
    suspend fun resolveReal(stream: ScrapedStream): StreamResolver.ResolvedLink? {
        val resolved = StreamResolver.resolve(stream.url, stream.headers)
        if (isProviderErrorClip(stream.sizeGuess(), resolved.totalBytes)) return null
        return resolved
    }

    /**
     * The one ranking for scraped streams, shared by the on-demand pipeline and
     * the Stream Finder: cached first, then playability, resolution, quality,
     * relevance. [preferEpisodeNamed] breaks ties toward releases whose name
     * names exactly one episode (the season-pack guard).
     */
    fun rankComparator(
        preferEpisodeNamed: ((ScrapedStream) -> Boolean)? = null,
    ): Comparator<ScrapedStream> =
        compareByDescending<ScrapedStream> { it.cached }
            .thenByDescending { it.playabilityRank() }
            .thenByDescending { it.resolutionRank() }
            .thenByDescending { it.qualityRank() }
            .thenByDescending { if (preferEpisodeNamed?.invoke(it) == true) 1 else 0 }
            .thenByDescending { it.relevance }
}

/**
 * Keyless Apple iTunes movie trailer lookup.
 * Returns a direct HTTPS H.264 `previewUrl` playable natively in ExoPlayer with zero YouTube fragility.
 */
object AppleTrailers {
    private const val LIMIT = 50
    private val cache = ConcurrentHashMap<String, String>()
    private val NON_ALNUM = Regex("[^a-z0-9]+")
    private val TRAILING_YEAR = Regex("""\s*\(\d{4}\)\s*$""")

    suspend fun previewFor(title: String, year: Int? = null): String? = withContext(Dispatchers.IO) {
        val key = "${fold(title)}|${year ?: ""}"
        cache[key]?.let { return@withContext it }
        val country = Locale.getDefault().country.uppercase(Locale.US).takeIf { it.length == 2 } ?: "US"
        val countries = linkedSetOf(country, "US")
        for (c in countries) {
            val found = search(title, year, c)
            if (found != null) {
                if (cache.size > 200) cache.clear()
                cache[key] = found
                return@withContext found
            }
        }
        null
    }

    private suspend fun search(title: String, year: Int?, country: String): String? = attempt {
        val q = URLEncoder.encode(title.trim(), "UTF-8")
        val body = Net.get("https://itunes.apple.com/search?term=$q&country=$country&limit=$LIMIT", timeoutMs = 6_000)
        val arr = JSONObject(body).optJSONArray("results") ?: return@attempt null
        val list = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        pick(list, title, year)
    }.getOrNull()

    internal fun pick(results: List<JSONObject>, title: String, year: Int?): String? {
        val want = fold(title)
        if (want.isBlank()) return null
        for (r in results) {
            if (r.str("kind") != "feature-movie") continue
            val name = r.str("trackName")
            val preview = r.str("previewUrl")
            if (name.isBlank() || !preview.startsWith("https://", ignoreCase = true)) continue
            val bare = name.replace(TRAILING_YEAR, "")
            if (fold(name) != want && fold(bare) != want) continue
            if (year != null) {
                val released = r.str("releaseDate").take(4).toIntOrNull()
                if (released != null && abs(released - year) > 1) continue
            }
            return preview
        }
        return null
    }

    private fun fold(s: String): String =
        java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.US)
            .replace(NON_ALNUM, "")
}
