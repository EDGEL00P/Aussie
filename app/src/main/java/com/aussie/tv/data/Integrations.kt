package com.aussie.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Services the viewer can bring keys for. Each is used only when its key is
 * saved, and a failure in any of them simply leaves the built-in path alone.
 * Contracts: research_notes/AUSSIE audit external contracts/integration_apis.md
 */
object Integrations {

    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")

    /**
     * A poster with the rating printed on it, from TOP Posters, else RPDB.
     * Null when neither key is saved. By IMDb id where one is known, else by
     * TMDB id, which both services want with a `movie-` or `series-` prefix.
     */
    fun ratingPoster(prefs: Prefs, type: String, tmdbId: Long, imdbId: String?, fallback: String?): String? {
        val series = type == "tv" || type == "series"
        val top = prefs.topPostersKey.trim()
        if (top.isNotBlank()) {
            val path = posterPath("poster", series, tmdbId, imdbId) ?: return null
            // An unknown title redirects to the plain poster instead of failing.
            val query = fallback?.takeIf { it.startsWith("http") }?.let { "?fallback_url=" + enc(it) }.orEmpty()
            return "https://api.top-posters.com/$top/$path.jpg$query"
        }
        val rpdb = prefs.rpdbKey.trim()
        if (rpdb.isNotBlank()) {
            val path = posterPath("poster-default", series, tmdbId, imdbId) ?: return null
            // No language here: the free key refuses one.
            return "https://api.ratingposterdb.com/$rpdb/$path.jpg?fallback=true"
        }
        return null
    }

    private fun posterPath(kind: String, series: Boolean, tmdbId: Long, imdbId: String?): String? {
        if (!imdbId.isNullOrBlank() && imdbId.startsWith("tt")) return "imdb/$kind/$imdbId"
        if (tmdbId <= 0L) return null
        return "tmdb/$kind/${if (series) "series" else "movie"}-$tmdbId"
    }

    // -------------------------------------------------------------- MDBList

    /** One of MDBList's official charts, as poster cards in rank order. Empty without a key or on failure. */
    suspend fun mdblist(prefs: Prefs, slug: String, type: String, page: Int): List<TmdbCard> = withContext(Dispatchers.IO) {
        val key = prefs.mdblistKey.trim()
        if (key.isBlank()) return@withContext emptyList()
        val media = if (type == "tv") "show" else "movie"
        val url = "https://api.mdblist.com/lists/official/$slug/items" +
            "?apikey=${enc(key)}&mediatype=$media&limit=50&offset=${(page - 1).coerceAtLeast(0) * 50}" +
            "&append_to_response=poster,ratings"
        val root = attempt { JSONObject(Net.get(url, timeoutMs = 15_000)) }.getOrNull()
            ?: return@withContext emptyList()
        parseMdblist(root, type)
    }

