package com.aussie.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** One person as TMDB describes them. */
data class TmdbPerson(
    val id: Long,
    val name: String,
    val biography: String,
    val birthday: String?,
    val deathday: String?,
    val placeOfBirth: String?,
    val knownFor: String?,
    val profile: String?,
    val popularity: Double,
    val imdbId: String?,
    val wikidataId: String?,
    val instagram: String?,
    val twitter: String?,
    val alsoKnownAs: List<String>,
)

/** One title in a filmography. [type] is TMDB's "movie" or "tv". */
data class PersonCredit(
    val id: Long,
    val type: String,
    val title: String,
    val year: String,
    val poster: String?,
    val backdrop: String?,
    val character: String,
    val rating: Double,
    val popularity: Double,
    val job: String,
    val episodes: Int,
) {
    val key: String get() = "tm:$type:$id"

    /** Known-for ordering: the titles an audience would recognise first. */
    val weight: Double get() = popularity + rating * 2.0

    fun card(): TmdbCard = TmdbCard(
        id = id,
        type = type,
        title = title,
        poster = poster,
        backdrop = backdrop,
        overview = "",
        year = year,
        rating = rating,
    )
}

data class PersonImage(val url: String, val wide: Boolean, val label: String)

/** One award line, from Wikidata: won or nominated, the year, and what it was for. */
data class PersonAward(
    val name: String,
    val year: Int?,
    val forWork: String?,
    val nominated: Boolean,
)

data class PersonDetail(
    val person: TmdbPerson,
    val acting: List<PersonCredit>,
    val crew: List<PersonCredit>,
    val portraits: List<PersonImage>,
    val awards: List<PersonAward>,
) {
    /** Everything, de-duplicated, with acting first. */
    val credits: List<PersonCredit>
        get() = (acting + crew).distinctBy { it.key }

    /** The title to sit behind the hero: the best-known thing with a backdrop. */
    val heroBackdrop: String?
        get() = (acting + crew).sortedByDescending { it.weight }
            .firstOrNull { it.backdrop != null }?.backdrop

    val yearsActive: String?
        get() {
            val years = credits.mapNotNull { it.year.take(4).toIntOrNull() }
            if (years.isEmpty()) return null
            val first = years.min()
            val last = years.max()
            return if (first == last) "$first" else "$first-$last"
        }
}

data class Collaborator(val person: PersonRef, val shared: Int)

/**
 * Actor pages: TMDB for the biography and filmography, Wikidata for awards.
 *
 * TMDB has no person "similar" endpoint, so [collaborators] counts co-stars across
 * the person's best-known titles instead of inventing a similarity score.
 */
object TmdbPeople {

    private const val BASE = "https://api.themoviedb.org/3"
    private const val IMG = "https://image.tmdb.org/t/p"
    private const val WD = "https://www.wikidata.org/w/api.php"

