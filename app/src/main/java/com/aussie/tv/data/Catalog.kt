package com.aussie.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Calendar

/** One browsable movie or series, with public poster art and no login. */
data class CatalogTitle(
    val id: String,
    val type: String,
    val name: String,
    val poster: String?,
    val background: String?,
    val description: String,
    val year: String,
    val rating: String?,
    val runtime: String,
    val genres: List<String>,
    val cast: List<String>,
    val director: List<String>,
    val awards: String,
) {
    val isSeries: Boolean get() = type == "series"
    val kind: String get() = if (isSeries) "TV SERIES" else "MOVIE"
    val metaLine: String get() = listOfNotNull(
        kind,
        year.takeIf { it.isNotBlank() },
        runtime.takeIf { it.isNotBlank() },
        rating?.let { "$it" },
    ).joinToString(" - ")
}

/** One episode of a series, from the catalog's own episode list. */
data class Episode(
    val season: Int,
    val episode: Int,
    val name: String,
    val overview: String = "",
    val aired: String = "",
)

/**
 * Public Stremio catalogs. Cinemeta serves the top movies and the top series
 * with posters, backdrops, synopsis, year, runtime, cast, director, awards and
 * an IMDb id, so WATCH has a real catalog before a playlist or key is added.
 *
 * The list is English-market only, the way Netflix/Disney+ define a country
 * catalog. Seasonal rows are editorial, like the Disney+ holiday collection.
 */
object CatalogRepository {

    private const val BASE = "https://cinemeta-catalogs.strem.io/top/catalog"
    private const val META = "https://v3-cinemeta.strem.io/meta"
    private const val SEARCH = "https://v3-cinemeta.strem.io/catalog"

    private val ENGLISH_COUNTRIES = listOf(
        "United States",
        "United Kingdom",
        "Canada",
        "Australia",
        "Ireland",
        "New Zealand",
    )

    /** Verified 2026-12-09: every id below returns a real Cinemeta title. */
    private val CHRISTMAS = listOf(
        "tt0099785", // Home Alone
        "tt0104431", // Home Alone 2
        "tt0319343", // Elf
        "tt0095016", // Die Hard
        "tt2709692", // The Grinch (2018)
        "tt0170016", // How the Grinch Stole Christmas
        "tt0314331", // Love Actually
        "tt0457939", // The Holiday
        "tt4729430", // Klaus
        "tt0338348", // The Polar Express
        "tt1430607", // Arthur Christmas
        "tt8623904", // Last Christmas
        "tt0097958", // National Lampoon's Christmas Vacation
        "tt0111070", // The Santa Clause
        "tt0110527", // Miracle on 34th Street
        "tt0038650", // It's a Wonderful Life
        "tt0096061", // Scrooged
        "tt0307987", // Bad Santa
        "tt0107688", // The Nightmare Before Christmas
        "tt0087363", // Gremlins
        "tt1067106", // A Christmas Carol
        "tt0116705", // Jingle All the Way
        "tt0369436", // Four Christmases
        "tt8522006", // Happiest Season
        "tt14715170", // Falling for Christmas
        "tt10187208", // A Boy Called Christmas
        "tt0085334", // A Christmas Story
        "tt0047673", // White Christmas
    )

    suspend fun movies(): List<CatalogTitle> = top("movie")

    suspend fun series(): List<CatalogTitle> = top("series")

    /**
     * Full-text search over the whole IMDb catalog: films and shows at once.
     * Cinemeta keeps its own relevance order, which is already the best match
     * first, so the two lists are only merged and de-duplicated.
     */
    suspend fun search(query: String, type: String? = null): List<CatalogTitle> =
        withContext(Dispatchers.IO) {
            val phrase = SearchText.searchPhrase(query).ifBlank { query.trim() }
            if (phrase.isBlank()) return@withContext emptyList()
            val encoded = URLEncoder.encode(phrase, "UTF-8")
            val types = when (type) {
                "movie", "series" -> listOf(type)
                else -> listOf("movie", "series")
            }
            coroutineScope {
                val merged = types.map { kind ->
                    async {
                        attempt {
                            val json = Net.get("$SEARCH/$kind/top/search=$encoded.json", timeoutMs = 25_000)
                            val metas = JSONObject(json).optJSONArray("metas") ?: JSONArray()
                            (0 until metas.length()).mapNotNull { index ->
                                metas.optJSONObject(index)?.let { parse(it, kind) }
                            }
                        }.getOrDefault(emptyList())
                    }
                }.awaitAll().flatten().distinctBy { it.id }
                withRatings(merged)
            }
        }

