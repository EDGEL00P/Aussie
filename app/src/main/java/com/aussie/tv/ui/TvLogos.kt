package com.aussie.tv.ui

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.aussie.tv.data.Channel
import com.aussie.tv.data.ChannelHygiene
import com.aussie.tv.data.Net
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.util.Locale

/**
 * Real station logos for playlists that ship a country flag instead.
 *
 * Many panels fill `stream_icon` with the market's flag for every channel they
 * do not have artwork for, so a US wall reads as forty identical stars and
 * stripes. The iptv-org project publishes a channel list and a logo list; this
 * matches the playlist's names against it and hands the plate a real mark. The
 * two JSON files are cached for a week, so it costs one download.
 *
 * Both files are streamed, never held as a DOM: they are 7.7 MB and 5.6 MB and
 * parsing them into JSONObjects beside a 8 MB live payload pushed the app into
 * GC stalls long enough for an ANR. Only the channels of the markets the
 * playlist actually carries are kept, and only raster logos are indexed.
 *
 * The list is consulted after the viewer's own override: a panel that does
 * have real artwork keeps it, a flag does not stand in when the index knows
 * the station.
 */
object TvLogos {

    private const val CHANNELS = "channels.json"
    private const val LOGOS = "logos.json"
    private const val TTL_MS = 7L * 24 * 3_600_000L
    private const val MARKETS = "markets.txt"

    /** Incremented whenever the index loads or reloads so Compose readers recompose on market changes. */
    var version by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    /** Read from composition; true once the index is usable. */
    val ready: Boolean get() = version > 0

    private val loadMutex = kotlinx.coroutines.sync.Mutex()
    @Volatile private var loadedScope: String? = null
    @Volatile private var byName: java.util.TreeMap<String, String> = java.util.TreeMap()
    @Volatile private var byMarket: java.util.TreeMap<String, String> = java.util.TreeMap()
    /** Resolution per channel id, bounded so multi-day sessions never grow unboundedly. */
    private val resolved = android.util.LruCache<String, String>(4_096)
    private val missing = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Loads the index once per week, or reloads when playlist markets change. */
    suspend fun ensure(context: Context, markets: Set<String>) {
        val scope = markets.filter { it.isNotBlank() }.sorted().joinToString(",")
        if (ready && loadedScope == scope) return
        loadMutex.withLock {
            if (ready && loadedScope == scope) return@withLock
            try {
                val index = withContext(Dispatchers.IO) {
                    val dir = File(context.applicationContext.filesDir, "tv-logos").apply { mkdirs() }
                    val channels = File(dir, CHANNELS)
                    val logos = File(dir, LOGOS)
                    val stamp = File(dir, MARKETS)
                    val fresh = channels.exists() && logos.exists() &&
                        System.currentTimeMillis() - channels.lastModified() < TTL_MS &&
                        stamp.takeIf { it.exists() }?.readText() == scope
                    if (!fresh) {
                        val downloaded = download(channels, logos)
                        if (downloaded) {
                            runCatching { stamp.writeText(scope) }
                        } else if (!channels.exists() || !logos.exists()) {
                            return@withContext null
                        }
                    }
                    build(channels, logos, markets)
                } ?: return@withLock
                byName = index.first
                byMarket = index.second
                loadedScope = scope
                resolved.evictAll()
                missing.clear()
                version++
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Offline or the host is down: the playlist logo stays, as before.
            }
        }
    }

    /** A real logo for [channel], or null when the index has no match. */
    fun logoFor(channel: Channel): String? {
        if (!ready) return null
        val cacheKey = "${channel.id}|${channel.name}"
        resolved.get(cacheKey)?.let { return it }
        if (cacheKey in missing) return null
        val name = key(channel.name)
        if (name.length < 2) {
            if (missing.size > 8_192) missing.clear()
            missing += cacheKey
            return null
        }
        val market = channel.market ?: ChannelHygiene.marketOf(channel)
        // A market is a hard scope: the same name in another country is a
        // different station (Game+ used to be called Fantasy Sports Network).
        val hit = if (market != null) {
            byMarket["$market|$name"] ?: prefix(byMarket, "$market|$name")
        } else {
            byName[name] ?: prefix(byName, name)
        }
        if (hit == null) {
            if (missing.size > 8_192) missing.clear()
            missing += cacheKey
        } else {
            resolved.put(cacheKey, hit)
        }
        return hit
    }

