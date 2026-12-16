package com.aussie.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Reads an M3U playlist or an Xtream Codes panel into one catalogue.
 * Live channels and on-demand titles are treated separately.
 */
object IptvRepository {

    /** Many panels 403 without a player-looking UA. */
    internal const val PLAYER_UA = Net.UA

    /**
     * Everything in one call. Kept for callers that genuinely need the whole
     * catalogue; the app itself loads [loadLive] first and [loadCatalog] when
     * On Demand opens, so a 230k-title panel never blocks the channel list.
     */
    suspend fun load(prefs: Prefs): IptvData {
        val live = loadLive(prefs)
        val catalog = loadCatalog(prefs) ?: return live
        return live.copy(
            movies = catalog.movies,
            movieGroups = catalog.movieGroups,
            series = catalog.series,
            seriesGroups = catalog.seriesGroups,
        )
    }

    /** An Xtream line, and not shadowed by a Stalker login the viewer just set up. */
    internal fun isXtream(prefs: Prefs): Boolean =
        !Stalker.configured(prefs) &&
            prefs.xtreamHost.isNotBlank() && prefs.xtreamUser.isNotBlank() &&
            prefs.xtreamPass.isNotBlank()

    /**
     * Live channels only. This is the load the launcher waits for: Xtream
     * panels can publish 28k live streams, and the guide must be usable long
     * before the movies and series arrive.
     */
    suspend fun loadLive(prefs: Prefs): IptvData {
        // A Stalker login wins over the other sources: the viewer just set it up.
        if (Stalker.configured(prefs)) return Stalker.loadData(prefs)
        if (isXtream(prefs)) return loadXtreamChannels(prefs)
        if (prefs.m3uUrl.isNotBlank()) {
            // Streamed line by line: big playlists do not fit in memory as one String.
            return Net.lines(prefs.m3uUrl, timeoutMs = 60_000) { parseM3u(it, "M3U playlist") }
        }
        if (prefs.freeTv) return FreeTv.load(prefs)
        throw IllegalStateException("No playlist yet. Add one in Options.")
    }

    /**
     * Movies and series for an Xtream line. Null for sources whose single
     * playlist already carried everything (M3U, Stalker, Free TV).
     */
    suspend fun loadCatalog(prefs: Prefs): IptvCatalog? {
        if (!isXtream(prefs)) return null
        return withContext(Dispatchers.IO) {
            val session = signInXtream(prefs)
            val movies = normalizeGroups(
                loadXtreamVod(
                    session.api("get_vod_streams"),
                    session.api("get_vod_categories"),
                    session.base,
                    session.pathUser,
                    session.pathPass,
                )
            )
            val series = loadXtreamSeries(session.api("get_series"), session.api("get_series_categories"))
                .map { it.copy(group = GroupName.display(it.group)) }
            IptvCatalog(
                movies = movies,
                movieGroups = movies.map { it.group }.distinct(),
                series = series,
                seriesGroups = series.map { it.group }.distinct(),
            )
        }
    }

    // ---------------------------------------------------------------- M3U

    fun parseM3u(text: String, label: String): IptvData = parseM3u(text.lineSequence(), label)

    private val DEFAULT_HEADERS = mapOf("User-Agent" to PLAYER_UA)

    /** Kodi's catch-up modes that need no source: they share one default query. */
    private val DEFAULT_CATCHUP_MODES = setOf("default", "append", "shift", "timeshift")

