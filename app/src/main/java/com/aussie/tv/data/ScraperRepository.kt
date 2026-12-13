package com.aussie.tv.data

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

data class ScrapedStream(
    val addon: String,
    val title: String,
    val url: String,
    val isDebrid: Boolean,
    /** Known to be cached on a debrid service (DMM hashlists / a cache index). */
    val cached: Boolean = false,
    val infoHash: String? = null,
    /** Index of the wanted file inside the torrent, as the addon gave it. */
    val fileIdx: Int? = null,
    /** Exact file name inside a torrent or season pack. */
    val filename: String? = null,
    /** Size of the wanted file, in bytes, when the addon reports it. */
    val sizeBytes: Long = 0L,
    /** Local title relevance, filled by the fused ranker. */
    val relevance: Double = 0.0,
) {
    /** One release: the same hash can hold many files, so the file is part of the key. */
    val identity: String
        get() = infoHash?.lowercase()?.let { "$it:${fileIdx ?: -1}" } ?: url
}

/**
 * The app's own scraper/indexer. With no setup it queries the free public
 * endpoints in [FreeSources]; a saved manifest URL is reused as the template
 * so one configuration applies everywhere.
 */
object ScraperRepository {

    private const val TIMEOUT = 30_000

    private fun typeOf(mediaType: String): String =
        if (mediaType.equals("tv", true) || mediaType.equals("show", true) || mediaType.equals("series", true)) "series" else "movie"

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun magnet(hash: String, name: String): String =
        "magnet:?xt=urn:btih:$hash&dn=${enc(name)}"

    /** The btih value from a magnet link, as lowercase hex or base32. */
    internal fun magnetHash(url: String): String? {
        if (!url.startsWith("magnet:", ignoreCase = true)) return null
        val value = Regex("""xt=urn:btih:([0-9A-Za-z]{32,40})""").find(url)
            ?.groupValues?.get(1) ?: return null
        return value.lowercase(Locale.US)
    }

    /**
     * Fused ranking: availability (direct > cached > P2P) and title relevance
     * are two independent ranked lists. RRF combines them by position, so a
     * strong title match cannot be buried just because one source has no
     * debrid flag. Duplicate hashes collapse even when the titles differ.
     */
    private fun List<ScrapedStream>.rank(query: String): List<ScrapedStream> {
        val unique = distinctBy { it.identity }
        val availability = unique.sortedWith(
            compareByDescending<ScrapedStream> { it.isDebrid }
                .thenByDescending { it.cached },
        )
        val phrase = SearchText.searchPhrase(query)
        val relevance = if (phrase.isBlank()) {
            emptyList()
        } else {
            SearchText.rank(phrase, unique, fields = { listOf(SearchText.Field(it.title)) })
                .map { ranked ->
                    ranked.value.copy(relevance = ranked.score / SearchText.BAND_EXACT)
                }
        }
        return SearchText.fuseWeighted(
            listOf(availability to 1.0, relevance to 1.4),
            key = { it.identity },
            k = 40,
        ).take(150)
    }

    /**
     * One TorBox cache check per search, for every hash that came back. The
     * cached flag feeds the fused ranking, so cached releases come first and an
     * uncached one is labelled before anyone presses play.
     */
    private suspend fun List<ScrapedStream>.withTorBoxCache(prefs: Prefs): List<ScrapedStream> {
        if (prefs.tbKey.isBlank() && prefs.pmKey.isBlank()) return this
        val hashes = mapNotNull { normalizeHash(it.infoHash) }.distinct()
        if (hashes.isEmpty()) return this
        val cached = DebridRepository.cachedHashes(prefs, hashes) ?: return this
        return map { stream ->
            val hash = normalizeHash(stream.infoHash)
            if (hash != null && hash in cached) stream.copy(cached = true) else stream
        }
    }

    /** Streams for a known IMDb id - used by the player without any config. */
    suspend fun streams(prefs: Prefs, imdbId: String, mediaType: String): List<ScrapedStream> =
        withContext(Dispatchers.IO) {
            if (imdbId.isBlank()) return@withContext emptyList()
            val type = typeOf(mediaType)
            coroutineScope {
                FreeSources.templates(prefs).map { addon -> async { fetchAddon(addon, imdbId, type) } }
                    .awaitAll().flatten().withTorBoxCache(prefs).rank(imdbId)
            }
        }

