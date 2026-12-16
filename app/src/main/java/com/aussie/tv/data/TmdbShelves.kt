package com.aussie.tv.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** One TMDB title as a poster card. English-language titles only. */
data class TmdbCard(
    val id: Long,
    /** "movie" or "tv". */
    val type: String,
    val title: String,
    val poster: String?,
    val backdrop: String?,
    val overview: String,
    val year: String,
    val rating: Double,
    /** Known when the card came from Cinemeta; TMDB cards look it up in full(). */
    val imdbId: String? = null,
) {
    /** Store id for favourites and recents. */
    val key: String get() = "tm:$type:$id"
    val ratingLabel: String? get() = rating.takeIf { it > 0 }?.let { String.format(java.util.Locale.US, "%.1f", it) }
}

/** A cast member on a title, with the id needed to open their own page. */
data class PersonRef(
    val id: Long,
    val name: String,
    val character: String = "",
    val profile: String? = null,
    val order: Int = 0,
)

/** Observable TMDB status for UI (no Compose runtime dependency in the data layer). */
data class TmdbStatus(
    val rejectedKey: String? = null,
    val lastError: String? = null,
    /** When the last failure was noted, and when a page last reached the screen (network or cache). */
    val lastErrorAt: Long = 0L,
    val lastOkAt: Long = 0L,
) {
    /** True while a failure is the latest word. Rows that load afterwards clear it (M40). */
    val errorIsCurrent: Boolean get() = lastError != null && (rejectedKey != null || lastErrorAt >= lastOkAt)
}

/**
 * A collection row: a TMDB list that pages 20 titles at a time. [cine] / [cineGenre] name the
 * keyless Cinemeta catalog used when TMDB has no working key; null means the row has no fallback.
 */
data class Shelf(
    val key: String,
    val title: String,
    val type: String,
    val path: String,
    val query: String = "",
    val cine: String? = null,
    val cineGenre: String? = null,
    /** Screen section (Top Picks, Holidays, Channels & Networks...). */
    val section: String = "",
    /** Keyless, maintained sources; when set the row is a ranked Collections pool. */
    val src: List<Src> = emptyList(),
    /** An MDBList official chart. When set the row is that chart, in rank order. */
    val mdblist: String? = null,
)

/** A named group of shelves shown together on the On Demand home. */
data class ShelfSection(
    val title: String,
    val shelves: List<Shelf>,
)

data class TmdbEpisode(
    val season: Int,
    val episode: Int,
    val name: String,
    val overview: String,
    val still: String?,
    val runtimeMin: Int,
    val airDate: String,
) {
    val label: String get() = "S${season}E$episode"
}

data class TmdbFull(
    val card: TmdbCard,
    val imdbId: String?,
    val genres: List<String>,
    val runtimeMin: Int,
    val cast: List<String>,
    /** The same cast with TMDB ids, so a name can open the actor's page. */
    val castPeople: List<PersonRef> = emptyList(),
    val director: List<String>,
    val trailer: String?,
    /** Season numbers, specials (0) left out. */
    val seasons: List<Int>,
    val logo: String?,
    /** Local maturity/age rating (e.g. PG-13, MA 15+, TV-MA). */
    val certification: String? = null,
) {
    /** The catalog form the Debrid pipeline already plays from. */
    fun toCatalog(): CatalogTitle = CatalogTitle(
        id = imdbId.orEmpty(),
        type = if (card.type == "tv") "series" else "movie",
        name = card.title,
        poster = card.poster,
        background = card.backdrop,
        description = card.overview,
        year = card.year,
        rating = card.ratingLabel,
        runtime = if (runtimeMin > 0) "$runtimeMin min" else "",
        genres = genres,
        cast = cast,
        director = director,
        awards = "",
        tmdbId = card.id.takeIf { it in 1..Int.MAX_VALUE }?.toInt(),
    )
}

/**
 * The On Demand collections: TMDB lists and genres, English original language
 * only, paged so every row and its "see all" grid go hundreds of titles deep.
 */
object TmdbShelves {

    private const val BASE = "https://api.themoviedb.org/3"
    private const val IMG = "https://image.tmdb.org/t/p"
    private fun englishOriginalFilter(): String = "&with_original_language=en&language=${MetadataRepository.tmdbLanguage()}"

    /** TMDB genre id, row title, Cinemeta genre (null: no keyless equivalent). */
    private val MOVIE_GENRES = listOf(
        Triple(28, "Action", "Action"), Triple(12, "Adventure", "Adventure"), Triple(16, "Animation", "Animation"),
        Triple(35, "Comedy", "Comedy"), Triple(80, "Crime", "Crime"), Triple(99, "Documentary", "Documentary"),
        Triple(18, "Drama", "Drama"), Triple(10751, "Family", "Family"), Triple(14, "Fantasy", "Fantasy"),
        Triple(36, "History", "History"), Triple(27, "Horror", "Horror"), Triple(9648, "Mystery", "Mystery"),
        Triple(10749, "Romance", "Romance"), Triple(878, "Sci-Fi", "Sci-Fi"), Triple(53, "Thriller", "Thriller"),
        Triple(10752, "War", "War"), Triple(37, "Western", "Western"),
    )

