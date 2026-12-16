package com.aussie.tv.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * The on-demand side of an IPTV line, the way IPTV Smarters Expert lays it out:
 * movies and series from the provider, each series one card that opens onto its
 * seasons and episodes, plus favourites, recently watched and resume.
 */
data class SeriesShow(
    /**
     * "xs:<series_id>" for Xtream, "ms:<group>|<name>" for an M3U playlist,
     * "ss:<category>|<id>" for a Stalker portal.
     */
    val id: String,
    val name: String,
    val cover: String?,
    val group: String,
    val plot: String = "",
    val genre: String = "",
    val cast: String = "",
    val rating: String? = null,
    val year: String = "",
    val backdrop: String? = null,
    val added: Long = 0L,
    /** Filled for M3U shows; Xtream episodes come from get_series_info on open. */
    val episodes: List<SeriesEpisode> = emptyList(),
) {
    val seriesId: String? get() = id.removePrefix("xs:").takeIf { id.startsWith("xs:") }
}

data class SeriesEpisode(
    /** Stable key for resume: "xe:<episode id>" or the playlist URL. */
    val key: String,
    val season: Int,
    val episode: Int,
    val title: String,
    val url: String,
    val image: String? = null,
    val plot: String = "",
    val durationSec: Long = 0L,
    val headers: Map<String, String> = emptyMap(),
) {
    val label: String get() = "S${season}E$episode"
}

data class SeriesDetail(
    val show: SeriesShow,
    /** Season number to its episodes, in order. */
    val seasons: Map<Int, List<SeriesEpisode>>,
    val director: String = "",
    val trailer: String? = null,
) {
    val allEpisodes: List<SeriesEpisode> get() = seasons.values.flatten()
}

data class MovieDetail(
    val plot: String = "",
    val genre: String = "",
    val cast: String = "",
    val director: String = "",
    val rating: String? = null,
    val year: String = "",
    val durationSec: Long = 0L,
    val poster: String? = null,
    val backdrop: String? = null,
    val trailer: String? = null,
    val tmdbId: Int? = null,
)

object OnDemandRepository {

    private data class Cached<T>(val atMs: Long, val value: T)
    private const val DETAIL_TTL_MS = 30L * 60L * 1000L

    private val seriesCache = ConcurrentHashMap<String, Cached<SeriesDetail>>()
    private val seriesLocks = ConcurrentHashMap<String, Mutex>()
    private val movieCache = ConcurrentHashMap<String, Cached<MovieDetail>>()
    private val movieLocks = ConcurrentHashMap<String, Mutex>()

    fun invalidateCaches() {
        seriesCache.clear()
        movieCache.clear()
    }

    private fun <T> fresh(map: ConcurrentHashMap<String, Cached<T>>, key: String): T? {
        val entry = map[key] ?: return null
        if (System.currentTimeMillis() - entry.atMs > DETAIL_TTL_MS) {
            map.remove(key)
            return null
        }
        return entry.value
    }

    private fun providerScope(prefs: Prefs): String =
        "${prefs.stalkerUrl.trim()}|${prefs.xtreamHost.trim()}|${prefs.xtreamUser.trim()}|${prefs.m3uUrl.trim()}"

    private fun <V> putBounded(map: ConcurrentHashMap<String, Cached<V>>, key: String, value: V, max: Int = 120) {
        map[key] = Cached(System.currentTimeMillis(), value)
        val excess = map.size - max
        if (excess > 0) {
            // The just-inserted key is never a victim, so equal timestamps (a burst
            // in the same millisecond) cannot leave the map above its bound.
            map.entries
                .sortedBy { it.value.atMs }
                .filter { it.key != key }
                .take(excess)
                .forEach { map.remove(it.key) }
        }
    }

    private fun base(prefs: Prefs): String {
        var host = prefs.xtreamHost.trim().trimEnd('/')
        if (!host.startsWith("http://", ignoreCase = true) && !host.startsWith("https://", ignoreCase = true)) {
            host = "http://$host"
        }
        return host
    }

    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
    private fun pathEnc(value: String) = enc(value).replace("+", "%20")

    private fun api(prefs: Prefs, action: String, extra: String): String =
        "${base(prefs)}/player_api.php?username=${enc(prefs.xtreamUser)}&password=${enc(prefs.xtreamPass)}" +
            "&action=$action&$extra"

    private val headers = mapOf("User-Agent" to IptvRepository.PLAYER_UA)

    // ------------------------------------------------------- list parsing