    /**
     * Streams for one episode. Addons want `tt...:season:episode`, so a pack can
     * report the right file. The cache indexes are included because a cached
     * pack is the fastest source once the file picker can find the episode.
     */
    suspend fun streamsForEpisode(
        prefs: Prefs,
        imdbId: String,
        season: Int,
        episode: Int,
    ): List<ScrapedStream> = withContext(Dispatchers.IO) {
        if (imdbId.isBlank()) return@withContext emptyList()
        val videoId = "$imdbId:$season:$episode"
        coroutineScope {
            val jobs = ArrayList<Deferred<List<ScrapedStream>>>()
            FreeSources.templates(prefs).forEach { addon ->
                jobs += async { fetchAddon(addon, videoId, "series") }
            }
            jobs += async { dmmById(imdbId) }
            jobs += async { eztv(imdbId) }
            jobs += async { prowlarr(prefs, imdbId) }
            jobs.awaitAll().flatten().withTorBoxCache(prefs).rank(imdbId)
        }
    }

    /**
     * Finder: an IMDb id fans out to the addons plus the cache indexes; a plain
     * title goes to the public indexer APIs. No login and no keys either way.
     */
    suspend fun streamsForQuery(prefs: Prefs, query: String, mediaType: String): List<ScrapedStream> =
        withContext(Dispatchers.IO) {
            val raw = query.trim()
            if (raw.isBlank()) return@withContext emptyList()
            val id = SearchText.imdbId(raw)
            // Release tags and episode numbers are noise in a title search.
            val phrase = SearchText.searchPhrase(raw).ifBlank { raw }
            coroutineScope {
                val jobs = ArrayList<Deferred<List<ScrapedStream>>>()
                if (id != null) {
                    val type = typeOf(mediaType)
                    FreeSources.templates(prefs).forEach { addon ->
                        jobs += async { fetchAddon(addon, id, type) }
                    }
                    jobs += async { dmmById(id) }
                    jobs += async { eztv(id) }
                    jobs += async { yts(id) }
                    jobs += async { prowlarr(prefs, id) }
                } else {
                    jobs += async { dmmSearch(phrase) }
                    jobs += async { torznabJson(phrase) }
                    jobs += async { torznabXml(phrase) }
                    jobs += async { prowlarr(prefs, phrase) }
                    jobs += async { yts(phrase) }
                    FreeSources.rssFeeds.forEach { feed -> jobs += async { rssFeed(feed, phrase) } }
                }
                jobs.awaitAll().flatten().withTorBoxCache(prefs).rank(phrase)
            }
        }

    private suspend fun fetchAddon(addon: FreeSources.Addon, imdbId: String, type: String): List<ScrapedStream> =
        attempt {
            val url = addon.template
                .replace("{type}", type)
                .replace("{id}", imdbId)
                .replace("{imdb}", imdbId)
            parseAddonStreams(addon.name, JSONObject(Net.get(url, timeoutMs = TIMEOUT)))
        }.getOrDefault(emptyList())