    /** A chart arrives as `movies` and `shows`, or as one flat list. */
    internal fun parseMdblist(root: JSONObject, type: String): List<TmdbCard> {
        val out = ArrayList<TmdbCard>()
        val seen = HashSet<Long>()
        val groups = listOf("movies", "shows", "items", "results")
        for (group in groups) {
            val arr = root.optJSONArray(group) ?: continue
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optLong("id", item.optJSONObject("ids")?.optLong("tmdb") ?: 0L)
                val title = item.str("title").ifBlank { item.str("name") }
                if (id <= 0L || title.isBlank() || !seen.add(id)) continue
                out += TmdbCard(
                    id = id,
                    type = type,
                    title = title,
                    // The chart's own artwork where it sends any; the title page fills in the rest.
                    poster = listOf("poster", "poster_url", "poster_path", "image")
                        .firstNotNullOfOrNull { item.strOrNull(it)?.takeIf { url -> url.startsWith("http") } },
                    backdrop = null,
                    overview = "",
                    year = item.str("release_year"),
                    rating = 0.0,
                    imdbId = item.strOrNull("imdb_id"),
                )
            }
        }
        return out
    }

    private val modelCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    // --------------------------------------------------------- PublicMetaDB

    /** Intro, recap and credits times the PublicMetaDB community reported for one movie or episode. */
    suspend fun skips(prefs: Prefs, tmdbId: Int, series: Boolean, season: Int?, episode: Int?): List<SkipSegment> =
        withContext(Dispatchers.IO) {
            val key = prefs.publicMetaDbKey.trim()
            if (key.isBlank() || tmdbId <= 0) return@withContext emptyList()
            if (series && (season == null || episode == null)) return@withContext emptyList()
            val url = buildString {
                append("https://publicmetadb.com/api/external/skips?tmdb_id=").append(tmdbId)
                append("&media_type=").append(if (series) "tv" else "movie")
                if (series) append("&season=").append(season).append("&episode=").append(episode)
            }
            val root = attempt { JSONObject(Net.get(url, mapOf("Authorization" to "Bearer $key"), 10_000)) }.getOrNull()
                ?: return@withContext emptyList()
            val items = root.optJSONArray("items") ?: JSONArray().put(root)
            parseSkips(items)
        }

    internal fun parseSkips(items: JSONArray): List<SkipSegment> {
        val out = ArrayList<SkipSegment>()
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            fun range(startKey: String, endKey: String, type: String) {
                val start = o.optLong(startKey, -1L)
                val end = o.optLong(endKey, -1L)
                if (start >= 0L && end > start) out += SkipSegment(type, start, end, "publicmetadb")
            }
            range("intro_start_ms", "intro_end_ms", "intro")
            range("credits_start_ms", "credits_end_ms", "credits")
            range("recap_start_ms", "recap_end_ms", "recap")
        }
        return out.sortedBy { it.startMs }
    }

    // ------------------------------------------------------------- fastCRW

    data class WebHit(val title: String, val url: String, val snippet: String)

    /** A few web results for a question. Empty without a key or on failure. */
    suspend fun webSearch(prefs: Prefs, query: String, limit: Int = 5): List<WebHit> = withContext(Dispatchers.IO) {
        val key = prefs.fastCrwKey.trim()
        if (key.isBlank() || query.isBlank()) return@withContext emptyList()
        val body = JSONObject().put("query", query.take(500)).put("limit", limit).toString().toByteArray()
        val text = attempt {
            Net.request(
                "POST",
                "https://api.fastcrw.com/v1/search",
                mapOf("Authorization" to "Bearer $key", "Content-Type" to "application/json"),
                body,
                15_000,
            )
        }.getOrNull() ?: return@withContext emptyList()
        parseWebHits(text)
    }

    /** The list sits in `data`, or in `data.web` when sources were asked for. */
    internal fun parseWebHits(text: String): List<WebHit> {
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return emptyList()
        val arr = when (val data = root.opt("data")) {
            is JSONArray -> data
            is JSONObject -> data.optJSONArray("web") ?: data.optJSONArray("results")
            null -> null
            else -> null
        } ?: return emptyList()
        val out = ArrayList<WebHit>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val url = item.strOrNull("url")?.takeIf { it.startsWith("http") } ?: continue
            out += WebHit(
                title = item.str("title").ifBlank { url },
                url = url,
                snippet = item.str("snippet").ifBlank { item.str("description") },
            )
        }
        return out
    }

    // ------------------------------------------------------- the AI answer

    /**
     * One answer to a plain question, from the language model the viewer
     * configured. A fastCRW key adds a little fresh web context first. Null
     * when nothing is configured or nothing answered.
     */
    suspend fun ask(prefs: Prefs, question: String): String? = withContext(Dispatchers.IO) {
        val rawEndpoint = prefs.llmEndpoint.trim().trimEnd('/')
        val endpoint = if (rawEndpoint.isNotBlank() && !rawEndpoint.contains("://")) "http://$rawEndpoint" else rawEndpoint
        val secret = prefs.llmSecret.trim()
        if (endpoint.isBlank() || secret.isBlank() || question.isBlank()) return@withContext null
        val context = webSearch(prefs, question).take(5)
        val system = buildString {
            append("You answer a person watching TV who typed a short search on a remote. ")
            append("Reply in one or two short sentences of plain text: no lists, no markdown, no links. ")
            append("If they seem to name a film or show, say what it is. ")
            if (context.isNotEmpty()) {
                append("Use these web results where they are relevant:\n")
                context.forEachIndexed { index, hit -> append("${index + 1}. ${hit.title}: ${hit.snippet}\n") }
            }
        }
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system.take(6_000)))
            .put(JSONObject().put("role", "user").put("content", question.take(500)))
        val model = prefs.llmModel.trim().ifBlank {
            val cacheKey = "$endpoint|${secret.hashCode()}"
            modelCache[cacheKey] ?: attempt { AccountCheck.models(endpoint, secret) }.getOrNull()?.firstOrNull()?.also {
                modelCache[cacheKey] = it
            } ?: return@withContext null
        }
        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("max_tokens", 120)
            .put("temperature", 0.3)
            .toString()
            .toByteArray()
        val text = attempt {
            Net.request(
                "POST",
                "$endpoint/chat/completions",
                mapOf("Authorization" to "Bearer $secret", "Content-Type" to "application/json"),
                body,
                30_000,
            )
        }.getOrNull() ?: return@withContext null
        parseAnswer(text)
    }

    internal fun parseAnswer(text: String): String? =
        runCatching {
            JSONObject(text).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.str("content")
        }.getOrNull()?.trim()?.takeIf { it.isNotBlank() }?.take(400)
}