    /**
     * Headers from a VLC option or a Kodi property. Kodi writes values
     * percent-encoded when they have to carry `&` or `=`, and `stream_headers`
     * can carry any header, not only the two this app used to keep.
     */
    internal fun playlistHeaders(line: String): Map<String, String> {
        val option = line.substringAfter(':', "")
        val anyHeader = option.contains("stream_headers=", ignoreCase = true)
        val parts = if (anyHeader) {
            val idx = option.indexOf("stream_headers=", ignoreCase = true)
            option.substring(idx + "stream_headers=".length).split('&')
        } else {
            listOf(option)
        }
        val out = LinkedHashMap<String, String>()
        for (part in parts) {
            val key = part.substringBefore('=', "").trim()
            if (key.isEmpty()) continue
            val value = Net.decodeOptionValue(part.substringAfter('=', ""))
                .replace("\r", "").replace("\n", "")
                .filter { it == '\t' || it in '\u0020'..'\u007E' }
                .trim()
            if (value.isEmpty()) continue
            headerName(key, anyHeader)?.let { out[it] = value }
        }
        return out
    }

    /** The HTTP header an option names: `http-user-agent`, `User-Agent` and `user-agent` all read alike. */
    private fun headerName(rawKey: String, anyName: Boolean): String? {
        val lower = rawKey.lowercase(java.util.Locale.US)
        val bare = if (lower.startsWith("http-")) rawKey.drop(5) else rawKey
        return when (bare.lowercase(java.util.Locale.US)) {
            "user-agent" -> "User-Agent"
            "referer", "referrer" -> "Referer"
            "origin" -> "Origin"
            // Inside stream_headers the key is the header's own name.
            else -> bare.takeIf { anyName && it.matches(HEADER_NAME) }
        }
    }

    private val HEADER_NAME = Regex("""[A-Za-z0-9-]{1,64}""")

    /** Xtream reports an account's expiry as Unix seconds; a few panels write a date. */
    internal fun expiryLabel(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val epoch = text.toLongOrNull() ?: return text
        if (epoch <= 0L) return null
        val ms = when {
            text.length in 9..11 -> epoch * 1000L
            text.length == 13 -> epoch
            else -> return null
        }
        return runCatching {
            val date = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            date.takeIf { it.year in 1970..2200 }?.toString()
        }.getOrNull()
    }

    private val ZONE_OFFSET_RE = Regex("""^(?:UTC|GMT)?([+-])(\d{1,2})(?::?(\d{2}))?$""", RegexOption.IGNORE_CASE)
    private val AVAILABLE_ZONES: Set<String> by lazy { java.util.TimeZone.getAvailableIDs().toHashSet() }
    private val MOVIE_GROUP_RE = Regex("""\b(?:movies?|vod|films?|cinema|series|shows)\b""")

    /**
     * The zone a panel names, in any of the forms they use: a zone id
     * ("Europe/London"), a bare "UTC" or "GMT", or an offset such as "UTC+3".
     * Null when the name is empty or means nothing, so the device zone is used
     * instead of Java's silent GMT.
     */
    fun panelZone(name: String?): java.util.TimeZone? {
        val text = name?.trim().orEmpty()
        if (text.isEmpty() || text.equals("null", ignoreCase = true)) return null
        val offset = ZONE_OFFSET_RE.matchEntire(text)
        if (offset != null) {
            val hours = offset.groupValues[2].toLongOrNull() ?: return null
            val minutes = offset.groupValues[3].toLongOrNull() ?: 0L
            if (hours > 14L || minutes > 59L || (hours == 14L && minutes > 0L)) return null
            val sign = if (offset.groupValues[1] == "-") -1L else 1L
            return java.util.SimpleTimeZone((sign * (hours * 60L + minutes) * 60_000L).toInt(), text)
        }
        return text.takeIf { it in AVAILABLE_ZONES }?.let { java.util.TimeZone.getTimeZone(it) }
    }

