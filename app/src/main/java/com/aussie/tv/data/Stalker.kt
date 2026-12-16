package com.aussie.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Stalker (Ministra) portals: a portal address and the MAC address the
 * provider tied to the box. The portal gives a play address only when it is
 * asked ("create_link"), so a channel keeps its portal command in its URL
 * behind [MARK] and [resolve] swaps that for a real link at play time.
 *
 * This reads the live channels and the films. Series are left out: their
 * seasons and episodes need a second loader, and a portal that has them still
 * plays its live TV and films without it.
 */
object Stalker {

    /** A channel URL that still needs a create_link call. The command follows. */
    const val MARK = "stk:"

    /** A series id: "ss:<category id>|<series id>". The episodes load on open. */
    const val SERIES = "ss:"

    const val DEFAULT_MODEL = "MAG250"

    /** Box models a portal may insist on, commonest first. */
    val MODELS = listOf(
        "MAG250", "MAG254", "MAG270", "MAG322", "MAG324",
        "MAG349", "MAG351", "MAG420", "MAG424", "MAG520", "MAG524",
    )

    // Limits for initial VOD/series crawl so Live TV loads promptly on huge portals.
    private const val MAX_CATALOG_CATEGORIES = 24
    private const val MAX_ITEMS_PER_CATEGORY = 150
    private const val MAX_FILMS = 1500
    private const val MAX_SERIES = 1000

    /** A MAG box's own browser string; many portals refuse anything else. */
    private const val BOX_UA =
        "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) " +
            "MAG200 stbapp ver: 2 rev: 250 Safari/533.3"

    /** How long a handshake token is reused before a fresh one is asked for. */
    private const val SESSION_MS = 10 * 60_000L

    /** A portal answers itself in pages; this caps a runaway list. */
    private const val PAGE_CAP = 120

    private data class Session(val key: String, val endpoint: String, val token: String, val at: Long)

    private val lock = Mutex()
    private var session: Session? = null

    /** Set by the last answer, so a failure can say what went wrong. */
    @Volatile private var note: String = ""

    // ------------------------------------------------------------ addresses

    fun configured(prefs: Prefs): Boolean =
        prefs.stalkerUrl.isNotBlank() && prefs.stalkerMac.isNotBlank()

    /** The portal address with a scheme, so a bare host still works. */
    fun portal(raw: String): String = IptvRepository.normalizeHost(raw)

    /** A MAC in the usual form ("00:1A:79:AB:CD:EF"), or null when it is not one. */
    fun mac(raw: String): String? {
        val t = raw.trim().uppercase().replace('-', ':')
        val dense = t.filter { it in '0'..'9' || it in 'A'..'F' }
        if (dense.length != 12 || t.any { it !in '0'..'9' && it !in 'A'..'F' && it != ':' && it != ' ' }) return null
        return dense.chunked(2).joinToString(":")
    }

    fun model(raw: String): String =
        raw.trim().uppercase().takeIf { it in MODELS } ?: DEFAULT_MODEL

    /**
     * Where a portal's API may live. "/c" and "/c/index.html" are the box's web
     * page; the API sits beside them.
     */
    fun endpoints(portal: String): List<String> {
        val p = portal(portal)
        if (p.endsWith(".php", true)) return listOf(p)
        val base = Regex("""/c(/[^/]*)?$""", RegexOption.IGNORE_CASE).replace(p, "").trimEnd('/')
        val out = LinkedHashSet<String>()
        if (base.endsWith("/stalker_portal", true)) out.add("$base/server/load.php")
        out.add("$base/portal.php")
        out.add("$base/server/load.php")
        out.add("$base/stalker_portal/server/load.php")
        out.add("$base/c/portal.php")
        return out.toList()
    }

    /** A channel or film logo; a portal often sends only a file name. */
    fun logo(portal: String, raw: String?): String? {
        val l = raw?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", true) } ?: return null
        if (l.startsWith("http://", true) || l.startsWith("https://", true)) return l
        val base = Regex("""(/c(/[^/]*)?|/[^/]*\.php)$""", RegexOption.IGNORE_CASE)
            .replace(portal(portal), "").trimEnd('/')
        if (l.startsWith("/")) return Regex("""^(https?://[^/]+)""").find(base)?.value.orEmpty() + l
        return "$base/misc/logos/320/$l"
    }