    /** The nearest longer name ("Next Level Sports" -> "... Entertainment"). */
    private fun prefix(map: java.util.TreeMap<String, String>, prefix: String): String? {
        if (prefix.length < 5) return null
        var k: String? = map.ceilingKey(prefix)
        var seen = 0
        while (seen < 8) {
            val cur = k ?: break
            if (!cur.startsWith(prefix)) break
            map[cur]?.let { return it }
            k = map.higherKey(cur)
            seen++
        }
        return null
    }

    /**
     * Country-flag artwork, which a wall must not show in place of a station.
     * Panels usually point every channel of a market at one flag file.
     */
    fun isFlag(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val u = url.lowercase(Locale.US)
        val base = u.substringBefore('?').substringAfterLast('/').substringBefore('.')
        if (base == "flg" || base == "flag" || base == "flags") return true
        return u.contains("flagcdn.com") ||
            u.contains("flagsapi.com") ||
            u.contains("countryflags.com") ||
            u.contains("flagpedia.net") ||
            u.contains("flags.fmcdn.net") ||
            u.contains("flagdownload.com") ||
            u.contains("worldflagdb.com") ||
            u.contains("/flags/") ||
            u.contains("/flg.") ||
            u.endsWith("/flag.png") ||
            u.endsWith("/flag.jpg") ||
            u.contains("flag_of_")
    }

