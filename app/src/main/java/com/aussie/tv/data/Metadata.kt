package com.aussie.tv.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class TmdbTitle(
    val id: Long,
    val mediaType: String, // "movie" or "tv"
    val title: String,
    val overview: String,
    val posterPath: String?,
    val backdropPath: String?,
    val logoPath: String? = null,
    val imdbId: String? = null,
    val genres: List<String> = emptyList(),
    val releaseDate: String = "",
    val voteAverage: Double = 0.0,
    val popularity: Double = 0.0,
) {
    val posterUrl: String? get() = posterPath?.let { "https://image.tmdb.org/t/p/w500$it" }
    val backdropUrl: String? get() = backdropPath?.let { "https://image.tmdb.org/t/p/w1280$it" }
    val logoUrl: String? get() = logoPath?.let { "https://image.tmdb.org/t/p/w500$it" }
}

data class TmdbGenre(val id: Int, val name: String, val mediaType: String)

object MetadataRepository {

    private const val BASE = "https://api.themoviedb.org/3"

    fun hasKey(prefs: Prefs): Boolean = prefs.tmdbKey.isNotBlank() || prefs.tmdbToken.isNotBlank()

    /** English-first metadata. */
    fun tmdbLanguage(): String = "en-US"

    /** English-first artwork/text, then language-neutral. */
    fun tmdbImageLanguages(): String = "en,null"

    /**
     * TMDB takes two kinds of key: the 32-char v3 "API Key" goes in the query string,
     * the long v4 "Read Access Token" (a JWT) goes in a Bearer header. Accept either.
     */
    suspend fun tmdbGet(prefs: Prefs, url: String): String {
        // The read access token goes in the header; the API key goes in the query.
        // Older setups pasted the token into the key field, so a long "key" is a token too.
        val key = prefs.tmdbKey.trim()
        val token = prefs.tmdbToken.trim().ifBlank { key.takeIf { it.length > 40 }.orEmpty() }
        val apiKey = key.takeIf { it.isNotBlank() && it.length <= 40 }
        val encodedKey = apiKey?.let { URLEncoder.encode(it, "UTF-8") }.orEmpty()
        val keyUrl = url + (if ('?' in url) "&" else "?") + "api_key=" + encodedKey
        if (token.isBlank()) return Net.get(keyUrl)
        val viaToken = attempt { Net.get(url, mapOf("Authorization" to "Bearer $token")) }
        val failure = viaToken.exceptionOrNull() ?: return viaToken.getOrThrow()
        // A revoked token should not take metadata down when a working key is also saved.
        if (apiKey != null && AccountCheck.isRejected(failure)) return Net.get(keyUrl)
        throw failure
    }

    suspend fun trending(prefs: Prefs, mediaType: String = "all", page: Int = 1): List<TmdbTitle> =
        withContextIO {
            val json = tmdbGet(prefs, "$BASE/trending/$mediaType/week?page=$page&language=${tmdbLanguage()}")
            parseTitles(JSONObject(json).optJSONArray("results"), mediaType)
        }

    suspend fun discover(prefs: Prefs, mediaType: String, genreId: Int?, page: Int = 1): List<TmdbTitle> =
        withContextIO {
            val genre = if (genreId != null) "&with_genres=$genreId" else ""
            val json = tmdbGet(prefs, "$BASE/discover/$mediaType?sort_by=popularity.desc&page=$page&language=${tmdbLanguage()}&include_adult=false$genre")
            parseTitles(JSONObject(json).optJSONArray("results"), mediaType)
        }

    suspend fun search(prefs: Prefs, query: String, page: Int = 1): List<TmdbTitle> =
        searchRanked(prefs, query, page)

    /**
     * TMDB has its own relevance order, but it often ranks a popular unrelated
     * title above an exact match. Re-rank locally with the shared matcher and
     * fuse both orders by rank instead of trying to compare their scores.
     */
    suspend fun searchRanked(prefs: Prefs, query: String, page: Int = 1): List<TmdbTitle> = withContextIO {
        val phrase = SearchText.searchPhrase(query)
        if (phrase.isBlank()) return@withContextIO emptyList()
        val q = java.net.URLEncoder.encode(phrase, "UTF-8")
        val json = tmdbGet(prefs, "$BASE/search/multi?query=$q&page=$page&include_adult=false&language=${tmdbLanguage()}")
        val api = parseTitles(JSONObject(json).optJSONArray("results"), "multi")
        val local = SearchText.rank(phrase, api, fields = { title ->
            listOf(
                SearchText.Field(title.title, 1.2),
                SearchText.Field("${title.title} ${title.releaseDate.take(4)}"),
            )
        })
        SearchText.fuseWeighted(
            listOf(api to 1.0, local.map { it.value } to 1.4),
            // A film and a show can share a number: the kind keeps their keys apart.
            key = { "${it.mediaType}:${it.id}" },
            k = 30,
        )
    }