    fun parseM3u(lines: Sequence<String>, label: String): IptvData {
        // One shared String per group name: 200k entries name maybe 2k groups.
        val groupPool = HashMap<String, String>()
        fun pooled(value: String): String = groupPool.getOrPut(value) { value }
        val live = ArrayList<Channel>(2048)
        val movies = ArrayList<Channel>(512)
        val movieGroups = LinkedHashSet<String>()
        val seen = HashSet<String>(4096)
        var epg: String? = null
        var pending: Channel? = null
        var pendingHeaders = DEFAULT_HEADERS
        var pendingEpgId: String? = null
        var pendingAliases: List<String> = emptyList()

        // Kodi treats #EXTGRP as a begin directive: it holds for every channel
        // that follows until the next group changes it.
        var stickyGroup: String? = null
        for (raw in lines) {
            // Strip the BOM: a playlist saved on Windows still needs its header.
            val line = raw.trim().removePrefix("\uFEFF")
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTM3U")) {
                epg = attr(line, "url-tvg") ?: attr(line, "x-tvg-url") ?: attr(line, "tvg-url")
                continue
            }
            if (line.startsWith("#EXTINF")) {
                pendingHeaders = DEFAULT_HEADERS
                // Split once outside quotes so we don't scan #EXTINF 11 times per channel.
                val (head, display) = splitExtinf(line)
                val tvgName = attrInHead(head, "tvg-name")?.trim().orEmpty()
                val name = display.ifBlank { tvgName }.ifBlank { "Unknown" }
                val logo = attrInHead(head, "tvg-logo")
                val ownGroup = attrInHead(head, "group-title")?.trim()?.substringBefore(';')?.ifBlank { null }
                // Kodi: a group-title ends the run of an #EXTGRP line, which only
                // holds for the entries that name no group of their own.
                if (ownGroup != null) stickyGroup = null
                val group = ownGroup ?: stickyGroup ?: "Uncategorised"
                val keys = guideKeysFromHead(head, display, tvgName)
                // Kodi's catch-up attributes: days kept, a correction to the
                // provider's clock, and a source template or a named mode.
                val catchupDays = attrInHead(head, "catchup-days")?.trim()?.toDoubleOrNull()?.toInt()?.coerceIn(0, 30) ?: 0
                val catchupSource = attrInHead(head, "catchup-source")?.trim()?.takeIf { it.isNotEmpty() }
                val catchupMode = attrInHead(head, "catchup")?.trim()?.lowercase(java.util.Locale.US).orEmpty()
                val catchupTemplate = when {
                    catchupDays <= 0 -> null
                    catchupSource != null -> catchupSource
                    // Only the modes with a known default query are filled in;
                    // flussonic, xc and vod are left alone rather than guessed.
                    catchupMode in DEFAULT_CATCHUP_MODES -> "{url}{url?}utc={utc}&lutc={lutc}"
                    else -> null
                }
                pending = Channel(
                    id = "pending",
                    name = name,
                    url = "",
                    logo = logo,
                    group = pooled(group),
                    headers = DEFAULT_HEADERS,
                    archiveDays = catchupDays,
                    catchupTemplate = catchupTemplate,
                    catchupCorrectionSec = attrInHead(head, "catchup-correction")?.trim()?.toLongOrNull() ?: 0L,
                )
                pendingEpgId = keys.firstOrNull()
                pendingAliases = if (keys.size > 1) keys.subList(1, keys.size) else emptyList()
                continue
            }
            if (line.startsWith("#EXTGRP:")) {
                // Kodi splits a `;`-separated list and keeps the first name.
                val name = line.substringAfter(':').trim().substringBefore(';').trim()
                stickyGroup = name.ifBlank { null }
                val current = pending
                if (current != null && name.isNotBlank()) pending = current.copy(group = pooled(name))
                continue
            }
            if (line.startsWith("#EXTVLCOPT:") || line.startsWith("#KODIPROP:")) {
                // VLC and Kodi options carry headers, several at a time in stream_headers.
                pendingHeaders = pendingHeaders + playlistHeaders(line)
                continue
            }
            if (line.startsWith("#")) continue

            val current = pending ?: continue
            val (url, inlineHeaders) = Net.splitHeaders(line)
            if (url.isBlank() || !seen.add(url)) {
                pending = null
                pendingHeaders = DEFAULT_HEADERS
                pendingEpgId = null
                pendingAliases = emptyList()
                continue
            }
            val channel = current.copy(
                id = url,
                url = url,
                headers = if (inlineHeaders.isEmpty()) pendingHeaders else pendingHeaders + inlineHeaders,
                epgId = pendingEpgId,
                epgAliases = pendingAliases,
            )
            if (isMovieChannel(channel)) {
                movies.add(channel.copy(kind = Channel.Kind.MOVIE))
                movieGroups.add(channel.group)
            } else {
                live.add(channel)
            }
            pending = null
            pendingHeaders = DEFAULT_HEADERS
            pendingEpgId = null
            pendingAliases = emptyList()
        }