    private suspend fun streamToTemp(url: String, tmp: File): Boolean =
        Net.openStream(url, timeoutMs = 90_000) { raw ->
            Net.maybeGzip(raw).use { input ->
                var total = 0L
                tmp.outputStream().buffered().use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        total += n
                    }
                }
                total >= 100_000L
            }
        }

    private suspend fun download(channels: File, logos: File): Boolean = withContext(Dispatchers.IO) {
        val host = "https://iptv-org.github.io/api"
        val chTmp = File(channels.parentFile, "$CHANNELS.tmp")
        val lgTmp = File(logos.parentFile, "$LOGOS.tmp")
        try {
            // Stream directly to disk so neither multi-MB JSON payload ever sits in heap.
            if (!streamToTemp("$host/channels.json", chTmp)) return@withContext false
            if (!streamToTemp("$host/logos.json", lgTmp)) return@withContext false
            val ok1 = chTmp.renameTo(channels) || (channels.delete() && chTmp.renameTo(channels))
            val ok2 = lgTmp.renameTo(logos) || (logos.delete() && lgTmp.renameTo(logos))
            ok1 && ok2
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        } finally {
            runCatching { if (chTmp.exists()) chTmp.delete() }
            runCatching { if (lgTmp.exists()) lgTmp.delete() }
        }
    }

    /** Returns name -> url and "market|name" -> url, or null when the files are unusable. */
    private fun build(
        channels: File,
        logos: File,
        markets: Set<String>,
    ): Pair<java.util.TreeMap<String, String>, java.util.TreeMap<String, String>>? {
        val logoById = readLogos(logos)
        if (logoById.isEmpty()) return null
        return readChannels(channels, logoById, markets)
    }

    /** id -> first raster logo. Streamed, so only the map stays resident. */
    private fun readLogos(file: File): Map<String, String> {
        val out = HashMap<String, String>(40_000)
        try {
            JsonReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8)).use { r ->
                r.beginArray()
                while (r.hasNext()) {
                    if (r.peek() != JsonToken.BEGIN_OBJECT) {
                        r.skipValue()
                        continue
                    }
                    r.beginObject()
                    var id: String? = null
                    var url: String? = null
                    var format = ""
                    var inUse = true
                    var hasFeed = false
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "channel" -> id = r.stringOrNull()
                            "url" -> url = r.stringOrNull()
                            "format" -> format = r.stringOrNull().orEmpty()
                            "in_use" -> inUse = r.boolOrTrue()
                            "feed" -> hasFeed = r.stringOrNull() != null
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                    if (!inUse || hasFeed || id == null || url == null) continue
                    if (format.uppercase(Locale.US) !in RASTER) continue
                    if (url.endsWith(".svg", true)) continue
                    if (!out.containsKey(id)) out[id] = url
                }
                r.endArray()
            }
        } catch (_: Exception) {
            return emptyMap()
        }
        return out
    }

    /** name -> url, filtered to the playlist's markets. Streamed. */
    private fun readChannels(
        file: File,
        logoById: Map<String, String>,
        markets: Set<String>,
    ): Pair<java.util.TreeMap<String, String>, java.util.TreeMap<String, String>> {
        val scoped = markets.filter { it.isNotBlank() }.map { it.lowercase(Locale.US) }.toHashSet()
        val names = java.util.TreeMap<String, String>()
        val byMarket = java.util.TreeMap<String, String>()
        try {
            JsonReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8)).use { r ->
                r.beginArray()
                var seen = 0
                while (r.hasNext()) {
                    if (r.peek() != JsonToken.BEGIN_OBJECT) {
                        r.skipValue()
                        continue
                    }
                    r.beginObject()
                    var id: String? = null
                    var name: String? = null
                    var country = ""
                    var alts: List<String> = emptyList()
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "id" -> id = r.stringOrNull()
                            "name" -> name = r.stringOrNull()
                            "country" -> country = r.stringOrNull().orEmpty()
                            "alt_names" -> alts = r.strings()
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                    val url = id?.let { logoById[it] } ?: continue
                    val c = country.lowercase(Locale.US)
                    if (scoped.isNotEmpty() && c !in scoped) continue
                    val keys = LinkedHashSet<String>(4)
                    key(name.orEmpty()).takeIf { it.isNotBlank() }?.let(keys::add)
                    for (alt in alts) key(alt).takeIf { it.isNotBlank() }?.let(keys::add)
                    for (k in keys) {
                        names.putIfAbsent(k, url)
                        if (c.isNotBlank()) byMarket.putIfAbsent("$c|$k", url)
                    }
                    seen++
                }
                r.endArray()
            }
        } catch (_: Exception) {
            // A truncated cache costs the logos of the channels already read;
            // everything matched so far stays usable.
        }
        return names to byMarket
    }

    private fun JsonReader.stringOrNull(): String? =
        if (peek() == JsonToken.NULL) {
            nextNull()
            null
        } else {
            nextString()
        }

    private fun JsonReader.boolOrTrue(): Boolean = when (peek()) {
        JsonToken.BOOLEAN -> nextBoolean()
        JsonToken.NULL -> { nextNull(); true }
        else -> { skipValue(); true }
    }

    private fun JsonReader.strings(): List<String> {
        if (peek() != JsonToken.BEGIN_ARRAY) {
            skipValue()
            return emptyList()
        }
        val out = ArrayList<String>(2)
        beginArray()
        while (hasNext()) {
            stringOrNull()?.let(out::add)
        }
        endArray()
        return out
    }

    private val RASTER = setOf("PNG", "JPEG", "JPG", "WEBP")
    private val QUALITY = Regex(
        "\\b(?:fhd|uhd|hd|sd|4k|8k|2160p|1080p|1080i|720p|720i|576p|480p|hevc|h264|h265|raw|vip|backup)\\b"
    )
    private val NON_ALNUM = Regex("[^a-z0-9]+")

    /** "USA: ALTITUDE SPORTS HD" -> "altitude sports". */
    private fun key(raw: String): String =
        raw.lowercase(Locale.US)
            .replace('&', ' ')
            .replace(QUALITY, " ")
            .replace(NON_ALNUM, " ")
            .trim()
}