    /** Canonical lookup: one IMDb id -> the full TMDB record, film or show. */
    suspend fun byImdbId(prefs: Prefs, imdbId: String): TmdbTitle? = withContextIO {
        val json = tmdbGet(prefs, "$BASE/find/$imdbId?external_source=imdb_id&language=${tmdbLanguage()}")
        val root = JSONObject(json)
        val movie = root.optJSONArray("movie_results")?.optJSONObject(0)
        if (movie != null) return@withContextIO details(prefs, "movie", movie.optLong("id"))
        val show = root.optJSONArray("tv_results")?.optJSONObject(0)
            ?: return@withContextIO null
        details(prefs, "tv", show.optLong("id"))
    }

    suspend fun details(prefs: Prefs, mediaType: String, id: Long): TmdbTitle? = withContextIO {
        val json = tmdbGet(prefs, "$BASE/$mediaType/$id?append_to_response=images,credits,videos,external_ids&language=${tmdbLanguage()}&include_image_language=${tmdbImageLanguages()}")
        val obj = JSONObject(json)
        TmdbTitle(
            id = obj.optLong("id"),
            mediaType = mediaType,
            title = obj.str("title").ifBlank { obj.str("name").ifBlank { "Untitled" } },
            overview = obj.str("overview"),
            posterPath = obj.strOrNull("poster_path")?.takeIf { it.startsWith("/") },
            backdropPath = obj.strOrNull("backdrop_path")?.takeIf { it.startsWith("/") },
            logoPath = firstLogo(obj.optJSONObject("images")?.optJSONArray("logos")),
            imdbId = obj.optJSONObject("external_ids")?.strOrNull("imdb_id")?.takeIf { it.startsWith("tt") },
            genres = obj.optJSONArray("genres")?.let { arr -> (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.strOrNull("name") } } ?: emptyList(),
            releaseDate = obj.str("release_date").ifBlank { obj.str("first_air_date") },
            voteAverage = obj.optDouble("vote_average", 0.0).takeUnless { it.isNaN() } ?: 0.0,
            popularity = obj.optDouble("popularity", 0.0).takeUnless { it.isNaN() } ?: 0.0,
        )
    }

    suspend fun genres(prefs: Prefs, mediaType: String): List<TmdbGenre> = withContextIO {
        val json = tmdbGet(prefs, "$BASE/genre/$mediaType/list?language=${tmdbLanguage()}")
        val arr = JSONObject(json).optJSONArray("genres") ?: return@withContextIO emptyList()
        (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { TmdbGenre(it.optInt("id"), it.str("name"), mediaType) }
        }
    }

    suspend fun fanartMovie(prefs: Prefs, tmdbId: Long): List<String> = withContextIO {
        val key = prefs.fanartKey.trim()
        if (key.isBlank()) return@withContextIO emptyList()
        val obj = attempt {
            val encoded = URLEncoder.encode(key, "UTF-8")
            JSONObject(Net.get("https://webservice.fanart.tv/v3/movies/$tmdbId?api_key=$encoded"))
        }.getOrNull() ?: return@withContextIO emptyList()
        val out = ArrayList<String>()
        obj.optJSONArray("hdmovielogo")?.let { arr -> (0 until arr.length()).mapTo(out) { arr.optJSONObject(it)?.str("url").orEmpty() } }
        obj.optJSONArray("movieposter")?.let { arr -> (0 until arr.length()).mapTo(out) { arr.optJSONObject(it)?.str("url").orEmpty() } }
        out.filter { it.startsWith("http") }
    }

    private fun firstLogo(arr: JSONArray?): String? {
        if (arr == null) return null
        var best: String? = null
        var bestRank = Int.MAX_VALUE
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val path = o.strOrNull("file_path") ?: continue
            val lang = o.str("iso_639_1")
            val rank = when (lang) {
                "en" -> 0
                "" -> 1
                else -> 2
            }
            if (rank < bestRank) {
                best = path
                bestRank = rank
                if (rank == 0) break
            }
        }
        return best
    }

    private fun parseTitles(arr: JSONArray?, mediaType: String): List<TmdbTitle> {
        if (arr == null) return emptyList()
        val out = ArrayList<TmdbTitle>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val type = o.str("media_type", mediaType).let { if (it == "multi" || it.isBlank()) mediaType else it }
            if (type != "movie" && type != "tv") continue
            out.add(
                TmdbTitle(
                    id = o.optLong("id"),
                    mediaType = type,
                    title = o.str("title").ifBlank { o.str("name").ifBlank { "Untitled" } },
                    overview = o.str("overview"),
                    posterPath = o.strOrNull("poster_path")?.takeIf { it.startsWith("/") },
                    backdropPath = o.strOrNull("backdrop_path")?.takeIf { it.startsWith("/") },
                    logoPath = o.strOrNull("logo_path")?.takeIf { it.startsWith("/") },
                    genres = emptyList(),
                    releaseDate = o.str("release_date").ifBlank { o.str("first_air_date") },
                    voteAverage = o.optDouble("vote_average", 0.0).takeUnless { it.isNaN() } ?: 0.0,
                    popularity = o.optDouble("popularity", 0.0).takeUnless { it.isNaN() } ?: 0.0,
                )
            )
        }
        return out
    }

    private suspend fun <T> withContextIO(block: suspend () -> T): T =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { block() }
}