    /**
     * Stremio stream objects: `fileIdx` sits at the object root, and
     * `behaviorHints` carries `filename` and `videoSize`. Reading fileIdx from
     * behaviorHints (as the old code did) dropped every file hint.
     */
    internal fun parseAddonStreams(addon: String, root: JSONObject): List<ScrapedStream> {
        val arr = root.optJSONArray("streams") ?: return emptyList()
        val out = ArrayList<ScrapedStream>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.optJSONObject(i) ?: continue
            val name = s.str("title").ifBlank { s.str("name").ifBlank { "Stream ${i + 1}" } }
            // In Stremio protocol externalUrl opens a web browser, never a playable media stream.
            val link = s.str("url")
            val hints = s.optJSONObject("behaviorHints")
            val fileIdx = s.optInt("fileIdx", -1).takeIf { it >= 0 }
            val filename = hints?.strOrNull("filename")
            val sizeBytes = hints?.optLong("videoSize", 0L) ?: 0L
            val declared = s.str("infoHash").ifBlank { s.str("info_hash") }
                .lowercase(Locale.US)
                .takeIf { it.length == 40 || it.length == 32 }
            val hash = declared ?: magnetHash(link)
            val playable = when {
                link.startsWith("http") && link.contains(".torrent", ignoreCase = true) ->
                    if (hash != null) magnet(hash, name) else continue
                link.startsWith("http") -> link
                hash != null -> magnet(hash, name)
                else -> continue
            }
            out += ScrapedStream(
                addon = addon,
                title = name,
                url = playable,
                isDebrid = link.startsWith("http") && !link.contains(".torrent", ignoreCase = true),
                cached = s.optBoolean("cached", false),
                infoHash = hash,
                fileIdx = fileIdx,
                filename = filename,
                sizeBytes = sizeBytes,
            )
        }
        return out
    }

    /** Best cached DMM magnet for an IMDb id, or null when the index has none. */
    suspend fun cachedMagnetFor(prefs: Prefs, imdbId: String?): String? {
        if (imdbId.isNullOrBlank()) return null
        return attempt { dmmById(imdbId).firstOrNull()?.url }.getOrNull()
    }

    /** Zilean DMM hashlist search - POST JSON, no auth. */
    private suspend fun dmmSearch(query: String): List<ScrapedStream> = attempt {
        val body = JSONObject().put("queryText", query).toString()
        val text = Net.request(
            "POST",
            FreeSources.DMM_SEARCH,
            mapOf("Content-Type" to "application/json"),
            body.toByteArray(),
            TIMEOUT,
        )
        parseDmm(JSONArray(text), "Zilean / DMM")
    }.getOrDefault(emptyList())

    /** Same index, filtered by IMDb id - GET, no auth. */
    private suspend fun dmmById(imdbId: String): List<ScrapedStream> = attempt {
        parseDmm(JSONArray(Net.get("${FreeSources.DMM_BY_ID}?imdbId=$imdbId", timeoutMs = TIMEOUT)), "DMM hashes")
    }.getOrDefault(emptyList())

    private fun parseDmm(arr: JSONArray, source: String): List<ScrapedStream> {
        val out = ArrayList<ScrapedStream>()
        for (i in 0 until minOf(arr.length(), 60)) {
            val item = arr.optJSONObject(i) ?: continue
            if (item.optBoolean("trash", false)) continue
            val hash = item.str("info_hash").ifBlank { item.str("hash") }
            if (hash.length != 40 && hash.length != 32) continue
            val name = item.str("raw_title").ifBlank { item.str("parsed_title").ifBlank { "Cached release" } }
            out += ScrapedStream(
                addon = source,
                title = name,
                url = magnet(hash, name),
                isDebrid = false,
                cached = true,
                infoHash = hash,
            )
        }
        return out
    }

    /** StremThru Torznab: DMM + StremThru cache + DHT results, JSON output. */
    private suspend fun torznabJson(query: String): List<ScrapedStream> = attempt {
        val url = "${FreeSources.TORZNAB_JSON}?t=search&q=${enc(query)}&o=json&limit=50"
        parseTorznabJson(JSONObject(Net.get(url, timeoutMs = TIMEOUT)))
    }.getOrDefault(emptyList())

    /**
     * Torznab JSON mirrors the XML, so the hash is in the `infohash` attribute
     * (or the magnet link), never in `guid`. `guid` is a page URL.
     */
    internal fun parseTorznabJson(root: JSONObject): List<ScrapedStream> {
        val items = root.optJSONObject("channel")?.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<ScrapedStream>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            var hash: String? = null
            var magnetUrl: String? = null
            var seeders = 0
            val attrs = item.optJSONArray("attr")
            if (attrs != null) {
                for (a in 0 until attrs.length()) {
                    val attr = attrs.optJSONObject(a)?.optJSONObject("@attributes") ?: continue
                    when (attr.str("name").lowercase(Locale.US)) {
                        "infohash" -> hash = attr.str("value").lowercase(Locale.US)
                            .takeIf { it.length == 40 || it.length == 32 }
                        "magneturl" -> magnetUrl = attr.str("value")
                            .takeIf { it.startsWith("magnet:") }
                        "seeders" -> seeders = attr.str("value").toIntOrNull()
                            ?: attr.optInt("value")
                    }
                }
            }
            val link = magnetUrl ?: item.str("link")
            val finalHash = hash ?: magnetHash(link)
            val title = item.str("title").ifBlank { "Torrent $i" }
            val playable = when {
                link.startsWith("magnet:") -> link
                finalHash != null -> magnet(finalHash, title)
                else -> continue
            }
            out += ScrapedStream(
                addon = "StremThru index",
                title = title,
                url = playable,
                isDebrid = false,
                cached = seeders >= 100,
                infoHash = finalHash,
                sizeBytes = item.str("size").toLongOrNull() ?: item.optLong("size"),
            )
        }
        return out
    }

    /** bitmagnet Torznab only speaks XML; read the item blocks directly. */
    private suspend fun torznabXml(query: String): List<ScrapedStream> = attempt {
        val url = "${FreeSources.TORZNAB_XML}?t=search&q=${enc(query)}&limit=50"
        parseTorznabXml(Net.get(url, timeoutMs = TIMEOUT))
    }.getOrDefault(emptyList())

    /** Same Torznab XML fields as the JSON form; the hash is an attr or a magnet. */
    internal fun parseTorznabXml(xml: String): List<ScrapedStream> {
        val item = Regex("""<item>(.*?)</item>""", RegexOption.DOT_MATCHES_ALL)
        val title = Regex("""<title>(.*?)</title>""", RegexOption.DOT_MATCHES_ALL)
        val link = Regex("""<link>(.*?)</link>""", RegexOption.DOT_MATCHES_ALL)
        val infoHash = Regex(
            """<torznab:attr[^>]*name="infohash"[^>]*value="([0-9A-Za-z]{32,40})"""",
            RegexOption.IGNORE_CASE,
        )
        val magnetAttr = Regex(
            """<torznab:attr[^>]*name="magneturl"[^>]*value="(magnet:[^"]+)"""",
            RegexOption.IGNORE_CASE,
        )
        return item.findAll(xml).take(50).mapNotNull { match ->
            val block = match.groupValues[1]
            val linkValue = link.find(block)?.groupValues[1]?.trim().orEmpty()
            val magnetUrl = magnetAttr.find(block)?.groupValues?.get(1)
            val hash = infoHash.find(block)?.groupValues?.get(1)?.lowercase(Locale.US)
                ?: magnetHash(magnetUrl ?: linkValue)
            val playable = when {
                linkValue.startsWith("magnet:") -> linkValue
                magnetUrl != null -> magnetUrl
                hash != null -> magnet(hash, "Torrent")
                else -> return@mapNotNull null
            }
            ScrapedStream(
                addon = "bitmagnet DHT",
                title = title.find(block)?.groupValues?.get(1)?.trim() ?: "Torrent",
                url = playable,
                isDebrid = false,
                infoHash = hash,
            )
        }.toList()
    }

    /**
     * A user's own Prowlarr: GET /api/v1/search with the X-Api-Key header.
     * The Options screen already stores the URL and key, so this connects a
     * pipeline that was previously dead settings.
     */
    private suspend fun prowlarr(prefs: Prefs, query: String): List<ScrapedStream> = attempt {
        if (prefs.prowlarrUrl.isBlank() || query.isBlank()) return@attempt emptyList()
        val base = prefs.prowlarrUrl.trim().trimEnd('/').let {
            if (it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)) it else "http://$it"
        }
        val headers = if (prefs.prowlarrKey.isBlank()) emptyMap()
        else mapOf("X-Api-Key" to prefs.prowlarrKey)
        val url = "$base/api/v1/search?query=${enc(query)}&type=search&limit=50"
        parseProwlarr(JSONArray(Net.get(url, headers, TIMEOUT)))
    }.getOrDefault(emptyList())

    /** One Prowlarr release: torrents need a hash; usenet is not playable here. */
    internal fun parseProwlarr(arr: JSONArray): List<ScrapedStream> {
        val out = ArrayList<ScrapedStream>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (item.str("protocol").equals("usenet", true)) continue
            val title = item.str("title").ifBlank { "Prowlarr release" }
            val magnetField = item.str("magnetUrl")
            val hash = item.str("infoHash").lowercase(Locale.US)
                .takeIf { it.length == 40 || it.length == 32 }
                ?: magnetHash(magnetField)
                ?: continue
            val magnetUrl = magnetField.takeIf { it.startsWith("magnet:") }
                ?: magnet(hash, title)
            out += ScrapedStream(
                addon = item.str("indexer").ifBlank { "Prowlarr" },
                title = title,
                url = magnetUrl,
                isDebrid = false,
                infoHash = hash,
                sizeBytes = item.optLong("size"),
            )
        }
        return out
    }

    /** EZTV public API: TV by numeric IMDb id (without "tt" prefix), no key. */
    private suspend fun eztv(imdbId: String): List<ScrapedStream> = attempt {
        val digits = imdbId.removePrefix("tt").filter { it.isDigit() }
        if (digits.isBlank()) return@attempt emptyList()
        val root = JSONObject(Net.getAny(FreeSources.withQuery(FreeSources.EZTV_MIRRORS, "imdb_id=$digits&limit=40"), timeoutMs = TIMEOUT))
        val arr = root.optJSONArray("torrents") ?: return@attempt emptyList()
        val out = ArrayList<ScrapedStream>()
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val hash = t.str("hash")
            if (hash.length != 40) continue
            val name = t.str("filename").ifBlank { "EZTV release" }
            out += ScrapedStream("EZTV", name, magnet(hash, name), false, infoHash = hash)
        }
        out
    }.getOrDefault(emptyList())

    /** YTS public API: movies by IMDb id or title, no key. */
    private suspend fun yts(query: String): List<ScrapedStream> = attempt {
        val root = JSONObject(Net.getAny(FreeSources.withQuery(FreeSources.YTS_MIRRORS, "query_term=${enc(query)}&limit=10"), timeoutMs = TIMEOUT))
        val movies = root.optJSONObject("data")?.optJSONArray("movies") ?: return@attempt emptyList()
        val out = ArrayList<ScrapedStream>()
        for (m in 0 until movies.length()) {
            val movie = movies.optJSONObject(m) ?: continue
            val title = movie.optString("title", "YTS release")
            val torrents = movie.optJSONArray("torrents") ?: continue
            for (t in 0 until torrents.length()) {
                val torrent = torrents.optJSONObject(t) ?: continue
                val hash = torrent.optString("hash")
                if (hash.length != 40) continue
                val name = "$title ${torrent.optString("quality", "")}".trim()
                out += ScrapedStream("YTS", name, magnet(hash, name), false, infoHash = hash)
            }
        }
        out
    }.getOrDefault(emptyList())

    /** Public tracker RSS feeds: Nyaa, EZTV, Internet Archive, plus Torznab. */
    private suspend fun rssFeed(feed: FreeSources.RssFeed, query: String): List<ScrapedStream> = attempt {
        val q = if (feed.id == "archive-rss") "mediatype:movies AND $query" else query
        val url = feed.template.replace("{q}", enc(q))
        val parsed = parseRss(feed.name, Net.get(url, timeoutMs = TIMEOUT))
        // Feeds without a {q} parameter return global latest items; filter locally by query.
        if ("{q}" !in feed.template) {
            val phrase = SearchText.searchPhrase(query).ifBlank { query }
            parsed.filter { SearchText.match(phrase, it.title).band >= SearchText.BAND_WORD_START }
        } else {
            parsed
        }
    }.getOrDefault(emptyList())

    internal fun parseRss(source: String, xml: String): List<ScrapedStream> {
        val itemRegex = Regex("""<item>(.*?)</item>""", RegexOption.DOT_MATCHES_ALL)
        val titleRegex = Regex("""<title>(?:<!\[CDATA\[)?(.*?)(?:\]\]>)?</title>""", RegexOption.DOT_MATCHES_ALL)
        val linkRegex = Regex("""<link>(?:<!\[CDATA\[)?(.*?)(?:\]\]>)?</link>""", RegexOption.DOT_MATCHES_ALL)
        val hashRegex = Regex("""(?:infoHash|infohash|info_hash)>([0-9a-fA-F]{32,40})<""")
        val magnetRegex = Regex("""magnet:\?xt=urn:btih:[0-9a-zA-Z]{32,40}[^<\s&"]*""")
        return itemRegex.findAll(xml).take(40).mapNotNull { match ->
            val block = match.groupValues[1]
            val title = titleRegex.find(block)?.groupValues?.get(1)?.trim() ?: "RSS release"
            val hash = hashRegex.find(block)?.groupValues?.get(1)?.lowercase(Locale.US)
            val link = linkRegex.find(block)?.groupValues?.get(1)?.trim()
            val magnetUrl = magnetRegex.find(block)?.value
            val playable = magnetUrl
                ?: hash?.let { magnet(it, title) }
                ?: link?.takeIf { it.startsWith("http") && !it.contains(".torrent", true) }
                ?: return@mapNotNull null
            ScrapedStream(
                addon = source,
                title = title,
                url = playable,
                isDebrid = playable.startsWith("http"),
                infoHash = hash ?: magnetHash(playable),
            )
        }.toList()
    }
}