    private val TV_GENRES = listOf(
        Triple(10759, "Action & Adventure", "Action"), Triple(16, "Animation", "Animation"),
        Triple(35, "Comedy", "Comedy"), Triple(80, "Crime", "Crime"), Triple(99, "Documentary", "Documentary"),
        Triple(18, "Drama", "Drama"), Triple(10751, "Family", "Family"), Triple(10762, "Kids", null),
        Triple(9648, "Mystery", "Mystery"), Triple(10764, "Reality", "Reality-TV"),
        Triple(10765, "Sci-Fi & Fantasy", "Sci-Fi"), Triple(10768, "War & Politics", "War"),
        Triple(37, "Western", "Western"),
    )

    private val thisYear get() = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR).toString()

    fun shelves(type: String): List<Shelf> = Collections.shelves(type)

    /** Shelves grouped into named sections, in display order. */
    fun sections(type: String): List<ShelfSection> = Collections.sections(type)

    /**
     * The same sections with MDBList charts added when the viewer has a key for
     * them. They sit just under the shelf that feeds the featured title.
     */
    fun sections(type: String, prefs: Prefs): List<ShelfSection> {
        val base = sections(type)
        if (prefs.mdblistKey.isBlank() || base.isEmpty()) return base
        val charts = listOf("trending" to "Trending Now", "popular" to "Most Popular").map { (slug, title) ->
            Shelf(
                key = "mdblist:$slug:$type",
                title = "$title (MDBList)",
                type = type,
                path = "",
                section = Collections.TOP,
                mdblist = slug,
            )
        }
        val first = base.firstOrNull() ?: return base
        val top = first.shelves
        val mergedTop = ShelfSection(first.title, top.take(1) + charts + top.drop(1))
        return listOf(mergedTop) + base.drop(1)
    }

    /**
     * Flat shelves with MDBList charts added when configured. Kept for callers
     * that only need the list (e.g. Home's categories picker).
     */
    fun shelves(type: String, prefs: Prefs): List<Shelf> = sections(type, prefs).flatMap { it.shelves }

    private fun <V> lruCache(max: Int): MutableMap<String, V> = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, V>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>?): Boolean = size > max
        }
    )

    private val pages = lruCache<List<TmdbCard>>(240)
    private val pageLocks = ConcurrentHashMap<String, Mutex>()
    private val fullLocks = ConcurrentHashMap<String, Mutex>()
    private val seasonCache = lruCache<List<TmdbEpisode>>(160)
    private val seasonLocks = ConcurrentHashMap<String, Mutex>()

    @Volatile private var diskCache: CatalogCache? = null

    /** Enable offline-first disk cache (safe to call multiple times). */
    fun initCache(context: android.content.Context) {
        if (diskCache == null) diskCache = CatalogCache(context.applicationContext)
    }

    private val _status = MutableStateFlow(TmdbStatus())
    val status: StateFlow<TmdbStatus> = _status.asStateFlow()

    private fun clearStatus() {
        _status.update { TmdbStatus() }
    }

    private fun setError(message: String?) {
        _status.update {
            it.copy(
                lastError = message?.take(160),
                lastErrorAt = if (message == null) 0L else System.currentTimeMillis(),
            )
        }
    }

    /** A page reached the screen, from the network or from a cache: the rows are working (M40). */
    private fun noteOk() {
        val now = System.currentTimeMillis()
        _status.update { if (it.lastError == null && it.rejectedKey == null) it else it.copy(lastOkAt = now) }
    }

    /** Set when TMDB refuses the saved key (HTTP 401), so the screen can say so. */
    val rejectedKey: String? get() = _status.value.rejectedKey

    /** Last TMDB failure, shown on screen instead of silently empty rows. */
    val lastError: String? get() = _status.value.lastError

    /** One page (20 titles) of a shelf, cached for the session. */
    suspend fun page(prefs: Prefs, shelf: Shelf, page: Int): List<TmdbCard> {
        shelf.mdblist?.let { slug ->
            return try {
                Integrations.mdblist(prefs, slug, shelf.type, page).also { setError(null) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                setError(e.message ?: e.javaClass.simpleName)
                throw e
            }
        }
        if (shelf.src.isNotEmpty()) return try {
            Collections.page(shelf, page).also { setError(null) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            setError(e.message ?: e.javaClass.simpleName)
            throw e
        }
        val tmdb = usesTmdb(prefs)
        val cacheKey = "${shelf.key}#$page#" + if (tmdb) "t" else "c"
        pages[cacheKey]?.let {
            noteOk()
            return it
        }
        return pageLocks.getOrPut(cacheKey) { Mutex() }.withLock {
            pages[cacheKey]?.let {
                noteOk()
                return@withLock it
            }
            val disk = diskCache
            disk?.read(cacheKey, CatalogCache.SHELF_TTL_MS)?.let { raw ->
                runCatching { cardsFromJson(raw) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let {
                    pages[cacheKey] = it
                    // Served from the cache, the row is still working (M40).
                    noteOk()
                    return@withLock it
                }
            }
            val loaded = withContext(Dispatchers.IO) {
                if (tmdb) {
                    try {
                        val url = "$BASE/${shelf.path}?page=$page${englishOriginalFilter()}${shelf.query}"
                        val json = JSONObject(MetadataRepository.tmdbGet(prefs, url))
                        clearStatus()
                        return@withContext parse(json.optJSONArray("results"), shelf.type)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (e: Exception) {
                        noteFailure(prefs, "${shelf.key} p$page", e)
                    }
                }
                try {
                    val fallback = cinemetaPage(shelf, page)
                    // An empty fallback is not a recovery: keep the error visible.
                    if (fallback.isNotEmpty()) setError(null)
                    fallback
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    setError(e.message ?: e.javaClass.simpleName)
                    // Offline-first fallback: serve stale disk cache when network fails.
                    disk?.readStale(cacheKey)?.let { raw ->
                        runCatching { cardsFromJson(raw) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { stale ->
                            return@withContext stale
                        }
                    }
                    throw e
                }
            }
            if (loaded.isNotEmpty()) {
                disk?.write(cacheKey, cardsToJson(loaded))
                pages[cacheKey] = loaded
            }
            loaded
        }
    }

    /** First pages of a shelf together: a row shows 40 titles. */
    suspend fun head(prefs: Prefs, shelf: Shelf, count: Int = 2): List<TmdbCard> =
        (1..count).flatMap { attempt { page(prefs, shelf, it) }.getOrDefault(emptyList()) }
            .distinctBy { it.id }

    private data class FullCacheEntry(val atMs: Long, val hasTmdbKey: Boolean, val full: TmdbFull)
    private val fulls = ConcurrentHashMap<String, FullCacheEntry>()
    private const val FULL_TTL_MS = 60L * 60L * 1000L
    private const val FULL_MAX_ENTRIES = 128

    private fun cachedFull(key: String, hasKey: Boolean): TmdbFull? {
        val entry = fulls[key] ?: return null
        if (System.currentTimeMillis() - entry.atMs > FULL_TTL_MS) {
            fulls.remove(key)
            return null
        }
        // Never keep serving a keyless Cinemeta entry once a TMDB key is configured.
        if (hasKey && !entry.hasTmdbKey) return null
        return entry.full
    }

    private fun storeFull(key: String, hasKey: Boolean, full: TmdbFull) {
        if (fulls.size >= FULL_MAX_ENTRIES) {
            fulls.entries.minByOrNull { it.value.atMs }?.key?.let { fulls.remove(it) }
        }
        fulls[key] = FullCacheEntry(System.currentTimeMillis(), hasKey, full)
    }

    suspend fun full(prefs: Prefs, card: TmdbCard): TmdbFull {
        val hasKey = usesTmdb(prefs)
        cachedFull(card.key, hasKey)?.let { return it }
        return fullLocks.getOrPut(card.key) { Mutex() }.withLock {
            cachedFull(card.key, hasKey)?.let { return@withLock it }
            var usedTmdb = false
            val result = withContext(Dispatchers.IO) {
                if ((card.id < 0 || !hasKey) && card.imdbId != null) return@withContext cinemetaFull(card)
                if (!hasKey || card.id <= 0) {
                    return@withContext TmdbFull(
                        card = card,
                        imdbId = card.imdbId,
                        genres = emptyList(),
                        runtimeMin = 0,
                        cast = emptyList(),
                        director = emptyList(),
                        trailer = null,
                        seasons = emptyList(),
                        logo = null,
                    )
                }
                val tv = card.type == "tv"
                val o = try {
                    JSONObject(
                        MetadataRepository.tmdbGet(
                            prefs,
                            "$BASE/${card.type}/${card.id}?language=${MetadataRepository.tmdbLanguage()}" +
                                // Each appended list belongs to one namespace: the other
                                // type's is refused. A show's full cast is in aggregate_credits.
                                "&append_to_response=external_ids,${if (tv) "aggregate_credits" else "credits"},videos,images," +
                                (if (tv) "content_ratings" else "release_dates") +
                                "&include_image_language=${MetadataRepository.tmdbImageLanguages()}",
                        ),
                    )
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    noteFailure(prefs, "full ${card.key}", e)
                    if (card.imdbId != null) return@withContext cinemetaFull(card)
                    throw e
                }
                usedTmdb = true
                // The plain TV credits cover only the latest season.
                val credits = o.optJSONObject(if (tv) "aggregate_credits" else "credits")
                val crew = credits?.optJSONArray("crew")
                val videos = o.optJSONObject("videos")?.optJSONArray("results")
                TmdbFull(
                    card = card.copy(
                        overview = o.str("overview").ifBlank { card.overview },
                        backdrop = o.strOrNull("backdrop_path")?.takeIf { it.startsWith("/") }?.let { "$IMG/w1280$it" } ?: card.backdrop,
                    ),
                    imdbId = (o.optJSONObject("external_ids")?.strOrNull("imdb_id") ?: o.strOrNull("imdb_id"))
                        ?.takeIf { it.startsWith("tt") },
                    genres = names(o.optJSONArray("genres"), "name"),
                    runtimeMin = o.optInt("runtime").takeIf { it > 0 } ?: (o.optJSONArray("episode_run_time")?.optInt(0) ?: 0),
                    cast = people(credits?.optJSONArray("cast"), "name", 10),
                    castPeople = peopleRefs(credits?.optJSONArray("cast"), 16),
                    // A show is made by its creators; an episode's director is not the show's.
                    director = if (tv) people(o.optJSONArray("created_by"), "name", 4).ifEmpty { crewNames(crew, allowExecutiveProducer = true) } else crewNames(crew, allowExecutiveProducer = false),
                    trailer = pickTrailer(videos),
                    seasons = seasonNumbers(o.optJSONArray("seasons")),
                    logo = pickLogo(o.optJSONObject("images")?.optJSONArray("logos")),
                    certification = pickCertification(o, card.type),
                )
            }
            storeFull(card.key, usedTmdb, result)
            result
        }
    }

    suspend fun season(prefs: Prefs, id: Long, season: Int, imdbId: String? = null): List<TmdbEpisode> {
        val cacheKey = if (id > 0) "$id:$season" else "imdb:${imdbId.orEmpty()}:$season"
        seasonCache[cacheKey]?.let { return it }
        return seasonLocks.getOrPut(cacheKey) { Mutex() }.withLock {
            seasonCache[cacheKey]?.let { return@withLock it }
            val loaded = withContext(Dispatchers.IO) {
                if (id > 0 && usesTmdb(prefs)) {
                    val tmdbEps = attempt {
                        val o = JSONObject(MetadataRepository.tmdbGet(prefs, "$BASE/tv/$id/season/$season?language=${MetadataRepository.tmdbLanguage()}"))
                        val arr = o.optJSONArray("episodes") ?: return@attempt emptyList()
                        (0 until arr.length()).mapNotNull { i ->
                            val e = arr.optJSONObject(i) ?: return@mapNotNull null
                            val num = e.optInt("episode_number")
                            if (num <= 0) return@mapNotNull null
                            TmdbEpisode(
                                season = e.optInt("season_number", season),
                                episode = num,
                                name = e.str("name").ifBlank { "Episode $num" },
                                overview = e.str("overview"),
                                still = e.strOrNull("still_path")?.takeIf { it.startsWith("/") }?.let { "$IMG/w300$it" },
                                runtimeMin = e.optInt("runtime").takeIf { it > 0 } ?: 0,
                                airDate = e.str("air_date"),
                            )
                        }.distinctBy { it.season to it.episode }
                    }.getOrNull()
                    if (!tmdbEps.isNullOrEmpty()) return@withContext tmdbEps
                }
                val imdb = imdbId?.takeIf { it.startsWith("tt") } ?: return@withContext emptyList()
                cinemetaSeason(imdb, season)
            }
            if (loaded.isNotEmpty()) seasonCache[cacheKey] = loaded
            loaded
        }
    }

    private suspend fun cinemetaSeason(imdb: String, season: Int): List<TmdbEpisode> {
        val json = Net.get("https://v3-cinemeta.strem.io/meta/series/$imdb.json", timeoutMs = 20_000)
        val videos = JSONObject(json).optJSONObject("meta")?.optJSONArray("videos") ?: return emptyList()
        return (0 until videos.length()).mapNotNull { i ->
            val v = videos.optJSONObject(i) ?: return@mapNotNull null
            if (v.optInt("season", 0) != season) return@mapNotNull null
            val num = v.optInt("episode", v.optInt("number", 0))
            if (num <= 0) return@mapNotNull null
            TmdbEpisode(
                season = season,
                episode = num,
                name = v.str("name").ifBlank { v.str("title").ifBlank { "Episode $num" } },
                overview = v.str("overview").ifBlank { v.str("description") },
                still = v.strOrNull("thumbnail")?.takeIf { it.startsWith("http") },
                runtimeMin = 0,
                airDate = v.str("firstAired").ifBlank { v.str("released") }.take(10),
            )
        }.distinctBy { it.season to it.episode }.sortedBy { it.episode }
    }

    private fun usesTmdb(prefs: Prefs): Boolean = MetadataRepository.hasKey(prefs)

    private fun noteFailure(prefs: Prefs, where: String, e: Exception) {
        val status = (e as? HttpStatusException)?.code
        if (status == 401) {
            _status.update {
                TmdbStatus(
                    rejectedKey = prefs.tmdbToken.ifBlank { prefs.tmdbKey }.trim(),
                    lastError = "TMDB key rejected (401)",
                    lastErrorAt = System.currentTimeMillis(),
                )
            }
        } else {
            setError(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun parse(results: JSONArray?, type: String): List<TmdbCard> {
        if (results == null) return emptyList()
        return (0 until results.length()).mapNotNull { i ->
            val o = results.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optLong("id").takeIf { it > 0 } ?: return@mapNotNull null
            val poster = o.str("poster_path").takeIf { it.startsWith("/") } ?: return@mapNotNull null
            TmdbCard(
                id = id,
                type = type,
                title = o.str("title").ifBlank { o.str("name") }.ifBlank { return@mapNotNull null },
                poster = "$IMG/w342$poster",
                backdrop = o.str("backdrop_path").takeIf { it.startsWith("/") }?.let { "$IMG/w1280$it" },
                overview = o.str("overview"),
                year = o.str("release_date").ifBlank { o.str("first_air_date") }.take(4),
                rating = o.optDouble("vote_average", 0.0).takeIf { !it.isNaN() } ?: 0.0,
            )
        }
    }

    private fun cardsToJson(cards: List<TmdbCard>): String {
        val arr = JSONArray()
        cards.forEach { c ->
            arr.put(JSONObject()
                .put("id", c.id)
                .put("type", c.type)
                .put("title", c.title)
                .put("poster", c.poster)
                .put("backdrop", c.backdrop)
                .put("overview", c.overview)
                .put("year", c.year)
                .put("rating", c.rating)
                .put("imdbId", c.imdbId))
        }
        return arr.toString()
    }

    private fun cardsFromJson(raw: String): List<TmdbCard> {
        val arr = JSONArray(raw)
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            // Cinemeta/collection cards use synthetic negative IDs; accept any non-zero id.
            val id = o.optLong("id").takeIf { it != 0L } ?: return@mapNotNull null
            val title = o.strOrNull("title") ?: return@mapNotNull null
            TmdbCard(
                id = id,
                type = o.str("type").ifBlank { "movie" },
                title = title,
                poster = o.strOrNull("poster"),
                backdrop = o.strOrNull("backdrop"),
                overview = o.str("overview"),
                year = o.str("year"),
                rating = o.optDouble("rating", 0.0).takeIf { !it.isNaN() } ?: 0.0,
                imdbId = o.strOrNull("imdbId"),
            )
        }
    }

    private fun names(arr: JSONArray?, key: String): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.strOrNull(key) }
    }

    private fun people(arr: JSONArray?, key: String, limit: Int): List<String> {
        if (arr == null) return emptyList()
        return (0 until minOf(arr.length(), limit)).mapNotNull { i -> arr.optJSONObject(i)?.strOrNull(key) }
    }

    private fun peopleRefs(arr: JSONArray?, limit: Int): List<PersonRef> {
        if (arr == null) return emptyList()
        return (0 until minOf(arr.length(), limit)).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optLong("id").takeIf { it > 0 } ?: return@mapNotNull null
            val name = o.strOrNull("name") ?: return@mapNotNull null
            PersonRef(
                id = id,
                name = name,
                // TV aggregate_credits carry roles[]; movies carry character.
                character = o.strOrNull("character")
                    ?: o.optJSONArray("roles")?.optJSONObject(0)?.strOrNull("character").orEmpty(),
                profile = o.str("profile_path").takeIf { it.startsWith("/") }?.let { "$IMG/w185$it" },
                order = o.optInt("order", i),
            )
        }
    }

    private fun crewNames(crew: JSONArray?, allowExecutiveProducer: Boolean = false): List<String> {
        if (crew == null) return emptyList()
        val directors = (0 until crew.length()).mapNotNull { i ->
            val o = crew.optJSONObject(i) ?: return@mapNotNull null
            if (o.str("job") == "Director") o.strOrNull("name") else null
        }.distinct().take(4)
        if (directors.isNotEmpty() || !allowExecutiveProducer) return directors
        return (0 until crew.length()).mapNotNull { i ->
            val o = crew.optJSONObject(i) ?: return@mapNotNull null
            if (o.str("job") == "Executive Producer") o.strOrNull("name") else null
        }.distinct().take(4)
    }

    private fun pickTrailer(videos: JSONArray?): String? {
        if (videos == null) return null
        var fallback: String? = null
        for (i in 0 until videos.length()) {
            val v = videos.optJSONObject(i) ?: continue
            if (v.str("site") != "YouTube") continue
            val key = v.strOrNull("key") ?: continue
            val url = "https://www.youtube.com/watch?v=$key"
            if (v.str("type") == "Trailer" && v.optBoolean("official")) return url
            if (fallback == null) fallback = url
        }
        return fallback
    }

    private fun seasonNumbers(arr: JSONArray?): List<Int> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.optInt("season_number")?.takeIf { it > 0 }
        }.sorted()
    }

    private fun pickLogo(logos: JSONArray?): String? {
        if (logos == null) return null
        var best: String? = null
        var bestRank = Int.MAX_VALUE
        for (i in 0 until logos.length()) {
            val o = logos.optJSONObject(i) ?: continue
            val path = o.strOrNull("file_path")?.takeIf { it.startsWith("/") } ?: continue
            val lang = o.str("iso_639_1")
            val rank = when (lang) {
                "en" -> 0
                "" -> 1
                else -> 2
            }
            if (rank < bestRank) {
                best = "$IMG/w500$path"
                bestRank = rank
                if (rank == 0) break
            }
        }
        return best
    }

    private fun pickCertification(o: JSONObject, type: String): String? {
        val key = if (type == "tv") "content_ratings" else "release_dates"
        val arr = o.optJSONObject(key)?.optJSONArray("results") ?: return null
        val preferred = listOf("AU", "US", "GB")
        for (country in preferred) {
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                if (r.str("iso_3166_1") != country) continue
                val cert = if (type == "tv") r.strOrNull("rating")
                else {
                    val rel = r.optJSONArray("release_dates")
                    (0 until (rel?.length() ?: 0)).firstNotNullOfOrNull { j ->
                        rel?.optJSONObject(j)?.strOrNull("certification")
                    }
                }
                if (!cert.isNullOrBlank()) return cert
            }
        }
        return null
    }

    private suspend fun cinemetaPage(shelf: Shelf, page: Int): List<TmdbCard> {
        val cine = shelf.cine ?: return emptyList()
        // A year catalogue needs its year: the manifest marks the genre as required.
        val genre = shelf.cineGenre?.takeIf { it.isNotBlank() } ?: if (cine == "year") thisYear else null
        val type = shelf.type
        val cineType = if (type == "tv") "series" else "movie"
        val path = when (cine) {
            "top" -> "catalog/$cineType/top"
            "imdbRating" -> "catalog/$cineType/imdbRating"
            "year" -> "catalog/$cineType/year"
            else -> "catalog/$cineType/top"
        }
        val params = ArrayList<String>()
        if (!genre.isNullOrBlank()) params += "genre=${URLEncoder.encode(genre, "UTF-8")}"
        if (page > 1) params += "skip=${(page - 1) * 50}"
        val extra = if (params.isNotEmpty()) "/" + params.joinToString("&") else ""
        val json = Net.get("https://v3-cinemeta.strem.io/$path$extra.json")
        val metas = JSONObject(json).optJSONArray("metas") ?: return emptyList()
        return (0 until metas.length()).mapNotNull { i ->
            val o = metas.optJSONObject(i) ?: return@mapNotNull null
            val imdb = o.str("imdb_id").ifBlank { o.str("id") }
            if (!imdb.startsWith("tt")) return@mapNotNull null
            val idNum = imdb.drop(2).toLongOrNull() ?: return@mapNotNull null
            TmdbCard(
                id = -idNum,
                type = type,
                title = o.strOrNull("name") ?: return@mapNotNull null,
                poster = o.strOrNull("poster"),
                backdrop = o.strOrNull("background"),
                overview = o.str("description"),
                year = o.str("releaseInfo").take(4),
                rating = o.str("imdbRating").toDoubleOrNull() ?: 0.0,
                imdbId = imdb,
            )
        }
    }

    private suspend fun cinemetaFull(card: TmdbCard): TmdbFull {
        val imdb = card.imdbId ?: return TmdbFull(card, null, emptyList(), 0, emptyList(), emptyList(), emptyList(), null, emptyList(), null)
        val cineType = if (card.type == "tv") "series" else "movie"
        val json = Net.get("https://v3-cinemeta.strem.io/meta/$cineType/$imdb.json")
        val meta = JSONObject(json).optJSONObject("meta") ?: JSONObject()
        val videos = meta.optJSONArray("videos")
        val seasons = (0 until (videos?.length() ?: 0)).mapNotNull { i ->
            videos?.optJSONObject(i)?.optInt("season")?.takeIf { it > 0 }
        }.distinct().sorted()
        return TmdbFull(
            card = card.copy(
                overview = meta.str("description").ifBlank { card.overview },
                backdrop = meta.strOrNull("background") ?: card.backdrop,
                poster = meta.strOrNull("poster") ?: card.poster,
            ),
            imdbId = imdb,
            genres = meta.optJSONArray("genres")?.let { arr -> (0 until arr.length()).mapNotNull { arr.strOrNull(it) } } ?: emptyList(),
            runtimeMin = parseRuntime(meta.str("runtime")),
            cast = meta.optJSONArray("cast")?.let { arr -> (0 until minOf(arr.length(), 10)).mapNotNull { arr.strOrNull(it) } } ?: emptyList(),
            director = meta.optJSONArray("director")?.let { arr -> (0 until arr.length()).mapNotNull { arr.strOrNull(it) } } ?: emptyList(),
            trailer = meta.optJSONArray("trailers")?.optJSONObject(0)?.strOrNull("source")?.let { "https://www.youtube.com/watch?v=$it" },
            seasons = seasons,
            logo = meta.strOrNull("logo"),
        )
    }

    private val DIGITS_RE = Regex("(\\d+)")

    private fun parseRuntime(raw: String): Int {
        val m = DIGITS_RE.find(raw) ?: return 0
        return m.groupValues[1].toIntOrNull() ?: 0
    }
}

