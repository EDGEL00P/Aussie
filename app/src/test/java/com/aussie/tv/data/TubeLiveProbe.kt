package com.aussie.tv.data

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.schabi.newpipe.extractor.ServiceList
import java.net.HttpURLConnection
import java.net.URL

/**
 * Live network probe, skipped unless the TUBE_PROBE=1 environment variable is set. Shows which YouTube
 * stream kinds the extractor returns and whether Google's video servers accept
 * them deep into the file, where poToken enforcement answers 403.
 */
class TubeLiveProbe {

    @Test
    fun probe() = runBlocking {
        assumeTrue(System.getenv("TUBE_PROBE") == "1")
        YouTubeRepository.search("rick astley", 1) // initialises NewPipe
        for (id in listOf("dQw4w9WgXcQ", "aqz-KE-bpKQ")) {
            val ex = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=$id")
            ex.fetchPage()
            val hls = runCatching { ex.hlsUrl }.getOrNull().orEmpty()
            val vids = ex.videoOnlyStreams
            val auds = ex.audioStreams
            println("[$id] type=${ex.streamType} hls=${hls.isNotBlank()} videoOnly=${vids.size} audio=${auds.size} muxed=${ex.videoStreams.size}")
            vids.filter { it.height <= 1080 }.maxByOrNull { it.height }?.let { v ->
                val len = v.itagItem?.contentLength ?: -1L
                println("  video ${v.height}p ${v.format} len=$len delivery=${v.deliveryMethod}")
                println("  range@0      -> ${status(v.content, 0)}")
                if (len > 0) {
                    println("  range@50%    -> ${status(v.content, len / 2)}")
                    println("  range@90%    -> ${status(v.content, len * 9 / 10)}")
                    println("  player@50%   -> ${playerStatus(v.content, len / 2)}")
                    println("  player@90%   -> ${playerStatus(v.content, len * 9 / 10)}")
                }
            }
            if (hls.isNotBlank()) {
                val manifest = get(hls)
                println("  hls manifest -> ${manifest.first}, variants=${manifest.second.lines().count { it.startsWith("http") }}")
                val variant = manifest.second.lines().lastOrNull { it.startsWith("http") }
                if (variant != null) {
                    val media = get(variant)
                    val segs = media.second.lines().filter { it.startsWith("http") }
                    println("  variant      -> ${media.first}, segments=${segs.size}")
                    segs.getOrNull(segs.size / 2)?.let { println("  segment@50%  -> ${status(it, 0)}") }
                    segs.lastOrNull()?.let { println("  segment@end  -> ${status(it, 0)}") }
                    segs.getOrNull(segs.size / 2)?.let { println("  playerSeg@50%-> ${playerStatus(it, -1)}") }
                }
            }
        }
    }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 11; SHIELD Android TV)")
        }

    private fun status(url: String, from: Long): Int {
        val c = open(url)
        c.setRequestProperty("Range", "bytes=$from-${from + 65_535}")
        return try { c.responseCode } finally { c.disconnect() }
    }

    /** Through the app's own player client: POST, VISIONOS user agent, rn counter. */
    private val player = TubeHttp.playerClient(15_000)

    private fun playerStatus(url: String, from: Long): String {
        val builder = okhttp3.Request.Builder().url(url)
        if (from >= 0) builder.header("Range", "bytes=$from-${from + 65_535}")
        player.newCall(builder.build()).execute().use { r ->
            return "${r.code} via ${r.request.method} rn=${r.request.url.queryParameter("rn")}"
        }
    }

    private fun get(url: String): Pair<Int, String> {
        val c = open(url)
        return try {
            val code = c.responseCode
            code to (if (code in 200..299) c.inputStream.bufferedReader().readText() else "")
        } finally { c.disconnect() }
    }
}