        if (live.isEmpty() && movies.isEmpty()) {
            throw IllegalStateException("This playlist has no channels.")
        }

        // A worldwide panel lists every market. Keep the English ones so the
        // wall, the guide and the sports scan stay usable, then merge copies of
        // one channel at several qualities into one row.
        val liveResult = finalizeLive(live)
        val (films, shows) = OnDemandRepository.splitM3uSeries(movies)
        val normFilms = normalizeGroups(films)
        val normShows = shows.map { it.copy(group = GroupName.display(it.group)) }
        return IptvData(
            channels = liveResult.channels,
            movies = normFilms,
            groups = liveResult.groups,
            movieGroups = normFilms.map { it.group }.distinct(),
            series = normShows,
            seriesGroups = normShows.map { it.group }.distinct(),
            sourceLabel = label,
            epgUrl = epg,
            hiddenChannels = liveResult.hiddenChannels,
            unresolvedChannels = liveResult.unresolvedChannels,
        )
    }

    private val MOVIE_EXTENSIONS = listOf(
        ".mkv", ".mp4", ".avi", ".m4v", ".mov", ".webm", ".wmv", ".mpg", ".mpeg",
    )

    /**
     * Panels put films in ordinary groups too, so the file extension decides
     * as well. Kodi makes the same split from explicit VOD attributes.
     */
    private fun isMovieChannel(channel: Channel): Boolean {
        val path = channel.url.substringBefore('?').lowercase()
        if (MOVIE_EXTENSIONS.any { path.endsWith(it) }) return true
        // Live HLS / MPEG-TS channels in groups like "Sky Cinema" or "24/7 Shows" stay live TV.
        if (path.endsWith(".m3u8") || path.endsWith(".ts") || "/live/" in path) return false
        if ("/movie/" in path || "/series/" in path) return true
        return isMovieGroup(channel.group)
    }

    private fun isMovieGroup(group: String): Boolean {
        val g = group.lowercase()
        return MOVIE_GROUP_RE.containsMatchIn(g)
    }

    internal fun guideKeys(line: String, display: String, tvgName: String): List<String> =
        guideKeysFromHead(if (line.startsWith("#EXTINF")) extinfHead(line) else line, display, tvgName)

    private fun guideKeysFromHead(head: String, display: String, tvgName: String): List<String> {
        val out = ArrayList<String>(3)
        fun add(value: String?) {
            val v = value?.trim().orEmpty()
            if (v.isNotEmpty() && out.none { it.equals(v, ignoreCase = true) }) out.add(v)
        }
        for (key in ID_ATTRIBUTES) add(attrInHead(head, key))
        if (tvgName.isNotBlank()) {
            if (!tvgName.equals(display, ignoreCase = true)) add(tvgName)
            val spaced = tvgName.replace('_', ' ')
            if (spaced != tvgName && !spaced.equals(display, ignoreCase = true)) add(spaced)
        }
        return out
    }

    private val ID_ATTRIBUTES = listOf("tvg-id", "channel-id", "tvg-epgid", "epg-id")

    /** Splits an #EXTINF line into (attribute head, display name) in a single pass. */
    private fun splitExtinf(line: String): Pair<String, String> {
        var quoted = false
        for (index in line.indices) {
            when (line[index]) {
                '"' -> quoted = !quoted
                ',' -> if (!quoted) return line.substring(0, index) to line.substring(index + 1).trim()
            }
        }
        return line to ""
    }

    /** Text before the first comma that is not inside a quoted attribute value. */
    private fun extinfHead(line: String): String = splitExtinf(line).first

    private fun attr(line: String, key: String): String? =
        attrInHead(if (line.startsWith("#EXTINF")) extinfHead(line) else line, key)

    /**
     * Attribute reader for #EXTINF / #EXTM3U head. Scans only outside quotes;
     * returns null for empty quoted values.
     */
    private fun attrInHead(head: String, key: String): String? {
        val marker = "$key="
        var i = 0
        var quoted = false
        while (i < head.length) {
            val c = head[i]
            if (c == '"') {
                quoted = !quoted
                i++
                continue
            }
            if (!quoted && head.regionMatches(i, marker, 0, marker.length, ignoreCase = true)) {
                val before = if (i == 0) ' ' else head[i - 1]
                if (before == ' ' || before == ',' || before == '\t') {
                    val valueStart = i + marker.length
                    if (valueStart < head.length && head[valueStart] == '"') {
                        val end = head.indexOf('"', valueStart + 1)
                        return if (end > valueStart) head.substring(valueStart + 1, end).ifBlank { null } else null
                    }
                    val end = head.indexOfAny(charArrayOf(' ', ',', '\t'), valueStart)
                    val bare = if (end < 0) head.substring(valueStart) else head.substring(valueStart, end)
                    return bare.ifBlank { null }
                }
            }
            i++
        }
        return null
    }

    // ------------------------------------------------------------ Xtream

    /** Encodes one URL path segment. Spaces must be %20, not '+', in a path. */
    private fun pathEncode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    /** One Xtream sign-in: host, credentials, container and server zone. */
    private class XtreamSession(
        val base: String,
        val pathUser: String,
        val pathPass: String,
        private val auth: String,
        val liveExt: String,
        val serverZone: String?,
        val maxConnections: Int,
    ) {
        fun api(action: String) = "$base/player_api.php?$auth&action=$action"
    }

    /**
     * Check the line before loading anything: a rejected login must say so,
     * not look like an empty panel. Shared by the live and catalogue halves.
     */
    private suspend fun signInXtream(prefs: Prefs): XtreamSession {
        // One sign-in per host+login per process: a cold live+catalog load used to
        // call player_api.php twice. Cleared when the sign-in is rejected, and on
        // any profile/settings change, so a new session is never served stale.
        val key = "${normalizeHost(prefs.xtreamHost)}|${prefs.xtreamUser}|${prefs.xtreamPass}"
        sessionCache[key]?.let { return it }
        val base = normalizeHost(prefs.xtreamHost)
        val user = prefs.xtreamUser
        val pass = prefs.xtreamPass
        val auth = "username=${URLEncoder.encode(user, "UTF-8")}&password=${URLEncoder.encode(pass, "UTF-8")}"

        val account = attempt {
            JSONObject(Net.get("$base/player_api.php?$auth", timeoutMs = 30_000))
        }.getOrElse {
            throw IllegalStateException("Xtream sign-in failed. Check the server, username and password.")
        }
        val userInfo = account.optJSONObject("user_info")
            ?: throw IllegalStateException("Xtream sign-in failed. Check the server, username and password.")
        val status = userInfo.str("status")
        if (userInfo.str("auth") == "0" ||
            (status.isNotBlank() && !status.equals("Active", true))
        ) {
            val expiry = expiryLabel(userInfo.str("exp_date"))
            throw IllegalStateException(
                "Xtream sign-in rejected (${status.ifBlank { "unknown" }})" +
                    (expiry?.let { " - expired $it" } ?: ""),
            )
        }

        // allowed_output_formats lists the live containers the line may use.
        // Prefer HLS; MPEG-TS is the fallback both Xtream and Media3 support.
        val formats = userInfo.optJSONArray("allowed_output_formats")
        val allowed = ArrayList<String>(formats?.length() ?: 0)
        if (formats != null) {
            for (i in 0 until formats.length()) allowed.add(formats.str(i).lowercase())
        }
        val liveExt = if ("m3u8" in allowed) "m3u8" else "ts"

        // Catch-up start times are read in the server's own zone.
        val serverZone = account.optJSONObject("server_info")?.strOrNull("timezone")
        val session = XtreamSession(
            base = base,
            pathUser = pathEncode(user),
            pathPass = pathEncode(pass),
            auth = auth,
            liveExt = liveExt,
            serverZone = serverZone,
            maxConnections = userInfo.str("max_connections").toIntOrNull() ?: 0,
        )
        sessionCache.clear()
        sessionCache[key] = session
        return session
    }

    /** One sign-in per Xtream panel per process, keyed by host+user+pass. */
    // ConcurrentHashMap: the live and catalog lanes can sign in concurrently.
    private val sessionCache = java.util.concurrent.ConcurrentHashMap<String, XtreamSession>()

    /** Live channels only: the fast half of an Xtream panel. */
    private suspend fun loadXtreamChannels(prefs: Prefs): IptvData = withContext(Dispatchers.IO) {
        val session = signInXtream(prefs)
        val live = loadXtreamLive(
            session.api("get_live_streams"),
            session.api("get_live_categories"),
            session.base,
            session.pathUser,
            session.pathPass,
            session.liveExt,
            session.serverZone,
        )
        if (live.isEmpty()) throw IllegalStateException("Xtream returned no channels.")

        // A worldwide panel lists every market. Keep the English ones, then
        // merge copies of one channel at several qualities into one row.
        val result = finalizeLive(live)
        IptvData(
            channels = result.channels,
            movies = emptyList(),
            groups = result.groups,
            movieGroups = emptyList(),
            series = emptyList(),
            seriesGroups = emptyList(),
            sourceLabel = session.base.substringAfter("://").trimEnd('/'),
            hiddenChannels = result.hiddenChannels,
            unresolvedChannels = result.unresolvedChannels,
            maxConnections = session.maxConnections,
        )
    }

    private suspend fun loadXtreamLive(
        streamsUrl: String,
        catsUrl: String,
        base: String,
        pathUser: String,
        pathPass: String,
        liveExt: String,
        serverZone: String?,
    ): List<Channel> {
        val catNames = categoryNames(catsUrl)
        // A timeout or HTTP error is a real failure: let it reach the caller
        // instead of showing an empty panel as "no channels".
        val liveJson = Net.get(streamsUrl, timeoutMs = 60_000)
        val liveArray = JSONArray(liveJson)
        val live = ArrayList<Channel>(liveArray.length().coerceAtMost(4096))
        val seenIds = HashSet<String>(liveArray.length().coerceAtMost(4096))
        for (i in 0 until liveArray.length()) {
            val obj = liveArray.optJSONObject(i) ?: continue
            val streamId = obj.strOrNull("stream_id") ?: continue
            val id = "x:$streamId"
            if (!seenIds.add(id)) continue
            val group = catNames[obj.str("category_id")]?.ifBlank { null } ?: "Live"
            val archiveDays = if (obj.str("tv_archive") == "1") {
                obj.str("tv_archive_duration").toIntOrNull()?.coerceIn(1, 14) ?: 1
            } else 0
            live.add(
                Channel(
                    id = id,
                    name = obj.str("name").ifBlank { "Channel $streamId" },
                    url = "$base/live/$pathUser/$pathPass/$streamId.$liveExt",
                    logo = obj.strOrNull("stream_icon"),
                    group = group,
                    epgId = obj.strOrNull("epg_channel_id"),
                    headers = mapOf("User-Agent" to PLAYER_UA),
                    archiveDays = archiveDays,
                    catchupTemplate = if (archiveDays > 0) {
                        "$base/timeshift/$pathUser/$pathPass/{minutes}/{start}/$streamId.ts"
                    } else null,
                    catchupZone = if (archiveDays > 0) serverZone else null,
                )
            )
        }
        return live
    }

    private suspend fun loadXtreamVod(
        streamsUrl: String,
        catsUrl: String,
        base: String,
        pathUser: String,
        pathPass: String,
    ): List<Channel> {
        val vodCatNames = attempt { categoryNames(catsUrl) }.getOrDefault(emptyMap())
        // Movies are optional: a failed fetch leaves the live list working.
        val vodJson = attempt { Net.get(streamsUrl, timeoutMs = 60_000) }.getOrNull() ?: return emptyList()
        val vodArray = attempt { JSONArray(vodJson) }.getOrNull() ?: return emptyList()
        val movies = ArrayList<Channel>(vodArray.length().coerceAtMost(2048))
        val seenIds = HashSet<String>(vodArray.length().coerceAtMost(2048))
        for (i in 0 until vodArray.length()) {
            val obj = vodArray.optJSONObject(i) ?: continue
            val streamId = obj.strOrNull("stream_id") ?: continue
            val id = "xv:$streamId"
            if (!seenIds.add(id)) continue
            val ext = obj.strOrNull("container_extension") ?: "mp4"
            val group = vodCatNames[obj.str("category_id")]?.ifBlank { null } ?: "Cinema"
            movies.add(
                Channel(
                    id = id,
                    name = obj.str("name").ifBlank { "Title $streamId" },
                    url = "$base/movie/$pathUser/$pathPass/$streamId.$ext",
                    logo = obj.strOrNull("stream_icon"),
                    group = group,
                    kind = Channel.Kind.MOVIE,
                    headers = mapOf("User-Agent" to PLAYER_UA),
                    rating = obj.strOrNull("rating")?.takeIf { it != "0" },
                    added = obj.str("added").toLongOrNull() ?: 0L,
                )
            )
        }
        return movies
    }

    private suspend fun loadXtreamSeries(streamsUrl: String, catsUrl: String): List<SeriesShow> {
        val seriesCats = attempt { categoryNames(catsUrl) }.getOrDefault(emptyMap())
        // Series are optional too: a failed fetch leaves the live list working.
        val raw = attempt { Net.get(streamsUrl, timeoutMs = 60_000) }.getOrNull()
        return OnDemandRepository.parseSeriesList(raw, seriesCats).distinctBy { it.id }
    }

    private suspend fun categoryNames(url: String): Map<String, String> {
        val json = attempt { Net.get(url) }.getOrNull() ?: return emptyMap()
        val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyMap()
        val names = HashMap<String, String>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.strOrNull("category_id") ?: continue
            val name = obj.strOrNull("category_name") ?: continue
            names[id] = name
        }
        return names
    }

    internal fun normalizeHost(raw: String): String {
        var host = raw.trim().trimEnd('/')
        if (!host.startsWith("http://", true) && !host.startsWith("https://", true)) host = "http://$host"
        return host
    }

    internal data class LiveResult(
        val channels: List<Channel>,
        val groups: List<String>,
        val hiddenChannels: Int,
        val unresolvedChannels: Int,
    )

    internal fun finalizeLive(live: List<Channel>): LiveResult {
        val english = ChannelHygiene.englishMarket(ChannelHygiene.realChannels(live))
        val tidy = ChannelHygiene.tidy(english)
        val unresolved = english.count { !ChannelHygiene.hasMarket(it) }
        val normalized = normalizeGroups(tidy)
        return LiveResult(
            channels = normalized,
            groups = normalized.map { it.group }.distinct().ifEmpty { listOf("Live") },
            hiddenChannels = live.size - english.size,
            unresolvedChannels = unresolved,
        )
    }

    internal fun normalizeGroups(channels: List<Channel>): List<Channel> {
        if (channels.isEmpty()) return channels
        // Memoize by raw group name: 200k channels typically span only a few hundred groups.
        val cache = HashMap<String, String>(256)
        return channels.map { ch ->
            val display = cache.getOrPut(ch.group) { GroupName.parse(ch.group).display }
            if (display == ch.group) ch else ch.copy(group = display)
        }
    }
}