    private fun <K, V> lruMap(max: Int): MutableMap<K, V> = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<K, V>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > max
        }
    )

    private val details = lruMap<Long, PersonDetail>(80)
    private val tagged = lruMap<Long, List<PersonImage>>(80)
    private val collaborators = lruMap<Long, List<Collaborator>>(80)

    suspend fun detail(prefs: Prefs, id: Long): PersonDetail {
        details[id]?.let { return it }
        val loaded = withContext(Dispatchers.IO) {
            val o = JSONObject(
                MetadataRepository.tmdbGet(
                    prefs,
                    "$BASE/person/$id?language=${MetadataRepository.tmdbLanguage()}" +
                        "&append_to_response=combined_credits,external_ids,images",
                ),
            )
            val ext = o.optJSONObject("external_ids")
            val person = TmdbPerson(
                id = o.optLong("id", id),
                name = o.str("name").trim().ifBlank { "Unknown" },
                biography = o.str("biography").trim(),
                birthday = o.strOrNull("birthday"),
                deathday = o.strOrNull("deathday"),
                placeOfBirth = o.strOrNull("place_of_birth"),
                knownFor = o.strOrNull("known_for_department"),
                profile = img(o.strOrNull("profile_path"), "h632"),
                popularity = o.optDouble("popularity", 0.0).takeIf { !it.isNaN() } ?: 0.0,
                imdbId = ext?.strOrNull("imdb_id")?.takeIf { it.startsWith("nm") },
                wikidataId = ext?.strOrNull("wikidata_id")?.takeIf { it.startsWith("Q") },
                instagram = ext?.strOrNull("instagram_id"),
                twitter = ext?.strOrNull("twitter_id"),
                alsoKnownAs = strings(o.optJSONArray("also_known_as"), 6),
            )
            val credits = o.optJSONObject("combined_credits")
            val acting = creditList(credits?.optJSONArray("cast"), acting = true)
            val crew = creditList(credits?.optJSONArray("crew"), acting = false)
            PersonDetail(
                person = person,
                acting = acting,
                crew = crew,
                portraits = (o.optJSONObject("images")?.optJSONArray("profiles") ?: JSONArray())
                    .let { gallery(it, wide = false) },
                awards = person.wikidataId?.let { attempt { awards(it) }.getOrDefault(emptyList()) }
                    .orEmpty(),
            )
        }
        details[id] = loaded
        return loaded
    }

    /** Portraits tagged with the person's name (posters/backdrops), loaded on demand. */
    suspend fun tagged(prefs: Prefs, id: Long): List<PersonImage> {
        tagged[id]?.let { return it }
        val loaded = withContext(Dispatchers.IO) {
            val o = JSONObject(
                MetadataRepository.tmdbGet(prefs, "$BASE/person/$id/tagged_images?page=1"),
            )
            val arr = o.optJSONArray("results") ?: JSONArray()
            (0 until arr.length()).mapNotNull { i ->
                val item = arr.optJSONObject(i) ?: return@mapNotNull null
                val url = img(item.optString("file_path"), if (item.str("image_type") == "still") "w300" else "w780") ?: return@mapNotNull null
                val media = item.optJSONObject("media")
                val label = media?.optString("title").orEmpty()
                    .ifBlank { media?.optString("name").orEmpty() }
                PersonImage(url, wide = item.optDouble("aspect_ratio", 1.0) >= 1.2, label = label)
            }.distinctBy { it.url }
        }
        tagged[id] = loaded
        return loaded
    }

    /** Co-stars shared across the person's most popular titles. */
    suspend fun collaborators(prefs: Prefs, detail: PersonDetail): List<Collaborator> {
        collaborators[detail.person.id]?.let { return it }
        val titles = detail.acting.sortedByDescending { it.weight }.distinctBy { it.key }.take(3)
        if (titles.isEmpty()) return emptyList()
        val loaded = withContext(Dispatchers.IO) {
            val seen = HashMap<Long, Pair<PersonRef, Int>>()
            for (credit in titles) {
                val o = attempt {
                    JSONObject(
                        MetadataRepository.tmdbGet(
                            prefs,
                            "$BASE/${credit.type}/${credit.id}/${if (credit.type == "tv") "aggregate_credits" else "credits"}?language=${MetadataRepository.tmdbLanguage()}",
                        ),
                    )
                }.getOrNull() ?: continue
                val cast = o.optJSONArray("cast") ?: continue
                val here = HashSet<Long>()
                for (i in 0 until cast.length()) {
                    val c = cast.optJSONObject(i) ?: continue
                    val id = c.optLong("id")
                    if (id <= 0L || id == detail.person.id || !here.add(id)) continue
                    val ref = PersonRef(
                        id = id,
                        name = c.optString("name").trim(),
                        character = c.optString("character").trim(),
                        profile = img(c.optString("profile_path"), "w185"),
                        order = c.optInt("order", i),
                    )
                    if (ref.name.isBlank()) continue
                    val prior = seen[id]
                    seen[id] = if (prior == null) ref to 1 else prior.first to prior.second + 1
                }
            }
            seen.values.sortedWith(
                compareByDescending<Pair<PersonRef, Int>> { it.second }
                    .thenBy { it.first.order },
            ).take(18).map { Collaborator(it.first, it.second) }
        }
        collaborators[detail.person.id] = loaded
        return loaded
    }

    // ---------------------------------------------------------------- parsing

    private fun creditList(array: JSONArray?, acting: Boolean): List<PersonCredit> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val type = o.str("media_type")
            if (type != "movie" && type != "tv") return@mapNotNull null
            val id = o.optLong("id")
            val title = o.str("title").ifBlank { o.str("name") }.trim()
            if (id <= 0L || title.isBlank()) return@mapNotNull null
            val date = o.str("release_date").ifBlank { o.str("first_air_date") }
            val character = if (acting) {
                o.str("character").trim()
            } else {
                o.str("job").trim().ifBlank { o.str("department").trim() }
            }
            PersonCredit(
                id = id,
                type = type,
                title = title,
                year = date.take(4),
                poster = img(o.strOrNull("poster_path"), "w342"),
                backdrop = img(o.strOrNull("backdrop_path"), "w1280"),
                character = character,
                rating = o.optDouble("vote_average", 0.0).takeIf { !it.isNaN() } ?: 0.0,
                popularity = o.optDouble("popularity", 0.0).takeIf { !it.isNaN() } ?: 0.0,
                job = o.str("job").trim(),
                episodes = o.optInt("episode_count", 0),
            )
        }.distinctBy { it.key }
    }

    private fun gallery(array: JSONArray, wide: Boolean): List<PersonImage> =
        (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val url = img(o.optString("file_path"), "h632") ?: return@mapNotNull null
            PersonImage(url, wide, "")
        }.distinctBy { it.url }

    private fun strings(array: JSONArray?, limit: Int): List<String> =
        (0 until (array?.length() ?: 0)).mapNotNull { array?.optString(it)?.trim()?.ifBlank { null } }
            .distinct().take(limit)

    private fun img(path: String?, size: String): String? =
        path?.takeIf { it.startsWith("/") }?.let { "$IMG/$size$it" }

    // --------------------------------------------------------------- awards

    private data class AwardRow(
        val award: String,
        val year: Int?,
        val work: String?,
        val nominated: Boolean,
    )

    /** Wikimedia's policy asks for an honest client name, not a browser's. */
    private val WIKIDATA_HEADERS = mapOf(
        "User-Agent" to "AUSSIE-TV/2.0 (Android TV launcher; personal use)",
    )

    /**
     * Wikidata P166 (award received) and P1411 (nominated for). Two calls: the
     * person's claims, then the labels of up to 40 award/work items.
     */
    private suspend fun awards(qid: String): List<PersonAward> {
        val entity = JSONObject(
            Net.get("$WD?action=wbgetentities&ids=$qid&props=claims&format=json", WIKIDATA_HEADERS),
        )
        val claims = entity.optJSONObject("entities")?.optJSONObject(qid)?.optJSONObject("claims")
            ?: return emptyList()
        val rows = ArrayList<AwardRow>() // award qid, year, work qid, won/nominated
        for ((property, nominated) in listOf("P166" to false, "P1411" to true)) {
            val list = claims.optJSONArray(property) ?: continue
            for (i in 0 until list.length()) {
                val claim = list.optJSONObject(i) ?: continue
                val award = claim.optJSONObject("mainsnak")?.optJSONObject("datavalue")
                    ?.optJSONObject("value")?.optString("id") ?: continue
                if (!award.startsWith("Q")) continue
                rows += AwardRow(award, yearOf(claim), workOf(claim), nominated)
            }
        }
        if (rows.isEmpty()) return emptyList()
        val ids = (rows.map { it.award } + rows.mapNotNull { it.work })
            .distinct().take(40).joinToString("|")
        val labelsJson = JSONObject(
            Net.get("$WD?action=wbgetentities&ids=$ids&props=labels&languages=en&format=json", WIKIDATA_HEADERS),
        )
        val labels = labelsJson.optJSONObject("entities") ?: JSONObject()
        fun label(id: String?): String? =
            id?.let { labels.optJSONObject(it)?.optJSONObject("labels")?.optJSONObject("en")?.optString("value") }
                ?.trim()?.ifBlank { null }
        // A win in the same year for the same work beats a nomination, so drop
        // the duplicate nomination row when Wikidata carries both.
        val won = rows.filter { !it.nominated }.map { "${it.award}|${it.year}|${it.work}" }.toSet()
        return rows.asSequence()
            .filterNot { it.nominated && "${it.award}|${it.year}|${it.work}" in won }
            .map { row ->
                val name = label(row.award) ?: return@map null
                PersonAward(
                    name = name,
                    year = row.year,
                    forWork = label(row.work),
                    nominated = row.nominated,
                )
            }
            .filterNotNull()
            .distinctBy { "${it.name}|${it.year}|${it.forWork}|${it.nominated}" }
            .sortedWith(compareBy<PersonAward> { it.nominated }.thenByDescending { it.year ?: 0 })
            .toList()
    }

    private fun yearOf(claim: JSONObject): Int? {
        val time = claim.optJSONObject("qualifiers")?.optJSONArray("P585")
            ?.optJSONObject(0)?.optJSONObject("datavalue")?.optJSONObject("value")
            ?.optString("time") ?: return null
        return time.drop(1).take(4).toIntOrNull()
    }

    private fun workOf(claim: JSONObject): String? =
        claim.optJSONObject("qualifiers")?.optJSONArray("P1686")
            ?.optJSONObject(0)?.optJSONObject("datavalue")?.optJSONObject("value")?.optString("id")
            ?.takeIf { it.startsWith("Q") }
}