object PlaylistMatch {
    private val TAG_CLEAN_RE = Regex("[^A-Z0-9]")
    private val ENGLISH_TAGS = setOf("EN", "ENG", "UK", "GB", "US", "USA", "AU", "AUS", "CA", "NZ", "IE", "IRL")
    /** Tags that label quality or a section, not a language. */
    private val NEUTRAL_TAGS = setOf(
        "4K", "8K", "UHD", "FHD", "HD", "SD", "3D", "VIP", "RAW", "BK", "HEVC", "H264", "H265", "X264", "X265",
        "DOLBY", "HDR", "HDR10", "MULTI", "SUB", "SUBS", "DUB", "DUBBED", "CC",
        "VOD", "MOVIES", "MOVIE", "SERIES", "SHOWS", "TV", "KIDS", "SPORT", "SPORTS",
        "PPV", "LIVE", "NEWS", "RADIO", "MUSIC", "24", "7", "NEW", "TOP", "HOT", "ALL",
    )
    /** Explicit non-English 2-3 letter IPTV country/language tags so English words like HBO/BBC/FOX/War stay kept (M24). */
    private val FOREIGN_SHORT = setOf(
        "AR", "ARA", "DE", "DEU", "GER", "FR", "FRA", "FRE", "ES", "ESP", "SPA", "IT", "ITA",
        "PT", "POR", "BR", "BRA", "RU", "RUS", "TR", "TUR", "NL", "NLD", "DUT", "PL", "POL",
        "RO", "RON", "ROM", "GR", "GRE", "EL", "HE", "HEB", "IL", "HI", "HIN", "IN", "IND",
        "PK", "PAK", "UR", "BG", "BGR", "CZ", "CZE", "HU", "HUN", "SE", "SWE", "SV", "NO", "NOR",
        "DK", "DAN", "DA", "FI", "FIN", "KR", "KOR", "KO", "JP", "JPN", "JA", "CN", "CHN", "ZH",
        "VN", "VIE", "VI", "TH", "THA", "ID", "MY", "MS", "PH", "FIL", "MX", "MEX", "LAT",
        "AL", "ALB", "SRB", "HR", "HRV", "BA", "BIH", "MK", "SK", "SI", "LT", "LV", "EE",
        "UA", "UKR", "FA", "IR", "AF", "KU", "KUR", "SO", "BE", "CH", "AT", "EXYU",
    )
    private val FOREIGN_LONG = setOf(
        "ARABIC", "FRENCH", "GERMAN", "SPANISH", "ITALIAN", "PORTUGUESE", "TURKISH", "RUSSIAN",
        "HINDI", "TAMIL", "TELUGU", "MALAYALAM", "KANNADA", "PUNJABI", "BENGALI", "MARATHI",
        "URDU", "PERSIAN", "FARSI", "DUTCH", "POLISH", "ROMANIAN", "GREEK", "HEBREW", "KURDISH",
        "SOMALI", "SWAHILI", "AFRIKAANS", "ALBANIAN", "BULGARIAN", "CZECH", "HUNGARIAN",
        "INDONESIAN", "JAPANESE", "KOREAN", "CHINESE", "MANDARIN", "CANTONESE", "VIETNAMESE",
        "THAI", "FILIPINO", "TAGALOG", "MALAY", "NORDIC", "SWEDISH", "NORWEGIAN", "DANISH",
        "FINNISH", "LATINO", "BRAZILIAN",
    )
    private val BRACKET_TAG = Regex("""\[([^\]]+)]|\(([^)]+)\)""")