    /**
     * Full record for one title. Cinemeta supplies the IMDb identity, rating
     * and episode list; when a TMDB key is saved, the same title is enriched
     * with TMDB's artwork, synopsis and genres. The IMDb rating stays as-is.
     */
    suspend fun title(prefs: Prefs, type: String, id: String): CatalogTitle? {
        val base = meta(type, id) ?: return null
        if (!MetadataRepository.hasKey(prefs)) return base
        val real = attempt { MetadataRepository.byImdbId(prefs, id) }.getOrNull() ?: return base
        return base.copy(
            name = real.title.ifBlank { base.name },
            poster = real.posterUrl ?: base.poster,
            background = real.backdropUrl ?: base.background,
            description = real.overview.ifBlank { base.description },
            year = real.releaseDate.take(4).ifBlank { base.year },
            genres = real.genres.ifEmpty { base.genres },
        )
    }

    private val ratingCache = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 500
        }
    )

    private val metaGate = kotlinx.coroutines.sync.Semaphore(8)

    /**
     * Search previews carry no rating, so fill it from each title's own record.
     * That keeps the IMDb rating built in, with no TMDB key. Only the visible
     * page is fetched; the rest keep whatever the search gave.
     */
    private suspend fun withRatings(titles: List<CatalogTitle>): List<CatalogTitle> = coroutineScope {
        val head = titles.take(24).map { title ->
            async {
                if (!title.rating.isNullOrBlank()) return@async title
                ratingCache[title.id]?.let { cached ->
                    return@async title.copy(rating = cached.ifBlank { null })
                }
                val full = metaGate.withPermit { attempt { meta(title.type, title.id) }.getOrNull() }
                val rating = full?.rating
                if (!rating.isNullOrBlank()) ratingCache[title.id] = rating
                title.copy(
                    rating = rating,
                    description = title.description.ifBlank { full?.description.orEmpty() },
                    genres = title.genres.ifEmpty { full?.genres.orEmpty() },
                )
            }
        }.awaitAll()
        head + titles.drop(24)
    }

    /** Every episode of a series, in season and episode order. */
    suspend fun episodes(imdbId: String): List<Episode> = withContext(Dispatchers.IO) {
        if (imdbId.isBlank()) return@withContext emptyList()
        val videos = attempt {
            val json = Net.get("$META/series/$imdbId.json", timeoutMs = 20_000)
            JSONObject(json).optJSONObject("meta")?.optJSONArray("videos")
        }.getOrNull() ?: return@withContext emptyList()
        (0 until videos.length()).mapNotNull { index ->
            val video = videos.optJSONObject(index) ?: return@mapNotNull null
            val season = video.optInt("season", 0)
            val number = video.optInt("episode", video.optInt("number", 0))
            if (season <= 0 || number <= 0) return@mapNotNull null
            Episode(
                season = season,
                episode = number,
                name = video.str("name").ifBlank { video.str("title").ifBlank { "Episode $number" } },
                overview = video.str("overview"),
                aired = video.str("firstAired").ifBlank { video.str("released") }.take(10),
            )
        }.sortedWith(compareBy({ it.season }, { it.episode }))
    }

    /** The Christmas editorial collection, with real artwork per title. */
    suspend fun christmas(): List<CatalogTitle> = coroutineScope {
        CHRISTMAS.map { id ->
            async { metaGate.withPermit { attempt { meta("movie", id) }.getOrNull() } }
        }.awaitAll().filterNotNull()
    }

    /** December and the first days of January are the Christmas season. */
    fun isChristmasSeason(): Boolean {
        val now = Calendar.getInstance()
        val month = now.get(Calendar.MONTH) + 1
        val day = now.get(Calendar.DAY_OF_MONTH)
        return month == 12 || month == 1 || (month == 11 && day >= 15)
    }

    fun isHalloweenSeason(): Boolean =
        Calendar.getInstance().get(Calendar.MONTH) + 1 == 10

    fun isValentineSeason(): Boolean =
        Calendar.getInstance().get(Calendar.MONTH) + 1 == 2

    fun isEasterSeason(): Boolean {
        val month = Calendar.getInstance().get(Calendar.MONTH) + 1
        return month == 3 || month == 4
    }

    /**
     * Cinemeta pages by 50: `top/skip=50.json`, and filters by genre with
     * `top/genre=Action&skip=50.json`. Several pages load in parallel so a
     * collection holds a few hundred titles, not one page.
     */
    private suspend fun top(type: String, pages: Int = 6, genre: String? = null): List<CatalogTitle> =
        coroutineScope {
            val first = async { page(type, 0, genre) }
            val rest = (1 until pages).map { n -> async { attempt { page(type, n * 50, genre) }.getOrDefault(emptyList()) } }
            (listOf(first.await()) + rest.awaitAll()).flatten().distinctBy { it.id }
        }

    /** Top titles of one genre, several pages deep. */
    suspend fun genre(type: String, genre: String, pages: Int = 3): List<CatalogTitle> = top(type, pages, genre)

    private suspend fun page(type: String, skip: Int, genre: String?): List<CatalogTitle> = withContext(Dispatchers.IO) {
        val extra = listOfNotNull(
            genre?.let { "genre=" + URLEncoder.encode(it, "UTF-8") },
            skip.takeIf { it > 0 }?.let { "skip=$it" },
        ).joinToString("&")
        val path = if (extra.isBlank()) "$BASE/$type/top.json" else "$BASE/$type/top/$extra.json"
        val json = Net.get(path, timeoutMs = 25_000)
        val metas = JSONObject(json).optJSONArray("metas") ?: JSONArray()
        (0 until metas.length()).mapNotNull { index ->
            val row = metas.optJSONObject(index) ?: return@mapNotNull null
            val country = row.str("country")
            if (ENGLISH_COUNTRIES.none { country.contains(it, ignoreCase = true) }) return@mapNotNull null
            parse(row, type)
        }
    }

    private suspend fun meta(type: String, id: String): CatalogTitle? = withContext(Dispatchers.IO) {
        val json = Net.get("$META/$type/$id.json", timeoutMs = 20_000)
        val row = JSONObject(json).optJSONObject("meta") ?: return@withContext null
        parse(row, type)
    }

    private fun parse(row: JSONObject, fallbackType: String): CatalogTitle? {
        val id = row.str("imdb_id").ifBlank { row.str("id") }
        if (id.isBlank()) return null
        val genres = when {
            row.optJSONArray("genre") != null -> row.optJSONArray("genre")
            else -> row.optJSONArray("genres")
        }
        return CatalogTitle(
            id = id,
            type = row.str("type", fallbackType).ifBlank { fallbackType },
            name = row.str("name").ifBlank { "Untitled" },
            poster = row.str("poster")
                .takeIf { it.startsWith("http") }
                ?.replace("/poster/small/", "/poster/medium/"),
            background = row.str("background").takeIf { it.startsWith("http") },
            description = row.str("description"),
            year = row.str("releaseInfo").take(4)
                .ifBlank { row.str("released").take(4) },
            rating = row.str("imdbRating").ifBlank { row.str("rating") }
                .takeIf { it.isNotBlank() && it != "0" },
            runtime = row.str("runtime").takeIf { it.isNotBlank() && it != "0" }.orEmpty(),
            genres = names(genres),
            cast = names(row.optJSONArray("cast")),
            director = names(row.optJSONArray("director")),
            awards = row.str("awards"),
        )
    }

    private fun names(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            array.strOrNull(index)
        }
    }
}