/**
 * Source quality rules taken from AIOStreams/Torrentio practice: no CAM rips,
 * cached Debrid files first, then the highest resolution and cleanest release.
 */
private val CAM_RELEASE = Regex("""(?i)\b(cam|camrip|hdcam|ts|telesync|scr|screener|dvdscr)\b""")
private val NON_ENGLISH = Regex("""(?i)\b(ita|fre|fra|ger|deu|spa|esp|rus|hin|tam|tel|kor|jpn|chi|mandarin|cantonese)\b""")

fun ScrapedStream.isCameraRelease(): Boolean = CAM_RELEASE.containsMatchIn(title)

fun ScrapedStream.isEnglishFriendly(): Boolean = !NON_ENGLISH.containsMatchIn(title)

fun ScrapedStream.resolutionRank(): Int {
    val text = title.lowercase()
    return when {
        "2160p" in text || "4k" in text || "uhd" in text -> 5
        "1440p" in text -> 4
        "1080p" in text -> 3
        "720p" in text -> 2
        "480p" in text -> 1
        else -> 0
    }
}

fun ScrapedStream.qualityRank(): Int {
    val text = title.lowercase()
    return when {
        "remux" in text -> 5
        "bluray" in text || "blu-ray" in text -> 4
        "web-dl" in text || "webdl" in text -> 3
        "webrip" in text || "web-rip" in text -> 2
        "hdtv" in text -> 1
        else -> 0
    }
}

