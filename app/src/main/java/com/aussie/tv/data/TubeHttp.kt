package com.aussie.tv.data

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.util.concurrent.atomic.AtomicLong

/**
 * YouTube's HTTP setup, matched to the NewPipe app (TeamNewPipe/NewPipe:
 * DownloaderImpl, PlayerDataSource, YoutubeHttpDataSource, December 2026).
 * Everything stays on the shared [Http] client, so Secure DNS still applies.
 */
object TubeHttp {

    /** NewPipe's DownloaderImpl user agent, used for InnerTube and web pages. */
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"

    /** Extraction: 30 s reads, like DownloaderImpl. */
    fun extractorClient(): OkHttpClient = Http.client(30_000)

    /**
     * Playback: one client per player, so the request counter starts at zero
     * for every video, as YoutubeHttpDataSource's does.
     */
    fun playerClient(timeoutMs: Long): OkHttpClient =
        Http.client(timeoutMs).newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor(StreamInterceptor())
            .build()

    /** Matches both query-encoded (&c=VISIONOS) and HLS path-encoded (/c/VISIONOS/) URLs (M56). */
    internal fun isVisionOsUrl(url: String): Boolean =
        YoutubeParsingHelper.isVisionOsStreamingUrl(url) ||
            url.contains("/c/VISIONOS/", ignoreCase = true) ||
            url.contains("c=VISIONOS", ignoreCase = true)

    /** Matches both query-encoded (&c=WEB) and HLS path-encoded (/c/WEB/) URLs. */
    internal fun isWebUrl(url: String): Boolean =
        YoutubeParsingHelper.isWebStreamingUrl(url) ||
            url.contains("/c/WEB/", ignoreCase = true) ||
            url.contains("c=WEB", ignoreCase = true)

    /** The 2-byte body YouTube's clients POST to videoplayback ("x\0"). */
    private val POST_BODY = byteArrayOf(0x78, 0)

    /**
     * Rewrites googlevideo requests (including HLS manifests and 302 CDN hops)
     * so POST + x\0 and the minting client's User-Agent survive redirects.
     */
    private class StreamInterceptor : Interceptor {
        private val requestNumber = AtomicLong(0)

        private fun rewrite(request: okhttp3.Request): okhttp3.Request {
            val url = request.url
            // Exact or a true subdomain: "evilgooglevideo.com" is not YouTube's CDN.
            val host = url.host
            if (host != "googlevideo.com" && !host.endsWith(".googlevideo.com")) return request
            val isPlayback = url.encodedPath.startsWith("/videoplayback")
            val isManifest = url.encodedPath.startsWith("/api/manifest/")
            if (!isPlayback && !isManifest) return request

            val builder = request.newBuilder()
            val progressive = url.encodedPath == "/videoplayback" && url.querySize > 0
            val target = if (progressive && url.queryParameter("rn") == null) {
                url.newBuilder().addQueryParameter("rn", requestNumber.getAndIncrement().toString()).build()
            } else {
                url
            }
            builder.url(target)

            val text = target.toString()
            when {
                isVisionOsUrl(text) ->
                    builder.header("User-Agent", YoutubeParsingHelper.getVisionOsUserAgent(null))
                isWebUrl(text) -> {
                    builder.header("User-Agent", USER_AGENT)
                    builder.header("Origin", "https://www.youtube.com")
                    builder.header("Referer", "https://www.youtube.com")
                    builder.header("Sec-Fetch-Dest", "empty")
                    builder.header("Sec-Fetch-Mode", "cors")
                    builder.header("Sec-Fetch-Site", "cross-site")
                }
                else -> builder.header("User-Agent", USER_AGENT)
            }

            if (isPlayback && request.method == "GET") builder.post(POST_BODY.toRequestBody(null))
            return builder.build()
        }

        override fun intercept(chain: Interceptor.Chain): Response {
            var current = rewrite(chain.request())
            var response = chain.proceed(current)
            var hops = 0
            while (response.code in REDIRECT_CODES && hops < MAX_HOPS) {
                val loc = response.header("Location") ?: break
                val nextUrl = current.url.resolve(loc) ?: break
                val code = response.code
                response.close()
                val builder = current.newBuilder().url(nextUrl)
                if (nextUrl.host != current.url.host) {
                    // A hop to another host never carries credentials, or the
                    // minting site's context, exactly as OkHttp itself does
                    // for Authorization when it follows redirects.
                    OFF_ORIGIN_HEADERS.forEach { builder.removeHeader(it) }
                }
                // 307 and 308 keep the method. The others start from GET, which
                // rewrite() turns back into POST + x\0 on videoplayback hops.
                current = if (code == 307 || code == 308) rewrite(builder.build()) else rewrite(builder.get().build())
                response = chain.proceed(current)
                hops++
            }
            return response
        }

        private val OFF_ORIGIN_HEADERS = listOf(
            "Authorization", "Cookie", "Origin", "Referer", "Sec-Fetch-Dest", "Sec-Fetch-Mode", "Sec-Fetch-Site",
        )

        private companion object {
            val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
            const val MAX_HOPS = 20
        }
    }
}