    // --------------------------------------------------------------- session

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun api(endpoint: String, type: String, action: String, extra: String = ""): String =
        "$endpoint?type=$type&action=$action$extra&JsHttpRequest=1-xml"

    private fun cleanHeaderValue(raw: String): String =
        raw.replace("\r", "").replace("\n", "").filter { it == '\t' || it in '\u0020'..'\u007E' }.trim()

    private fun headers(prefs: Prefs, token: String?): Map<String, String> {
        val mac = mac(prefs.stalkerMac).orEmpty()
        val out = linkedMapOf(
            "User-Agent" to BOX_UA,
            "X-User-Agent" to cleanHeaderValue("Model: ${model(prefs.stalkerModel)}; Link: WiFi"),
            "Accept" to "*/*",
            "Referer" to cleanHeaderValue(portal(prefs.stalkerUrl)),
            "Cookie" to cleanHeaderValue("mac=$mac; stb_lang=en; timezone=${java.util.TimeZone.getDefault().id}"),
        )
        if (!token.isNullOrBlank()) out["Authorization"] = "Bearer ${cleanHeaderValue(token)}"
        return out
    }

    private class BoxIds(val sn: String, val deviceId: String, val deviceId2: String, val signature: String)

    /**
     * The MAG box's identity, made from the MAC so it never changes. A real box
     * has a 13-character serial number and 64-character SHA-256 device ids and
     * signature; a portal that validates them refuses a short SHA-1.
     */
    private fun boxIds(mac: String): BoxIds {
        fun sha256(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.uppercase()
        val sn = sha256("serial:$mac").take(13)
        return BoxIds(sn, sha256(sn), sha256(sn), sha256(sn))
    }

    /**
     * The "js" part of a portal answer, or null. Portals wrap the payload in
     * {"js": ...}, and some put text in front of the JSON.
     */
    private fun payload(text: String): Any? {
        val brace = text.indexOf('{').takeIf { it >= 0 } ?: Int.MAX_VALUE
        val bracket = text.indexOf('[').takeIf { it >= 0 } ?: Int.MAX_VALUE
        val start = minOf(brace, bracket)
        if (start == Int.MAX_VALUE) return null
        val body = text.substring(start)
        val root = runCatching {
            if (body.startsWith("[")) JSONArray(body) as Any else JSONObject(body) as Any
        }.getOrNull() ?: return null
        return if (root is JSONObject && root.has("js")) root.opt("js") else root
    }

    private data class AskResult(
        val value: Any? = null,
        val error: String = "",
        val authFailed: Boolean = false,
    )

    private suspend fun ask(prefs: Prefs, url: String, token: String?): AskResult {
        val text = try {
            Net.get(url, headers(prefs, token), timeoutMs = 25_000)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (error: HttpStatusException) {
            // A portal that rejects an expired token with 401/403 needs a fresh sign-in.
            return AskResult(
                error = error.message.orEmpty().take(60).ifBlank { "HTTP ${error.code}" },
                authFailed = error.code == 401 || error.code == 403,
            )
        } catch (error: Exception) {
            return AskResult(error = error.message.orEmpty().take(60).ifBlank { "no connection" })
        }
        if (text.contains("Authorization failed", ignoreCase = true)) {
            return AskResult(error = "authorization failed", authFailed = true)
        }
        val out = payload(text)
        return if (out == null) AskResult(error = "not a portal answer") else AskResult(value = out)
    }

    /** Signs in under [lock] so concurrent callers share one handshake instead of racing. */
    private suspend fun login(prefs: Prefs, force: Boolean = false): Session? = lock.withLock {
        val key = portal(prefs.stalkerUrl) + "#" + mac(prefs.stalkerMac)
        val kept = session
        if (!force && kept != null && kept.key == key && System.currentTimeMillis() - kept.at < SESSION_MS) {
            return@withLock kept
        }
        var seen = ""
        for (endpoint in endpoints(prefs.stalkerUrl)) {
            val handshake = ask(prefs, api(endpoint, "stb", "handshake", "&token=&prehash=0"), null)
            val token = (handshake.value as? JSONObject)?.strOrNull("token")
            if (token == null) {
                seen = handshake.error
                // The portal is there but rate-limits: other paths only make it worse.
                if (seen.contains("429")) break
                continue
            }
            // Some portals unlock the lists only after the profile is read. Its
            // answer also says whether the box may play: status 0 is yes.
            val profile = ask(prefs, api(endpoint, "stb", "get_profile", profileExtra(prefs)), token)
            if (profile.authFailed) {
                seen = profile.error
                continue
            }
            val js = profile.value as? JSONObject
            if (js != null && js.has("status") && js.opt("status")?.toString()?.trim() != "0") {
                // 1 is a blocked account and 2 asks for a second sign-in step.
                seen = "account not allowed"
                continue
            }
            // A portal may hand back a fresh token with the profile: that one is live now.
            val live = js?.strOrNull("token")?.takeIf { it.isNotBlank() } ?: token
            val fresh = Session(key, endpoint, live, System.currentTimeMillis())
            session = fresh
            note = ""
            return@withLock fresh
        }
        note = seen
        null
    }

    private fun profileExtra(prefs: Prefs): String {
        val ids = boxIds(mac(prefs.stalkerMac).orEmpty())
        return buildString {
            append("&hd=1&ver=ImageDescription%3A%200.2.18-r14-pub-250%3B&num_banks=2")
            append("&sn=").append(ids.sn)
            append("&stb_type=").append(model(prefs.stalkerModel))
            append("&client_type=STB&image_version=218&video_out=hdmi")
            append("&device_id=").append(ids.deviceId)
            append("&device_id2=").append(ids.deviceId2)
            append("&signature=").append(ids.signature)
            append("&auth_second_step=0&hw_version=1.7-BD-00&not_valid_token=0&api_signature=262&prehash=0")
        }
    }

    /** A call that signs in again once if the portal dropped the token. */
    private suspend fun call(prefs: Prefs, type: String, action: String, extra: String = ""): Any? {
        var current = login(prefs) ?: return null
        var res = ask(prefs, api(current.endpoint, type, action, extra), current.token)
        if (res.authFailed) {
            current = login(prefs, force = true) ?: return null
            res = ask(prefs, api(current.endpoint, type, action, extra), current.token)
        }
        if (res.error.isNotEmpty()) note = res.error
        return res.value
    }

    // ---------------------------------------------------------------- listing

    private fun categoryMap(value: Any?, dropAll: Boolean = false): Map<String, String> {
        val array = value as? JSONArray ?: return emptyMap()
        val out = LinkedHashMap<String, String>(array.length())
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val id = o.opt("id")?.toString()?.trim().orEmpty()
            if (id.isEmpty() || id == "null") continue
            if (dropAll && id == "*") continue
            val name = o.str("title").ifBlank { o.str("name") }.trim()
            if (name.isNotEmpty()) out[id] = name
        }
        return out
    }

    /**
     * One page of an ordered list, plus how many entries the portal holds.
     * A portal that answers with nothing stops the caller.
     */
    private suspend fun page(
        prefs: Prefs,
        type: String,
        extra: String,
        number: Int,
    ): Pair<List<JSONObject>, Int> {
        val answer = call(prefs, type, "get_ordered_list", "$extra&p=$number") as? JSONObject
            ?: return emptyList<JSONObject>() to 0
        val data = answer.optJSONArray("data") ?: return emptyList<JSONObject>() to 0
        val rows = ArrayList<JSONObject>(data.length())
        for (i in 0 until data.length()) data.optJSONObject(i)?.let(rows::add)
        return rows to answer.optInt("total_items", 0)
    }

    suspend fun loadData(prefs: Prefs): IptvData = withContext(Dispatchers.IO) {
        if (!configured(prefs)) throw IllegalStateException("Add the portal address and the MAC address first.")
        if (login(prefs) == null) {
            throw IllegalStateException(
                "The portal did not accept this MAC address" +
                    (note.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "") + ".",
            )
        }

        val genres = categoryMap(call(prefs, "itv", "get_genres"))
        val live = ArrayList<Channel>(1024)
        val seenLive = HashSet<String>(1024)
        val all = call(prefs, "itv", "get_all_channels")
        val rows = (all as? JSONObject)?.optJSONArray("data") ?: (all as? JSONArray)
        if (rows != null && rows.length() > 0) {
            for (i in 0 until rows.length()) {
                val o = rows.optJSONObject(i) ?: continue
                channel(prefs, o, genres)?.takeIf { seenLive.add(it.id) }?.let(live::add)
            }
        } else {
            // Older portals have no single list: walk the ordered one instead.
            for (o in list(prefs, "itv", "&genre=*&force_ch_link_check=&fav=0&sortby=number")) {
                channel(prefs, o, genres)?.takeIf { seenLive.add(it.id) }?.let(live::add)
            }
        }

        val films = ArrayList<Channel>(512)
        val seenFilms = HashSet<String>(512)
        for ((id, name) in categoryMap(call(prefs, "vod", "get_categories"), dropAll = true).entries.take(MAX_CATALOG_CATEGORIES)) {
            if (films.size >= MAX_FILMS) break
            for (o in list(prefs, "vod", "&category=${enc(id)}&sortby=added", cap = MAX_ITEMS_PER_CATEGORY)) {
                film(prefs, o, name)?.takeIf { seenFilms.add(it.id) }?.let(films::add)
            }
        }

        val shows = ArrayList<SeriesShow>(256)
        val seenShows = HashSet<String>(256)
        for ((id, name) in categoryMap(call(prefs, "series", "get_categories"), dropAll = true).entries.take(MAX_CATALOG_CATEGORIES)) {
            if (shows.size >= MAX_SERIES) break
            for (o in list(prefs, "series", "&category=${enc(id)}&sortby=added", cap = MAX_ITEMS_PER_CATEGORY)) {
                show(prefs, o, id, name)?.takeIf { seenShows.add(it.id) }?.let(shows::add)
            }
        }

        if (live.isEmpty() && films.isEmpty() && shows.isEmpty()) {
            throw IllegalStateException("The portal sent no channels.")
        }

        val liveResult = IptvRepository.finalizeLive(live)
        val normFilms = IptvRepository.normalizeGroups(films)
        val normShows = shows.map { it.copy(group = GroupName.display(it.group)) }
        IptvData(
            channels = liveResult.channels,
            movies = normFilms,
            groups = liveResult.groups,
            movieGroups = normFilms.map { it.group }.distinct(),
            series = normShows,
            seriesGroups = normShows.map { it.group }.distinct(),
            sourceLabel = "Stalker - " + portal(prefs.stalkerUrl).substringAfter("://"),
            hiddenChannels = liveResult.hiddenChannels,
            unresolvedChannels = liveResult.unresolvedChannels,
            maxConnections = 0,
        )
    }

    private fun field(o: JSONObject, vararg keys: String): String {
        for (key in keys) {
            val value = o.opt(key)?.toString()?.trim().orEmpty()
            if (value.isNotEmpty() && value != "null") return value
        }
        return ""
    }

    private fun channel(prefs: Prefs, o: JSONObject, genres: Map<String, String>): Channel? {
        val id = field(o, "id")
        val name = field(o, "name", "title")
        val cmd = field(o, "cmd")
        if (id.isEmpty() || name.isEmpty() || cmd.isEmpty()) return null
        // With neither temporary links nor a load balancer the command is the
        // address itself: the portal answers "nothing_to_play" when it is asked
        // for a link, so the mark says to use it as it is.
        val direct = field(o, "use_http_tmp_link") == "0" && field(o, "use_load_balancing") == "0"
        return Channel(
            id = "s:$id",
            name = name,
            // The command is not a link yet: AppState resolves it before playing.
            url = MARK + (if (direct) "direct=1;" else "") + cmd,
            logo = logo(prefs.stalkerUrl, field(o, "logo", "tv_logo", "logo_url").takeIf { it.isNotEmpty() }),
            group = genres[field(o, "tv_genre_id")] ?: "Live",
            headers = headers(prefs, null),
            // Archive playback needs a start and an end, which a channel
            // template cannot carry: a portal channel plays live only.
        )
    }

    private fun film(prefs: Prefs, o: JSONObject, group: String): Channel? {
        val id = field(o, "id")
        val name = field(o, "name", "o_name", "title")
        if (id.isEmpty() || name.isEmpty()) return null
        // Most portals send a command for a film only through its first file.
        var cmd = field(o, "cmd")
        if (cmd.isEmpty()) {
            val files = o.optJSONArray("series")
            if (files != null) {
                for (i in 0 until files.length()) {
                    val file = files.optJSONObject(i) ?: continue
                    cmd = field(file, "cmd")
                    if (cmd.isNotEmpty()) break
                }
            }
        }
        if (cmd.isEmpty()) cmd = "/media/$id.mpg"
        return Channel(
            id = "sv:$id",
            name = name,
            url = markUrl("vod", cmd),
            logo = logo(prefs.stalkerUrl, field(o, "screenshot_uri", "cover", "pic").takeIf { it.isNotEmpty() }),
            group = group.ifBlank { "Cinema" },
            kind = Channel.Kind.MOVIE,
            headers = headers(prefs, null),
            rating = field(o, "rating_imdb", "rating_kinopoisk")
                .takeIf { it.isNotBlank() && it != "0" && it != "0.0" },
            added = field(o, "added").toLongOrNull() ?: 0L,
        )
    }

    private fun show(prefs: Prefs, o: JSONObject, categoryId: String, categoryName: String): SeriesShow? {
        val id = field(o, "id")
        val name = field(o, "name", "o_name")
        if (id.isEmpty() || name.isEmpty()) return null
        return SeriesShow(
            id = SERIES + categoryId + "|" + id,
            name = name,
            cover = logo(prefs.stalkerUrl, field(o, "screenshot_uri", "cover", "pic").takeIf { it.isNotEmpty() }),
            group = categoryName.ifBlank { "Series" },
            plot = field(o, "description", "plot"),
            genre = field(o, "genres_str", "genre"),
            cast = field(o, "cast", "actors"),
            rating = field(o, "rating_imdb", "rating_kinopoisk")
                .takeIf { it.isNotBlank() && it != "0" && it != "0.0" },
            year = field(o, "year", "releaseDate").take(4),
            added = field(o, "added").toLongOrNull() ?: 0L,
        )
    }

    /** Every page of one ordered list, up to [cap] entries. */
    private suspend fun list(prefs: Prefs, type: String, extra: String, cap: Int = 800): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        var number = 1
        while (number <= PAGE_CAP && out.size < cap) {
            val (items, total) = page(prefs, type, extra, number)
            if (items.isEmpty()) break
            out += items
            if (total in 1..out.size) break
            number++
        }
        return out
    }

