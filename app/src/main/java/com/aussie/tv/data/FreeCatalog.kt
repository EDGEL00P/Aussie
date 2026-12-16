package com.aussie.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder

data class FreeTitle(
    /** Canonical identity: the IMDb id. Every other field is metadata about it. */
    val imdbId: String,
    val title: String,
    val year: Int,
    val quality: String,
    /** Magnet from the public torrent API - resolved through the one debrid key. */
    val magnet: String,
    val overview: String = "",
    val genres: List<String> = emptyList(),
    val language: String = "",
    val rating: Double = 0.0,
    val tmdbId: Int? = null,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
) {
    val genreLine: String get() = genres.take(3).joinToString(" - ")
    val ratingLine: String get() = if (rating > 0) String.format(java.util.Locale.US, "%.1f", rating) else "$quality${if (year > 0) " - $year" else ""}"
}

/** Catalog row carrying identity into the debrid player. */
fun FreeTitle.toPlayRequest(): PlayRequest = PlayRequest(
    title = title,
    subtitle = genreLine.ifBlank { quality },
    url = magnet,
    mediaKey = "imdb:$imdbId",
    mediaType = "movie",
    imdbId = imdbId,
    tmdbId = tmdbId,
    artUrl = backdropUrl ?: posterUrl,
)

/**
 * Discovery/metadata catalog. Playback is debrid-only: the magnet is resolved
 * through the single saved Real-Debrid/TorBox key by [DebridRepository].
 * YTS supplies title, IMDb id, genres, synopsis, artwork, rating and hashes;
 * TMDB enriches it further when a key is present. Verified 2026-12-09.
 */
object FreeCatalog {


    suspend fun trending(prefs: Prefs): List<FreeTitle> = withContext(Dispatchers.IO) {
        val json = attempt {
            Net.getAny(
                FreeSources.withQuery(FreeSources.YTS_MIRRORS, "limit=14&sort_by=date_added&minimum_rating=6"),
                timeoutMs = 25_000,
            )
        }.getOrNull() ?: return@withContext emptyList()
        val movies = attempt {
            JSONObject(json).optJSONObject("data")?.optJSONArray("movies")
        }.getOrNull() ?: return@withContext emptyList()

        coroutineScope {
            (0 until movies.length()).map { i ->
                async { parse(movies.optJSONObject(i) ?: return@async null, prefs) }
            }.awaitAll().filterNotNull()
        }
    }

    private suspend fun parse(obj: JSONObject, prefs: Prefs): FreeTitle? = attempt {
        val imdbId = obj.str("imdb_code")
        if (!imdbId.matches(Regex("""tt\d+"""))) return@attempt null
        val title = obj.str("title").ifBlank { "Untitled" }
        val torrents = obj.optJSONArray("torrents") ?: return@attempt null
        val best = (0 until torrents.length()).mapNotNull { i -> torrents.optJSONObject(i) }
            .filter { it.str("hash").length == 40 }
            .maxByOrNull { it.optLong("size_bytes", 0L) } ?: return@attempt null
        val hash = best.str("hash")

        val genres = obj.optJSONArray("genres")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.strOrNull(it) }
        }.orEmpty()

        var free = FreeTitle(
            title = title,
            year = obj.optInt("year"),
            quality = best.str("quality").ifBlank { "HD" },
            magnet = "magnet:?xt=urn:btih:$hash&dn=${URLEncoder.encode(title, "UTF-8")}",
            overview = obj.str("description_full").ifBlank { obj.str("synopsis") },
            genres = classify(genres),
            rating = obj.optDouble("rating", 0.0).takeUnless { it.isNaN() } ?: 0.0,
            imdbId = imdbId,
            posterUrl = obj.strOrNull("large_cover_image"),
            backdropUrl = obj.strOrNull("background_image_original"),
            language = obj.str("language"),
        )
        if (MetadataRepository.hasKey(prefs)) {
            val meta = attempt { MetadataRepository.byImdbId(prefs, imdbId) }.getOrNull()
            if (meta != null) {
                free = free.copy(
                    tmdbId = meta.id.takeIf { it in 1L..Int.MAX_VALUE.toLong() }?.toInt(),
                    backdropUrl = meta.backdropUrl ?: free.backdropUrl,
                    posterUrl = meta.posterUrl ?: free.posterUrl,
                    genres = meta.genres.ifEmpty { free.genres },
                    overview = meta.overview.ifBlank { free.overview },
                    rating = if (meta.voteAverage > 0) meta.voteAverage else free.rating,
                )
            }
        }
        free
    }.getOrDefault(null)

    /** Map API genres onto the classification buckets media servers use. */
    private val GENRES = listOf(
        "Action" to listOf("action", "adventure"),
        "Comedy" to listOf("comedy", "humour", "humor"),
        "Drama" to listOf("drama"),
        "Crime" to listOf("crime", "thriller"),
        "Horror" to listOf("horror", "suspense"),
        "Sci-Fi" to listOf("sci-fi", "science fiction", "fantasy"),
        "Romance" to listOf("romance"),
        "Animation" to listOf("animation", "family", "children"),
        "Documentary" to listOf("documentary"),
        "War" to listOf("war"),
    )

    fun classify(tags: List<String>): List<String> = GENRES
        .filter { (_, words) -> tags.any { tag -> words.any { w -> tag.contains(w, true) } } }
        .map { it.first }
        .ifEmpty { tags.take(2) }
}