private val AV1 = Regex("""(?i)\bav1\b""")
private val HI10_H264 = Regex("""(?i)(hi10p?|10.?bit).*(x264|h\.?264|avc)|(x264|h\.?264|avc).*(hi10p?|10.?bit)""")
private val DOLBY_VISION = Regex("""(?i)\b(dv|dovi|dolby.?vision)\b""")
private val HDR = Regex("""(?i)\bhdr(10\+?|10plus)?\b""")
private val SIZE_GB = Regex("""(?i)(\d+(?:\.\d+)?)\s*GB""")

/** File size in bytes: the addon's field, else the "14.8 GB" size text in its title. */
fun ScrapedStream.sizeGuess(): Long {
    if (sizeBytes > 0) return sizeBytes
    val gb = SIZE_GB.find(title)?.groupValues?.get(1)?.toDoubleOrNull() ?: return 0L
    return (gb * 1_073_741_824).toLong()
}

/**
 * Will this file play smoothly on a SHIELD over the network? 2 = yes, 1 = heavy,
 * 0 = likely to fail. The SHIELD has no AV1 or 10-bit H.264 hardware decoder;
 * Dolby Vision without an HDR10 base layer shows wrong colours or nothing on
 * most panels; and a 40 GB remux streams at 60-90 Mbps, more than most Wi-Fi
 * holds steadily. Ranked above resolution, so the first pick just plays.
 */
fun ScrapedStream.playabilityRank(): Int {
    val text = "$title ${filename.orEmpty()}"
    if (AV1.containsMatchIn(text)) return 0
    if (HI10_H264.containsMatchIn(text)) return 0
    if (DOLBY_VISION.containsMatchIn(text) && !HDR.containsMatchIn(text)) return 0
    val gb = sizeGuess() / 1_073_741_824.0
    val episode = PlaybackMeta.episodeOf(filename ?: title) != null
    val heavy = if (episode) 8.0 else 30.0
    val tooBig = if (episode) 15.0 else 50.0
    return when {
        gb > tooBig -> 0
        gb > heavy -> 1
        else -> 2
    }
}