    /**
     * The seasons and episodes of one show, read when its card opens, the way
     * an Xtream show is. Portals hand out a season's episodes only on a second
     * call, so a row without a command is read as a season.
     */
    suspend fun seriesDetail(prefs: Prefs, show: SeriesShow): SeriesDetail = withContext(Dispatchers.IO) {
        val head = show.id.removePrefix(SERIES)
        val category = head.substringBefore('|', "")
        val id = head.substringAfter('|', head)
        val query = "&movie_id=${enc(id)}&category=${enc(category)}&fav=0&sortby=added&hd=0&not_ended=0"
        // Most portals file shows under "series"; some file them in the video club.
        var type = "series"
        var rows = list(prefs, type, "$query&season_id=0&episode_id=0")
        if (rows.isEmpty()) {
            type = "vod"
            rows = list(prefs, type, "$query&season_id=0&episode_id=0")
        }

        val found = ArrayList<SeriesEpisode>()
        fun add(season: Int, number: Int, cmd: String, title: String, seriesParam: Int? = null) {
            if (cmd.isEmpty()) return
            if (found.any { it.season == season && it.episode == number }) return
            found += SeriesEpisode(
                key = "se:$id:$season" + "x" + number,
                season = season,
                episode = number,
                title = title.ifBlank { "Episode $number" },
                url = markUrl("vod", cmd, seriesParam),
                headers = headers(prefs, null),
            )
        }

        /** true when the row is an episode, or a season whose one command covers them all. */
        fun read(o: JSONObject, seasonHint: Int): Boolean {
            val cmd = field(o, "cmd")
            val season = field(o, "season_number", "season").toIntOrNull() ?: seasonHint
            // One command with a list of numbers covers that whole season.
            val numbers = o.optJSONArray("series")
            if (cmd.isNotEmpty() && numbers != null && numbers.length() > 0) {
                for (i in 0 until numbers.length()) {
                    val n = numbers.opt(i)?.toString()?.toIntOrNull() ?: continue
                    add(season, n, cmd, "", seriesParam = n)
                }
                return true
            }
            if (cmd.isNotEmpty()) {
                val n = field(o, "episode_number", "series_number", "episode").toIntOrNull()
                    ?: (found.count { it.season == season } + 1)
                add(season, n, cmd, field(o, "name", "title"))
                return true
            }
            return false
        }

        var index = 0
        for (o in rows) {
            index++
            val season = field(o, "season_number", "season").toIntOrNull() ?: index
            if (read(o, season)) continue
            val seasonId = field(o, "id")
            if (seasonId.isEmpty()) continue
            for (episode in list(prefs, type, "$query&season_id=${enc(seasonId)}&episode_id=0")) {
                read(episode, season)
            }
        }

        SeriesDetail(
            show = show,
            seasons = found
                .sortedWith(compareBy({ it.season }, { it.episode }))
                .groupBy { it.season }
                .toSortedMap(),
        )
    }