    /**
     * A group name counts as English when no bracket/prefix tag names a foreign
     * language or country. Unlabelled English groups (HBO, BBC, FOX, War, A24)
     * are never falsely rejected (M24).
     */
    fun isEnglish(group: String): Boolean {
        val tags = ArrayList<String>(4)
        BRACKET_TAG.findAll(group).forEach { m ->
            val inside = m.groupValues[1].ifBlank { m.groupValues[2] }
            inside.split('|', '/', ',', ' ').forEach { part ->
                val tag = part.trim().uppercase().replace(TAG_CLEAN_RE, "")
                if (tag.isNotEmpty()) tags += tag
            }
        }
        // Check whole words for explicit full foreign language names ("Turkish Series", "French Movies").
        val words = group.uppercase().split(Regex("[^A-Z0-9]+")).filter { it.isNotEmpty() }
        if (words.any { it in FOREIGN_LONG }) return false
        // Only treat a short leading token as a region/language prefix when followed by a delimiter ("FR | ...", "DE - ...", "AR: ...").
        val trimmed = group.trim()
        val lead = trimmed.takeWhile { it.isLetterOrDigit() }.uppercase()
        val after = trimmed.drop(lead.length).trimStart()
        val hasDelimiter = after.startsWith("|") || after.startsWith("-") || after.startsWith(":") || after.startsWith("/")
        if (lead.isNotEmpty() && lead.length <= 4 && hasDelimiter) {
            tags += lead
        }
        if (tags.isEmpty()) return true
        for (tag in tags) {
            if (tag in ENGLISH_TAGS || tag in NEUTRAL_TAGS) continue
            if (tag in FOREIGN_SHORT || tag in FOREIGN_LONG) return false
        }
        return true
    }