    /** get_series + get_series_categories, already downloaded. */
    fun parseSeriesList(json: String?, categories: Map<String, String>): List<SeriesShow> {
        val array = runCatching { JSONArray(json ?: return emptyList()) }.getOrNull() ?: return emptyList()
        val out = ArrayList<SeriesShow>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.str("series_id")
            if (id.isBlank()) continue
            out += SeriesShow(
                id = "xs:$id",
                name = obj.str("name").ifBlank { "Series $id" }.trim(),
                cover = obj.clean("cover"),
                group = categories[obj.str("category_id")]?.ifBlank { null } ?: "Series",
                plot = obj.clean("plot").orEmpty(),
                genre = obj.clean("genre").orEmpty(),
                cast = obj.clean("cast").orEmpty(),
                rating = obj.clean("rating")?.takeIf { it != "0" },
                year = yearOf(obj.clean("releaseDate") ?: obj.clean("release_date") ?: obj.clean("year")),
                backdrop = firstImage(obj.opt("backdrop_path")),
                added = obj.str("last_modified").toLongOrNull() ?: 0L,
            )
        }
        return out
    }

    private val EPISODE = Regex("""(?i)\bS(\d{1,2})\s*[._ -]?\s*E(\d{1,3})\b|\b(\d{1,2})x(\d{1,3})\b""")

    /**
     * An M3U playlist lists every episode as its own entry. Entries named
     * "Show S01E02" become one show per name and group, like Expert's series cards.
     */
    fun splitM3uSeries(movies: List<Channel>): Pair<List<Channel>, List<SeriesShow>> {
        val films = ArrayList<Channel>(movies.size)
        val shows = LinkedHashMap<Pair<String, String>, MutableList<Pair<Channel, SeriesEpisode>>>()
        for (item in movies) {
            val match = EPISODE.find(item.name)
            if (match == null) {
                films += item
                continue
            }
            val season = (match.groupValues[1].ifBlank { match.groupValues[3] }).toIntOrNull() ?: 1
            val number = (match.groupValues[2].ifBlank { match.groupValues[4] }).toIntOrNull() ?: 1
            val show = item.name.substring(0, match.range.first).trim().trimEnd('-', '_', '.', ':', '|').trim()
                .ifBlank { item.group }
            val rest = item.name.substring(match.range.last + 1).trim().trimStart('-', '_', '.', ':', '|').trim()
            val episode = SeriesEpisode(
                key = item.url,
                season = season,
                episode = number,
                title = rest.ifBlank { "Episode $number" },
                url = item.url,
                image = item.logo,
                headers = item.headers,
            )
            shows.getOrPut(item.group to show) { ArrayList() } += item to episode
        }
        val series = shows.map { (key, list) ->
            val (group, showName) = key
            SeriesShow(
                id = "ms:${group}|$showName",
                name = showName,
                cover = list.firstNotNullOfOrNull { it.first.logo },
                group = group,
                episodes = list.map { it.second }
                    .distinctBy { it.season to it.episode }
                    .sortedWith(compareBy({ it.season }, { it.episode })),
            )
        }
        return films to series
    }

    // ------------------------------------------------------- detail calls

    suspend fun seriesDetail(prefs: Prefs, show: SeriesShow): SeriesDetail {
        val cacheKey = "${providerScope(prefs)}|${show.id}"
        fresh(seriesCache, cacheKey)?.let { return it }
        return seriesLocks.getOrPut(cacheKey) { Mutex() }.withLock {
            fresh(seriesCache, cacheKey)?.let { return@withLock it }
            val loaded = withContext(Dispatchers.IO) {
                // A portal show asks the portal for its seasons when its card opens.
                if (show.id.startsWith(Stalker.SERIES)) return@withContext Stalker.seriesDetail(prefs, show)
                val id = show.seriesId
                if (id == null || prefs.xtreamHost.isBlank()) {
                    return@withContext SeriesDetail(show, show.episodes.groupBy { it.season }.toSortedMap())
                }
                val root = JSONObject(Net.get(api(prefs, "get_series_info", "series_id=$id"), headers, 30_000))
                val info = root.optJSONObject("info")
                val base = base(prefs)
                val user = pathEnc(prefs.xtreamUser)
                val pass = pathEnc(prefs.xtreamPass)
                val episodes = ArrayList<SeriesEpisode>()
                fun readEpisode(obj: JSONObject, seasonHint: Int) {
                    val episodeId = obj.strOrNull("id") ?: return
                    val ext = obj.strOrNull("container_extension") ?: "mp4"
                    val epInfo = obj.optJSONObject("info")
                    val season = obj.str("season").toIntOrNull() ?: seasonHint
                    val number = obj.str("episode_num").toIntOrNull() ?: (episodes.count { it.season == season } + 1)
                    episodes += SeriesEpisode(
                        key = "xe:$episodeId",
                        season = season,
                        episode = number,
                        title = cleanEpisodeTitle(obj.str("title"), show.name).ifBlank { "Episode $number" },
                        url = "$base/series/$user/$pass/$episodeId.$ext",
                        image = epInfo?.clean("movie_image") ?: epInfo?.clean("cover_big"),
                        plot = epInfo?.clean("plot").orEmpty(),
                        durationSec = epInfo?.str("duration_secs")?.toLongOrNull()
                            ?: parseClock(epInfo?.clean("duration")),
                        headers = headers,
                    )
                }
                // Panels send episodes as {"1":[...],"2":[...]} or, on some builds, as an array of arrays.
                when (val raw = root.opt("episodes")) {
                    is JSONObject -> raw.keys().forEach { key ->
                        val list = raw.optJSONArray(key) ?: return@forEach
                        for (i in 0 until list.length()) list.optJSONObject(i)?.let { readEpisode(it, key.toIntOrNull() ?: 1) }
                    }
                    is JSONArray -> for (s in 0 until raw.length()) {
                        val list = raw.optJSONArray(s)
                        if (list != null) {
                            for (i in 0 until list.length()) list.optJSONObject(i)?.let { readEpisode(it, s + 1) }
                        } else {
                            raw.optJSONObject(s)?.let { readEpisode(it, 1) }
                        }
                    }
                }
                val enriched = if (info == null) show else show.copy(
                    cover = show.cover ?: info.clean("cover"),
                    plot = info.clean("plot") ?: show.plot,
                    genre = info.clean("genre") ?: show.genre,
                    cast = info.clean("cast") ?: show.cast,
                    rating = info.clean("rating")?.takeIf { it != "0" } ?: show.rating,
                    year = yearOf(info.clean("releaseDate") ?: info.clean("release_date")).ifBlank { show.year },
                    backdrop = firstImage(info.opt("backdrop_path")) ?: show.backdrop,
                )
                SeriesDetail(
                    show = enriched,
                    seasons = episodes
                        .distinctBy { it.key }
                        .sortedWith(compareBy({ it.season }, { it.episode }))
                        .groupBy { it.season }
                        .toSortedMap(),
                    director = info?.clean("director").orEmpty(),
                    trailer = info?.clean("youtube_trailer"),
                )
            }
            putBounded(seriesCache, cacheKey, loaded)
            loaded
        }
    }

    suspend fun movieDetail(prefs: Prefs, movie: Channel): MovieDetail? {
        val cacheKey = "${providerScope(prefs)}|${movie.id}"
        fresh(movieCache, cacheKey)?.let { return it }
        val id = movie.id.removePrefix("xv:").takeIf { movie.id.startsWith("xv:") } ?: return null
        if (prefs.xtreamHost.isBlank()) return null
        return movieLocks.getOrPut(cacheKey) { Mutex() }.withLock {
            fresh(movieCache, cacheKey)?.let { return@withLock it }
            val loaded = withContext(Dispatchers.IO) {
                val root = JSONObject(Net.get(api(prefs, "get_vod_info", "vod_id=$id"), headers, 20_000))
                // A panel with no details sends `info: []`; some put the facts in movie_data.
                val info = root.optJSONObject("info") ?: root.optJSONObject("movie_data") ?: return@withContext null
                MovieDetail(
                    plot = info.clean("plot") ?: info.clean("description").orEmpty(),
                    genre = info.clean("genre").orEmpty(),
                    cast = info.clean("cast") ?: info.clean("actors").orEmpty(),
                    director = info.clean("director").orEmpty(),
                    rating = info.clean("rating")?.takeIf { it != "0" },
                    year = yearOf(
                        info.clean("releaseDate") ?: info.clean("releasedate") ?: info.clean("release_date") ?: info.clean("year"),
                    ),
                    durationSec = info.str("duration_secs").toLongOrNull() ?: parseClock(info.clean("duration")),
                    poster = info.clean("movie_image") ?: info.clean("cover_big"),
                    backdrop = firstImage(info.opt("backdrop_path")),
                    trailer = info.clean("youtube_trailer"),
                    // Panels spell the TMDB id two ways.
                    tmdbId = (info.str("tmdb_id").ifBlank { info.str("tmdb") }).toIntOrNull(),
                )
            }
            if (loaded != null) putBounded(movieCache, cacheKey, loaded)
            loaded
        }
    }

    // ------------------------------------------------------------ helpers

    private fun JSONObject.clean(key: String): String? =
        optString(key).trim().takeIf { it.isNotBlank() && it != "null" && it != "[]" }

    private fun firstImage(raw: Any?): String? = when (raw) {
        is JSONArray -> (0 until raw.length()).map { raw.optString(it).trim() }.firstOrNull { it.startsWith("http") }
        is String -> raw.trim().takeIf { it.startsWith("http") }
        else -> null
    }

    private val YEAR_RE = Regex("""\b(19|20)\d{2}\b""")

    private fun yearOf(raw: String?): String =
        raw?.let { YEAR_RE.find(it)?.value }.orEmpty()

    /** "01:42:10", "01:42:10.500", "42:10" or "95" (minutes) to seconds. */
    internal fun parseClock(raw: String?): Long {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return 0L
        if (':' !in text) {
            return text.substringBefore('.').toLongOrNull()?.let { it * 60L } ?: 0L
        }
        val parts = text.split(':').mapNotNull { it.trim().substringBefore('.').toLongOrNull() }
        // Two parts are ambiguous: "1:35" is a 95-minute film, "42:10" a 42-minute episode.
        if (parts.size == 2) {
            return if (parts[0] <= 5) parts[0] * 3600L + parts[1] * 60L else parts[0] * 60L + parts[1]
        }
        return parts.fold(0L) { total, part -> total * 60 + part }
    }

    /** Panels often repeat "Show - S01E02 - " in front of the real episode title. */
    private fun cleanEpisodeTitle(raw: String, show: String): String {
        var title = raw.trim()
        if (title.startsWith(show, ignoreCase = true)) title = title.substring(show.length)
        title = title.replace(EPISODE, " ").trim().trim('-', '_', '.', ':', '|', ' ')
        return title
    }
}