    private fun markUrl(type: String, cmd: String, seriesNum: Int? = null): String =
        if (seriesNum != null) "${MARK}type=$type;ep=$seriesNum;$cmd"
        else "${MARK}type=$type;$cmd"

    // -------------------------------------------------------------- playback

    /** The playable address behind a [MARK] URL, or null when the portal refuses. */
    suspend fun resolve(prefs: Prefs, marked: String): String? = withContext(Dispatchers.IO) {
        var raw = marked.removePrefix(MARK).trim()
        if (raw.isEmpty()) return@withContext null
        // A channel that carries its own address needs no link from the portal,
        // which would answer "nothing_to_play" if it were asked.
        if (raw.startsWith("direct=1;")) {
            raw = raw.removePrefix("direct=1;")
            address(raw)?.let { return@withContext it }
        }
        var explicitType: String? = null
        var seriesParam = ""
        if (raw.startsWith("type=")) {
            explicitType = raw.substringAfter("type=").substringBefore(';')
            raw = raw.substringAfter(';', "")
            if (raw.startsWith("ep=")) {
                seriesParam = raw.substringAfter("ep=").substringBefore(';')
                raw = raw.substringAfter(';', "")
            }
        }
        val cmd = raw.trim()
        if (cmd.isEmpty()) return@withContext null
        val type = explicitType ?: if (cmd.contains("/media/")) "vod" else "itv"
        val links = listOf(
            // As a MAG box asks it.
            "&cmd=${enc(cmd)}&series=${enc(seriesParam)}&forced_storage=undefined&disable_ad=0&download=0",
            // Portals that only take the command itself (with episode number if any).
            if (seriesParam.isNotEmpty()) "&cmd=${enc(cmd)}&series=${enc(seriesParam)}" else "&cmd=${enc(cmd)}",
        )
        for (extra in links) {
            // Go through call() so an expired or rejected cached token automatically re-authenticates.
            val answer = call(prefs, type, "create_link", extra) ?: continue
            val fields = answer as? JSONObject ?: continue
            val error = fields.str("error").trim()
            if (error.isNotEmpty() && error != "0" && !error.equals("false", true)) continue
            for (key in listOf("cmd", "url")) {
                address(fields.str(key))?.let { return@withContext it }
            }
        }
        // The portal gave no link: the command may still name a real address. One
        // on the portal's own loopback is only an internal command, not a stream.
        address(cmd)?.takeIf { !it.contains("//localhost", true) && !it.contains("//127.", true) }
            ?.let { return@withContext it }
        null
    }

    /** "ffmpeg http://..." and "auto http://..." carry the address after the verb. */
    private fun address(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty() || text.equals("null", true)) return null
        val at = listOf(text.indexOf("http://"), text.indexOf("https://")).filter { it >= 0 }.minOrNull()
            ?: return null
        return text.substring(at).substringBefore(' ').takeIf { it.length > 10 }
    }
}