    private val YEAR = Regex("""\((\d{4})\)|\b(19\d{2}|20\d{2})\b""")
    private val PREFIX = Regex("""^\s*(\[[^\]]*\]|[A-Za-z]{2,4}\s*[|:\-])\s*""")
    private val NOISE = Regex("""(?i)\b(4k|uhd|fhd|hd|sd|1080p|720p|2160p|hevc|x265|multi|sub|dub|vip)\b""")
    private val MARKS = Regex("\\p{M}+")
    private val NON_ALNUM = Regex("[^a-z0-9]+")
    private val LEADING_THE = Regex("^the ")

    fun yearOf(name: String): Int? =
        YEAR.find(name)?.let { (it.groupValues[1].ifBlank { it.groupValues[2] }).toIntOrNull() }

    /** "EN - The Matrix (1999) 4K" -> "the matrix". */
    fun norm(name: String): String {
        var text = name
        repeat(2) { text = PREFIX.replace(text, "") }
        text = YEAR.replace(text, " ")
        text = NOISE.replace(text, " ")
        return java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
            .replace(MARKS, "")
            .lowercase()
            .replace("&", " and ")
            .replace(NON_ALNUM, " ")
            .replace(LEADING_THE, "")
            .trim()
    }

    /**
     * Title -> playlist entries. A single match is stored bare and only clashes get a
     * list, so 200k titles don't cost 200k ArrayLists.
     */
    class Index(movies: List<Channel>, shows: List<SeriesShow>) {
        private val movieMap = HashMap<String, Any>(movies.size * 4 / 3 + 16)
        private val showMap = HashMap<String, Any>(shows.size * 4 / 3 + 16)