/**
 * Favourites and recently watched for every on-demand source: provider movies,
 * provider series and the Debrid library. Progress itself lives in PlaybackStore.
 */
class OnDemandStore(context: Context) {

    private val prefs = context.getSharedPreferences("aussie_ondemand", Context.MODE_PRIVATE)

    /** Shared across instances so Home and On Demand both refresh on any change. */
    val version: Int get() = sharedVersion

    data class Recent(
        /** Title id: channel id, "xs:..."/"ms:..." series id or "db:<debrid key>". */
        val id: String,
        val at: Long,
        /** Progress key of the last thing played under this title. */
        val playKey: String? = null,
        /** "S2E4 - Title" for series. */
        val note: String? = null,
    )

    fun isFavourite(id: String): Boolean = id in favourites()

    fun favourites(): Set<String> = prefs.getStringSet("fav", emptySet()).orEmpty().toSet()

    fun toggleFavourite(id: String): Boolean {
        val now = favourites().toMutableSet()
        val added = if (!now.remove(id)) now.add(id) else false
        prefs.edit().putStringSet("fav", now).apply()
        sharedVersion++
        return added
    }

    fun recents(): List<Recent> {
        val raw = prefs.getString("recent", "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                Recent(
                    id = o.optString("id"),
                    at = o.optLong("at"),
                    playKey = o.optString("key").ifBlank { null },
                    note = o.optString("note").ifBlank { null },
                )
            }
        }.getOrDefault(emptyList())
    }

    fun recent(id: String): Recent? = recents().firstOrNull { it.id == id }

    fun touch(id: String, playKey: String? = null, note: String? = null) {
        val list = listOf(Recent(id, System.currentTimeMillis(), playKey, note)) +
            recents().filter { it.id != id }
        val array = JSONArray()
        list.take(MAX_RECENTS).forEach { r ->
            array.put(
                JSONObject().put("id", r.id).put("at", r.at)
                    .put("key", r.playKey.orEmpty()).put("note", r.note.orEmpty())
            )
        }
        prefs.edit().putString("recent", array.toString()).apply()
        sharedVersion++
    }

    fun forget(id: String) {
        val array = JSONArray()
        recents().filter { it.id != id }.forEach { r ->
            array.put(
                JSONObject().put("id", r.id).put("at", r.at)
                    .put("key", r.playKey.orEmpty()).put("note", r.note.orEmpty())
            )
        }
        prefs.edit().putString("recent", array.toString()).apply()
        sharedVersion++
    }

    /** Title and poster saved with a favourite or recent, so rows draw without a fetch. */
    fun saveCard(card: TmdbCard) {
        val o = JSONObject().put("id", card.id).put("type", card.type).put("title", card.title)
            .put("poster", card.poster.orEmpty()).put("backdrop", card.backdrop.orEmpty())
            .put("overview", card.overview).put("year", card.year).put("rating", card.rating)
            .put("imdb", card.imdbId.orEmpty())
        prefs.edit().putString("card:${card.key}", o.toString()).apply()
    }

    fun card(key: String): TmdbCard? {
        val raw = prefs.getString("card:$key", null) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            TmdbCard(
                id = o.optLong("id"),
                type = o.optString("type"),
                title = o.optString("title"),
                poster = o.optString("poster").ifBlank { null },
                backdrop = o.optString("backdrop").ifBlank { null },
                overview = o.optString("overview"),
                year = o.optString("year"),
                rating = o.optDouble("rating", 0.0),
                imdbId = o.optString("imdb").ifBlank { null },
            )
        }.getOrNull()
    }

    private companion object {
        const val MAX_RECENTS = 60
        var sharedVersion by mutableIntStateOf(0)
    }
}
