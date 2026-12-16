package com.aussie.tv.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter

data class TraktItem(
    val id: String,
    val title: String,
    val year: Int,
    val mediaType: String, // "movie" or "show"
    val overview: String = "",
    val thumb: String? = null,
    val imdbId: String? = null,
    val tmdbId: Int? = null,
)

data class TraktCalendarEntry(
    val title: String,
    val episode: String,
    val airDate: String,
    val mediaType: String = "show",
)

object TraktRepository {

    private const val BASE = "https://api.trakt.tv"

    fun headers(prefs: Prefs): Map<String, String> = mapOf(
        "trakt-api-version" to "2",
        "trakt-api-key" to prefs.traktClientId,
        "Authorization" to "Bearer ${prefs.traktAccessToken}",
        "Content-Type" to "application/json",
    )

    fun hasToken(prefs: Prefs): Boolean = prefs.traktClientId.isNotBlank() && prefs.traktAccessToken.isNotBlank()

    suspend fun watchlistMovies(prefs: Prefs): List<TraktItem> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        parseList(Net.get("$BASE/users/me/watchlist/movies?page=1&limit=250", headers(prefs)))
    }

    suspend fun watchlistShows(prefs: Prefs): List<TraktItem> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        parseList(Net.get("$BASE/users/me/watchlist/shows?page=1&limit=250", headers(prefs)))
    }

    suspend fun recommendationsMovies(prefs: Prefs): List<TraktItem> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        parseList(Net.get("$BASE/recommendations/movies?limit=20", headers(prefs)))
    }

    suspend fun recommendationsShows(prefs: Prefs): List<TraktItem> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        parseList(Net.get("$BASE/recommendations/shows?limit=20", headers(prefs)))
    }

    suspend fun calendarShows(prefs: Prefs, days: Int = 14): List<TraktCalendarEntry> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val start = LocalDate.now().format(DateTimeFormatter.ISO_DATE)
        val json = Net.get("$BASE/calendars/my/shows/$start/$days", headers(prefs))
        val arr = JSONArray(json)
        val out = ArrayList<TraktCalendarEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val show = o.optJSONObject("show") ?: continue
            val ep = o.optJSONObject("episode")
            out.add(
                TraktCalendarEntry(
                    title = show.optString("title", "Untitled"),
                    episode = ep?.let { "S${it.optInt("season")}E${it.optInt("number")}" } ?: "",
                    airDate = o.strOrNull("first_aired")?.take(10).orEmpty(),
                )
            )
        }
        out
    }

    private fun parseList(json: String): List<TraktItem> {
        val arr = JSONArray(json)
        val out = ArrayList<TraktItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val movie = o.optJSONObject("movie")
            val show = o.optJSONObject("show")
            val src = movie ?: show ?: continue
            val type = if (movie != null) "movie" else "show"
            val ids = src.optJSONObject("ids")
            out.add(
                TraktItem(
                    id = ids?.str("trakt").orEmpty(),
                    title = src.str("title").ifBlank { "Untitled" },
                    year = src.optInt("year"),
                    mediaType = type,
                    overview = src.str("overview"),
                    imdbId = ids?.strOrNull("imdb")?.takeIf { it.startsWith("tt") },
                    tmdbId = ids?.optInt("tmdb")?.takeIf { it > 0 },
                )
            )
        }
        return out

    }
}