        init {
            for (m in movies) add(movieMap, norm(m.name), m)
            for (s in shows) add(showMap, norm(s.name), s)
        }

        @Suppress("UNCHECKED_CAST")
        private fun <T : Any> add(map: HashMap<String, Any>, key: String, item: T) {
            if (key.isEmpty()) return
            val existing = map[key]
            when (existing) {
                null -> map[key] = item
                is ArrayList<*> -> (existing as ArrayList<T>).add(item)
                else -> map[key] = ArrayList<T>(2).apply {
                    add(existing as T)
                    add(item)
                }
            }
        }

        @Suppress("UNCHECKED_CAST")
        private fun <T : Any> lookup(map: HashMap<String, Any>, title: String): List<T>? =
            when (val v = map[norm(title)]) {
                null -> null
                is List<*> -> v as List<T>
                else -> listOf(v as T)
            }

        /**
         * Same title, right year (+/-1) wins. An entry with no year is only trusted when the
         * title is distinctive: "The Bodyguard" with no year could be any of several films.
         */
        private fun <T> pick(list: List<T>, title: String, year: String, yearOf: (T) -> Int?): T? {
            val want = year.toIntOrNull() ?: return list.firstOrNull()
            list.firstOrNull { item -> yearOf(item)?.let { kotlin.math.abs(it - want) <= 1 } == true }?.let { return it }
            val key = norm(title)
            val distinctive = key.split(' ').size >= 3 || key.length >= 14
            return if (distinctive) list.firstOrNull { yearOf(it) == null } else null
        }

        fun movie(title: String, year: String): Channel? {
            val list = lookup<Channel>(movieMap, title) ?: return null
            return pick(list, title, year) { yearOf(it.name) }
        }

        fun show(title: String, year: String): SeriesShow? {
            val list = lookup<SeriesShow>(showMap, title) ?: return null
            return pick(list, title, year) { yearOf(it.name) ?: it.year.toIntOrNull() }
        }
    }
}
