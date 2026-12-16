package com.aussie.tv.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.URL
import java.net.URLEncoder
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream

/**
 * Where a collection's titles come from. Every source is keyless and maintained by someone
 * else: Stremio's Streaming Catalogs (per service), MDBList's auto-updating lists, Cinemeta's
 * IMDb catalogs and Cinemeta search (for holidays and franchises).
 */
sealed class Src {
    /** Streaming Catalogs add-on, e.g. "nfx" Netflix. Carries country, so English is checked. */
    data class Service(val code: String) : Src()

    /** An MDBList list ("user/slug"). [intl] lists mix languages, so each title's country is checked. */
    data class Mdb(val slug: String, val intl: Boolean = false) : Src()

    /** A Cinemeta catalog ("top", "imdbRating", "year") with an optional genre, [pages] of 50. */
    data class Cine(val catalog: String, val genre: String? = null, val pages: Int = 3) : Src()

    /** Cinemeta title search: each term gives up to 20 titles. */
    data class Search(val terms: List<String>) : Src()
}

/** A title before ranking: what the sources said about it. */
private data class Raw(
    val imdb: String,
    val tmdb: Long,
    val type: String,
    val title: String,
    val year: Int,
    val poster: String?,
    val backdrop: String?,
    val overview: String,
    val rating: Double?,
    val country: String?,
    val needsCountry: Boolean,
    val fromSearch: Boolean,
)

/**
 * IMDb's own ratings (datasets.imdbws.com, refreshed daily), kept as a compact table of every
 * title with at least 100 votes. Downloaded weekly; about 4 MB in memory.
 */
object Ratings {
    private const val URL_RATINGS = "https://datasets.imdbws.com/title.ratings.tsv.gz"
    private const val MIN_VOTES = 100
    private const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
    private const val MAX_ENTRIES = 20_000_000

    private class Table(val ids: IntArray, val tenths: ByteArray, val votes: IntArray)

    private val lock = Mutex()
    @Volatile private var table = Table(IntArray(0), ByteArray(0), IntArray(0))

    val ready: Boolean get() = table.ids.isNotEmpty()

    suspend fun ensure(context: Context) = lock.withLock {
        if (ready) return@withLock
        withContext(Dispatchers.IO) {
            val file = File(context.filesDir, "imdb_ratings.bin")
            val fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < MAX_AGE_MS
            if (fresh && runCatching { read(file) }.isSuccess && ready) return@withContext
            attempt {
                val downloaded = download()
                if (downloaded.ids.isNotEmpty()) {
                    table = downloaded
                    write(file, downloaded)
                }
            }.onFailure { android.util.Log.w("Ratings", "download failed", it) }
            // A stale table still beats none.
            if (!ready && file.exists()) runCatching { read(file) }
        }
    }

    /** IMDb rating and votes, or null when the title has under 100 votes (or is unknown). */
    fun of(imdb: String?): Pair<Double, Int>? {
        val n = imdb?.removePrefix("tt")?.toIntOrNull() ?: return null
        val t = table
        val i = t.ids.binarySearch(n)
        return if (i >= 0) t.tenths[i] / 10.0 to t.votes[i] else null
    }

    private fun IntArray.binarySearch(key: Int): Int = java.util.Arrays.binarySearch(this, key)

    private suspend fun download(): Table {
        val idList = IntArrayList()
        val rateList = ByteArrayList()
        val voteList = IntArrayList()
        Net.openStream(URL_RATINGS, timeoutMs = 60_000) { raw ->
            GZIPInputStream(raw.buffered(64 * 1024)).use { gz ->
                gz.bufferedReader().useLines { lines ->
                    lines.drop(1).forEach { line ->
                        // tconst \t averageRating \t numVotes, parsed without splitting into new strings.
                        val t1 = line.indexOf('\t')
                        val t2 = line.indexOf('\t', t1 + 1)
                        if (t1 < 3 || t2 < 0) return@forEach
                        val v = parseInt(line, t2 + 1, line.length)
                        if (v < MIN_VOTES) return@forEach
                        val id = parseInt(line, 2, t1)
                        val r = parseTenths(line, t1 + 1, t2)
                        idList.add(id); rateList.add(r.toByte()); voteList.add(v)
                    }
                }
            }
        }
        // The dataset is sorted by tconst; keep it sorted for binary search either way.
        val sorted = (1 until idList.size).all { idList[it - 1] < idList[it] }
        if (sorted) {
            return Table(idList.data.copyOf(idList.size), rateList.data.copyOf(rateList.size), voteList.data.copyOf(voteList.size))
        }
        val order = (0 until idList.size).sortedBy { idList[it] }
        return Table(
            IntArray(order.size) { idList[order[it]] },
            ByteArray(order.size) { rateList[order[it]] },
            IntArray(order.size) { voteList[order[it]] },
        )
    }

    private fun write(file: File, t: Table) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { out ->
            out.writeInt(t.ids.size)
            for (i in t.ids.indices) { out.writeInt(t.ids[i]); out.writeByte(t.tenths[i].toInt()); out.writeInt(t.votes[i]) }
        }
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    private fun read(file: File) {
        val len = file.length()
        require(len >= 4L) { "truncated ratings file" }
        DataInputStream(file.inputStream().buffered()).use { inp ->
            val n = inp.readInt()
            require(n in 1..MAX_ENTRIES) { "invalid ratings count $n" }
            require(len == 4L + n.toLong() * 9L) { "ratings length mismatch" }
            val a = IntArray(n); val b = ByteArray(n); val c = IntArray(n)
            for (i in 0 until n) { a[i] = inp.readInt(); b[i] = inp.readByte(); c[i] = inp.readInt() }
            table = Table(a, b, c)
        }
    }

    private fun parseInt(s: String, from: Int, to: Int): Int {
        var n = 0
        for (i in from until to) { val d = s[i] - '0'; if (d in 0..9) n = n * 10 + d }
        return n
    }

    private fun parseTenths(s: String, from: Int, to: Int): Int {
        // "7.3" -> 73, "10.0" -> 100
        var whole = 0; var frac = 0; var seenDot = false
        for (i in from until to) {
            val c = s[i]
            if (c == '.') seenDot = true
            else if (c in '0'..'9') { if (seenDot) { frac = c - '0'; break } else whole = whole * 10 + (c - '0') }
        }
        return (whole * 10 + frac).coerceIn(0, 100)
    }

    private class IntArrayList {
        var data = IntArray(1 shl 16); var size = 0
        fun add(v: Int) { if (size == data.size) data = data.copyOf(size * 2); data[size++] = v }
        operator fun get(i: Int) = data[i]
    }

    private class ByteArrayList {
        var data = ByteArray(1 shl 16); var size = 0
        fun add(v: Byte) { if (size == data.size) data = data.copyOf(size * 2); data[size++] = v }
        operator fun get(i: Int) = data[i]
    }
}

/**
 * Collections: load every source of a row, keep English titles, rate them with IMDb, rank them
 * newest first, then best rated, then the okay ones, and drop the poorly rated and the obscure.
 */
object Collections {
    private const val SVC = "https://7a82163c306e-stremio-netflix-catalog-addon.baby-beamup.club"
    private const val CINE = "https://cinemeta-catalogs.strem.io"
    private const val CINE_V3 = "https://v3-cinemeta.strem.io"
    private const val MDB = "https://mdblist.com/lists"
    private const val POSTER = "https://images.metahub.space/poster/medium"
    private const val BACKDROP = "https://images.metahub.space/background/medium"
    const val PAGE = 50

    /** Lowest rating kept: "okay" and up. */
    private const val FLOOR = 5.5
    private const val GREAT = 7.0
    private val ENGLISH_COUNTRIES = setOf(
        "United States", "United Kingdom", "Canada", "Australia", "New Zealand", "Ireland", "USA", "UK",
    )

    @Volatile
    private var appContext: Context? = null
    private val warmScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        // Fetch the IMDb table early so the first rows are already ranked by it.
        warmScope.launch { attempt { Ratings.ensure(context.applicationContext) } }
    }

    private val net = Semaphore(8)
    private val pools = ConcurrentHashMap<String, List<TmdbCard>>()
    private val poolLocks = ConcurrentHashMap<String, Mutex>()
    private val mdbCache = ConcurrentHashMap<String, JSONArray>()
    private val countries = ConcurrentHashMap<String, String>()
    private val countryLock = Mutex()
    @Volatile private var countriesLoaded = false

    private fun <K, V> ConcurrentHashMap<K, V>.putBounded(key: K, value: V, max: Int) {
        this[key] = value
        if (size > max) {
            val excess = size - max
            val it = keys.iterator()
            var removed = 0
            while (it.hasNext() && removed < excess) {
                val k = it.next()
                if (k != key && remove(k) != null) removed++
            }
        }
    }

    /** One page of a collection, ranked. Page 1 and 2 make the row's first 100. */
    suspend fun page(shelf: Shelf, page: Int): List<TmdbCard> =
        pool(shelf).drop((page - 1).coerceAtLeast(0) * PAGE).take(PAGE)

    /** The whole ranked collection (cached for the session when non-empty). */
    suspend fun pool(shelf: Shelf): List<TmdbCard> {
        val id = poolId(shelf)
        pools[id]?.let { return it }
        return poolLocks.getOrPut(id) { Mutex() }.withLock {
            pools[id] ?: build(shelf).also { if (it.isNotEmpty()) pools.putBounded(id, it, 64) }
        }
    }

    fun cached(shelf: Shelf): List<TmdbCard>? = pools[poolId(shelf)]

    /** Rows with the same sources (a holiday row and its seasonal copy) share one pool. */
    private fun poolId(shelf: Shelf) = shelf.type + shelf.src.toString()

    private suspend fun build(shelf: Shelf): List<TmdbCard> = withContext(Dispatchers.IO) {
        appContext?.let { ctx -> withTimeoutOrNull(45_000) { Ratings.ensure(ctx) } }
        loadCountries()
        val raws = coroutineScope {
            shelf.src.map { src -> async { attempt { load(src, shelf.type) }.getOrElse { emptyList() } } }.awaitAll()
        }.flatten()
        // One entry per title: prefer the richest record (one with a country and artwork).
        val merged = LinkedHashMap<String, Raw>()
        for (r in raws) {
            val old = merged[r.imdb]
            merged[r.imdb] = if (old == null) r else old.copy(
                tmdb = if (old.tmdb > 0) old.tmdb else r.tmdb,
                poster = old.poster ?: r.poster,
                backdrop = old.backdrop ?: r.backdrop,
                overview = old.overview.ifBlank { r.overview },
                rating = old.rating ?: r.rating,
                country = old.country ?: r.country,
                needsCountry = old.needsCountry && r.needsCountry,
                fromSearch = old.fromSearch && r.fromSearch,
            )
        }
        resolveCountries(merged.values.filter { it.country == null && it.needsCountry })
        rank(merged.values.mapNotNull { r ->
            val country = r.country ?: countries[r.imdb]
            if (country != null) {
                if (country.substringBefore(',').trim() !in ENGLISH_COUNTRIES) return@mapNotNull null
            } else if (r.needsCountry) {
                return@mapNotNull null
            }
            r
        })
    }

    /** Newest first, then best rated, then okay; poorly rated and obscure titles are dropped. */
    private fun rank(items: Collection<Raw>): List<TmdbCard> {
        val year = Calendar.getInstance().get(Calendar.YEAR)
        data class Scored(val raw: Raw, val rating: Double?, val votes: Int, val tier: Int)
        val scored = items.mapNotNull { r ->
            val imdb = Ratings.of(r.imdb)
            val rating = imdb?.first ?: r.rating?.takeIf { it > 0 }
            val votes = imdb?.second ?: 0
            val newest = r.year >= year - 1 && r.year <= year
            when {
                r.year > year -> null                                   // not out yet
                rating != null && rating < FLOOR -> null                // poorly rated
                // Without the IMDb table, unrated list titles stay (ranked last) rather than vanish.
                rating == null && (!newest || r.fromSearch) && (Ratings.ready || r.fromSearch) -> null  // obscure
                newest -> Scored(r, rating, votes, 0)
                rating != null && rating >= GREAT -> Scored(r, rating, votes, 1)
                else -> Scored(r, rating, votes, 2)
            }
        }
        return scored.sortedWith(
            compareBy<Scored> { it.tier }
                .thenByDescending { if (it.tier == 0) it.raw.year else 0 }
                .thenByDescending { it.rating ?: 0.0 }
                .thenByDescending { it.votes },
        ).map { s ->
            val r = s.raw
            TmdbCard(
                // Titles without a TMDB id get a stable negative one from their IMDb number.
                id = if (r.tmdb > 0) r.tmdb else -(r.imdb.removePrefix("tt").toLongOrNull()?.takeIf { it > 0L }
                    ?: kotlin.math.abs(r.imdb.hashCode().toLong()).coerceAtLeast(1L)),
                type = r.type,
                title = r.title,
                poster = r.poster ?: "$POSTER/${r.imdb}/img",
                backdrop = r.backdrop ?: "$BACKDROP/${r.imdb}/img",
                overview = r.overview,
                year = if (r.year > 0) r.year.toString() else "",
                rating = s.rating ?: 0.0,
                imdbId = r.imdb,
            )
        }.distinctBy { it.key }
    }

    // ---- sources ----

    private suspend fun load(src: Src, type: String): List<Raw> = when (src) {
        is Src.Service -> metas(get("$SVC/catalog/${cineType(type)}/${src.code}.json"), type, search = false)
        is Src.Cine -> coroutineScope {
            (0 until src.pages).map { p ->
                async {
                    val extra = listOfNotNull(
                        src.genre?.let { "genre=" + URLEncoder.encode(it, "UTF-8") },
                        (p * 50).takeIf { it > 0 }?.let { "skip=$it" },
                    ).joinToString("&")
                    val url = "$CINE/${src.catalog}/catalog/${cineType(type)}/${src.catalog}" +
                        (if (extra.isEmpty()) "" else "/$extra") + ".json"
                    attempt { metas(get(url), type, search = false) }.getOrElse { emptyList() }
                }
            }.awaitAll().flatten()
        }
        is Src.Search -> coroutineScope {
            src.terms.map { term ->
                async {
                    val url = "$CINE_V3/catalog/${cineType(type)}/top/search=" + URLEncoder.encode(term, "UTF-8") + ".json"
                    attempt { metas(get(url), type, search = true) }.getOrElse { emptyList() }
                }
            }.awaitAll().flatten()
        }
        is Src.Mdb -> mdb(src, type)
    }

    private fun metas(body: String, type: String, search: Boolean): List<Raw> {
        val arr = JSONObject(body).optJSONArray("metas") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val imdb = o.str("imdb_id").ifBlank { o.str("id") }.takeIf { it.startsWith("tt") }
                ?: return@mapNotNull null
            Raw(
                imdb = imdb,
                tmdb = o.optLong("moviedb_id"),
                type = type,
                title = o.str("name").ifBlank { return@mapNotNull null },
                year = o.str("releaseInfo").ifBlank { o.str("year") }.take(4).toIntOrNull() ?: 0,
                poster = o.strOrNull("poster"),
                backdrop = o.strOrNull("background"),
                overview = o.str("description"),
                rating = o.str("imdbRating").toDoubleOrNull(),
                country = o.strOrNull("country"),
                needsCountry = true,
                fromSearch = search,
            )
        }
    }

    private suspend fun mdb(src: Src.Mdb, type: String): List<Raw> {
        val arr = mdbCache[src.slug] ?: JSONArray(get("$MDB/${src.slug}/json")).also { mdbCache.putBounded(src.slug, it, 64) }
        val want = if (type == "tv") "show" else "movie"
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            if (o.str("mediatype") != want) return@mapNotNull null
            val imdb = o.str("imdb_id").takeIf { it.startsWith("tt") } ?: return@mapNotNull null
            Raw(
                imdb = imdb,
                tmdb = o.optLong("id"),
                type = type,
                title = o.str("title").ifBlank { return@mapNotNull null },
                year = o.optInt("release_year"),
                poster = null,
                backdrop = null,
                overview = "",
                rating = null,
                country = null,
                needsCountry = src.intl,
                fromSearch = false,
            )
        }
    }

    private suspend fun get(url: String): String = net.withPermit {
        Net.get(url, mapOf("User-Agent" to "Mozilla/5.0 (Linux; Android 11) AndroidTV"), timeoutMs = 25_000)
    }

    private fun cineType(type: String) = if (type == "tv") "series" else "movie"

    // ---- countries for mixed-language lists, looked up once and kept on disk ----

    private fun countryFile(): File? = appContext?.let { File(it.filesDir, "title_countries.tsv") }

    private suspend fun loadCountries() {
        if (countriesLoaded) return
        countryLock.withLock {
            if (countriesLoaded) return@withLock
            val file = countryFile() ?: return@withLock
            val ok = runCatching {
                if (file.exists()) {
                    file.forEachLine { line ->
                        val tab = line.indexOf('\t')
                        if (tab > 0) {
                            val value = line.substring(tab + 1).trim()
                            // Ignore blank/"null" entries written by older builds so titles can recover.
                            if (value.isNotEmpty() && !value.equals("null", ignoreCase = true)) {
                                countries[line.substring(0, tab)] = value
                            }
                        }
                    }
                }
            }.isSuccess
            if (ok) countriesLoaded = true
        }
    }

    private suspend fun resolveCountries(items: List<Raw>) {
        val todo = items.filter { !countries.containsKey(it.imdb) }
            .sortedByDescending { it.year }
            .take(200)
        if (todo.isEmpty()) return
        val found = coroutineScope {
            todo.map { r ->
                async {
                    val type = if (r.type == "tv") "series" else "movie"
                    val result = attempt {
                        JSONObject(get("$CINE_V3/meta/$type/${r.imdb}.json"))
                            .optJSONObject("meta")?.strOrNull("country").orEmpty()
                    }
                    // Never persist failed/cancelled lookups: only a real server answer is cached.
                    if (result.isSuccess) r.imdb to result.getOrNull().orEmpty() else null
                }
            }.awaitAll().filterNotNull()
        }
        if (found.isEmpty()) return
        countryLock.withLock {
            val lines = StringBuilder()
            for ((imdb, country) in found) {
                if (country.isNotBlank()) {
                    countries[imdb] = country
                    lines.append(imdb).append('\t').append(country.replace('\n', ' ')).append('\n')
                }
            }
            if (lines.isNotEmpty()) runCatching { countryFile()?.appendText(lines.toString()) }
        }
    }

    // ---- the catalogue ----

    private fun mdb(vararg slugs: String) = slugs.map { Src.Mdb(it) }
    private fun intl(vararg slugs: String) = slugs.map { Src.Mdb(it, intl = true) }
    private fun search(vararg terms: String) = Src.Search(terms.toList())

    private val thisYear get() = Calendar.getInstance().get(Calendar.YEAR).toString()

    /** A holiday and how to find its date in a given year. */
    private data class Holiday(val key: String, val title: String, val date: (Int) -> LocalDate, val movie: List<Src>, val tv: List<Src>)

    private fun fixed(month: Int, day: Int): (Int) -> LocalDate = { year -> LocalDate.of(year, month, day) }

    /** The first Monday of a month: how Queensland sets Labour Day (May) and King's Birthday (October). */
    private fun firstMonday(month: Int): (Int) -> LocalDate =
        { year -> LocalDate.of(year, month, 1).with(TemporalAdjusters.firstInMonth(DayOfWeek.MONDAY)) }

    /** Easter Sunday, anonymous Gregorian algorithm. Correct for 1583 onward. */
    private fun easterSunday(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = ((h + l - 7 * m + 114) % 31) + 1
        return LocalDate.of(year, month, day)
    }

    /**
     * The major Queensland public holidays (qld.gov.au), plus Halloween. Boxing Day rides
     * with Christmas and Good Friday with Easter, so each holiday gets one row.
     */
    private val HOLIDAYS = listOf(
        Holiday(
            "newyear", "New Year's", fixed(1, 1),
            movie = listOf(search("new year", "new year's eve", "midnight", "countdown", "party", "auld lang syne")),
            tv = listOf(search("new year", "party")),
        ),
        Holiday(
            "australiaday", "Australia Day", fixed(1, 26),
            movie = listOf(search("australia", "aussie", "outback", "crocodile dundee", "the castle", "kangaroo", "sydney", "melbourne", "queensland", "the dish")),
            tv = listOf(search("australia", "aussie", "outback", "sydney", "melbourne", "queensland")),
        ),
        Holiday(
            "easter", "Easter", { year -> easterSunday(year) },
            movie = listOf(search("easter", "bunny", "resurrection", "the passion", "jesus", "risen", "the ten commandments", "hop")),
            tv = listOf(search("jesus", "bible", "easter")),
        ),
        Holiday(
            "anzac", "Anzac Day", fixed(4, 25),
            movie = listOf(search("gallipoli", "anzac", "kokoda", "danger close", "the lighthorsemen", "hacksaw ridge", "beneath hill 60", "tobruk", "war")),
            tv = listOf(search("anzac", "gallipoli", "war", "the pacific")),
        ),
        Holiday(
            "labour", "Labour Day", firstMonday(5),
            movie = listOf(search("union", "strike", "workers", "miners", "made in dagenham", "norma rae", "pride", "the full monty", "billy elliot", "erin brockovich")),
            tv = listOf(search("workers", "miners", "factory", "union")),
        ),
        Holiday(
            "kings", "King's Birthday", firstMonday(10),
            movie = listOf(search("the king's speech", "king", "queen", "royal", "prince", "princess", "monarch", "victoria")),
            tv = listOf(search("the crown", "royal", "king", "queen")),
        ),
        Holiday(
            "halloween", "Halloween", fixed(10, 31),
            movie = listOf(search("halloween", "hocus pocus", "haunted", "witch", "ghost", "vampire", "zombie", "monster", "pumpkin", "trick r treat", "addams", "scream")),
            tv = listOf(search("halloween", "haunted", "witch", "ghost", "vampire", "zombie", "monster")),
        ),
        Holiday(
            "christmas", "Christmas", fixed(12, 25),
            movie = mdb("hdlists/christmas-movies", "jbeasley74/christmas-movies", "paperarmour/christmas-kids-movies") +
                search("christmas", "santa", "grinch", "holiday", "elf", "north pole", "mistletoe", "snow"),
            tv = listOf(search("christmas", "santa", "holiday", "winter")),
        ),
    )

    /** Days until a holiday's next date (0 on the day). [today] is injectable for tests. */
    private fun daysUntil(h: Holiday, today: LocalDate): Int {
        val next = h.date(today.year).let { if (it.isBefore(today)) h.date(today.year + 1) else it }
        return ChronoUnit.DAYS.between(today, next).toInt()
    }

    /** The section of each shelf, in screen order. */
    const val TOP = "Top Picks"
    const val HOLIDAY = "Holidays"
    const val NETWORKS = "Channels & Networks"
    const val FRANCHISES = "Franchises"
    const val GENRES = "Genres"
    const val DECADES = "Decades"

    /** Shelves grouped into named sections, in display order. */
    fun sections(type: String, today: LocalDate = LocalDate.now()): List<ShelfSection> =
        shelves(type, today).groupBy { it.section }.map { (title, rows) -> ShelfSection(title, rows) }

    fun shelves(type: String, today: LocalDate = LocalDate.now()): List<Shelf> {
        val tv = type == "tv"
        fun s(key: String, title: String, section: String, vararg src: Any): Shelf = Shelf(
            key = "$type:$key", title = title, type = type, path = "", section = section,
            src = src.flatMap { if (it is List<*>) it.filterIsInstance<Src>() else listOf(it as Src) },
        )
        val holidays = HOLIDAYS.sortedBy { daysUntil(it, today) }
            .filter { if (tv) it.tv.isNotEmpty() else it.movie.isNotEmpty() }
            .map { h -> s("h:${h.key}", "${h.title} ${if (tv) "Shows" else "Movies"}", HOLIDAY, if (tv) h.tv else h.movie) }
        // The holiday coming up (within six weeks) also gets a full row near the top.
        val seasonal = HOLIDAYS.sortedBy { daysUntil(it, today) }.firstOrNull { daysUntil(it, today) <= 42 && (if (tv) it.tv else it.movie).isNotEmpty() }
            ?.let { h -> s("season:${h.key}", "${h.title} ${if (tv) "Shows" else "Movies"}", TOP, if (tv) h.tv else h.movie) }

        return if (tv) listOfNotNull(
            s("trending", "Trending Now", TOP, intl("snoak/trakt-s-trending-shows", "snoak/netflix-top-10-shows"), Src.Cine("top", pages = 2)),
            s("new", "New Shows", TOP, intl("snoak/latest-tv-shows", "linaspurinis/best-new-shows"), Src.Cine("year", thisYear, 2)),
            seasonal,
            s("top", "Top Rated", TOP, intl("snoak/imdb-top-250-shows"), Src.Cine("imdbRating", pages = 3)),

            s("netflix", "Netflix", NETWORKS, Src.Service("nfx"), intl("snoak/latest-netflix-tv-shows", "garycrawfordgc/netflix-shows")),
            s("max", "HBO Max", NETWORKS, Src.Service("hbm"), intl("snoak/latest-max-tv-shows", "garycrawfordgc/hbo-shows")),
            s("disney", "Disney+", NETWORKS, Src.Service("dnp"), intl("snoak/latest-disney-plus-tv-shows", "garycrawfordgc/disney-shows")),
            s("prime", "Prime Video", NETWORKS, Src.Service("amp"), intl("snoak/latest-amazon-prime-tv-shows", "garycrawfordgc/amazon-prime-shows")),
            s("apple", "Apple TV+", NETWORKS, Src.Service("atp"), intl("snoak/latest-apple-tv-plus-tv-shows")),
            s("paramount", "Paramount+", NETWORKS, Src.Service("pmp"), intl("snoak/latest-paramount-plus-tv-shows")),
            s("peacock", "Peacock", NETWORKS, Src.Service("pcp"), intl("red5/on-peacock-tv-shows")),
            s("hulu", "Hulu", NETWORKS, Src.Service("hlu"), intl("garycrawfordgc/hulu-shows")),
            s("bbc", "BBC", NETWORKS, Src.Service("bbc"), mdb("garycrawfordgc/bbc-shows")),
            s("itv", "ITVX", NETWORKS, Src.Service("itv")),
            s("channel4", "Channel 4", NETWORKS, mdb("garycrawfordgc/channel-4-shows")),
            s("abc", "ABC", NETWORKS, mdb("shaunatkins11/abc-tv")),
            s("adultswim", "Adult Swim", NETWORKS, mdb("rip/cartoon-networks-adult-swim")),
            s("skyshowtime", "SkyShowtime", NETWORKS, Src.Service("sst")),
        ) + holidays + listOf(
            s("c:mcu", "Marvel Cinematic Universe", FRANCHISES, mdb("rip/marvel-cinematic-universe-mcu-in-universe-chronological-order"), search("marvel")),
            s("c:starwars", "Star Wars", FRANCHISES, mdb("andyhawks/universe-star-wars-complete"), search("star wars")),
            s("c:startrek", "Star Trek", FRANCHISES, search("star trek")),
            s("c:dc", "DC", FRANCHISES, search("batman", "superman", "dc", "gotham", "flash")),
            s("c:truecrime", "True Crime", FRANCHISES, intl("an-kah/best-true-crime-shows")),
            s("c:mini", "Miniseries", FRANCHISES, intl("snoak/latest-miniseries")),

            s("g:crime", "Crime", GENRES, mdb("garycrawfordgc/crime-shows"), Src.Cine("top", "Crime")),
            s("g:drama", "Drama", GENRES, mdb("garycrawfordgc/drama-shows"), Src.Cine("top", "Drama")),
            s("g:comedy", "Comedy", GENRES, mdb("garycrawfordgc/comedy-shows"), Src.Cine("top", "Comedy")),
            s("g:scifi", "Sci-Fi", GENRES, mdb("garycrawfordgc/sci-fi-shows"), Src.Cine("top", "Sci-Fi")),
            s("g:horror", "Horror", GENRES, mdb("garycrawfordgc/horror-shows"), intl("snoak/latest-horror-shows"), Src.Cine("top", "Horror")),
            s("g:mystery", "Mystery", GENRES, Src.Cine("top", "Mystery", 4)),
            s("g:action", "Action & Adventure", GENRES, Src.Cine("top", "Action", 4)),
            s("g:reality", "Reality", GENRES, Src.Cine("top", "Reality-TV", 4)),
            s("g:animation", "Animation", GENRES, Src.Cine("top", "Animation", 4)),
            s("g:kids", "Kids", GENRES, mdb("kylemillican/kids-cartoon-shows"), intl("tvgeniekodi/trending-kids-tv-shows"), Src.Cine("top", "Family")),
            s("g:docs", "Documentary", GENRES, intl("snoak/latest-documentary-tv-shows"), Src.Cine("top", "Documentary")),
        ) else listOfNotNull(
            s("trending", "Trending Now", TOP, intl("snoak/trending-movies", "snoak/netflix-top-10-movies"), Src.Cine("top", pages = 2)),
            s("new", "New Releases", TOP, intl("snoak/latest-movies-digital-release", "linaspurinis/latest-releases"), Src.Cine("year", thisYear, 2)),
            seasonal,
            s("top", "Top Rated", TOP, intl("snoak/imdb-top-250-movies"), Src.Cine("imdbRating", pages = 3)),

            s("netflix", "Netflix", NETWORKS, Src.Service("nfx"), intl("snoak/latest-netflix-movies", "garycrawfordgc/netflix-movies")),
            s("max", "HBO Max", NETWORKS, Src.Service("hbm"), intl("snoak/latest-max-movies")),
            s("disney", "Disney+", NETWORKS, Src.Service("dnp"), intl("snoak/latest-disney-plus-movies", "garycrawfordgc/disney-movies")),
            s("prime", "Prime Video", NETWORKS, Src.Service("amp"), intl("snoak/latest-amazon-prime-movies", "garycrawfordgc/amazon-prime-movies")),
            s("apple", "Apple TV+", NETWORKS, Src.Service("atp"), intl("snoak/latest-apple-tv-plus-movies")),
            s("paramount", "Paramount+", NETWORKS, Src.Service("pmp"), intl("snoak/latest-paramount-plus-movies")),
            s("peacock", "Peacock", NETWORKS, Src.Service("pcp")),
            s("hulu", "Hulu", NETWORKS, Src.Service("hlu"), intl("garycrawfordgc/hulu-movies")),
            s("hallmark", "Hallmark", NETWORKS, mdb("SynAcksHM/hallmark", "coltonc18/hallmark-christmas", "coreyh047/hallmark-christmas")),
            s("lifetime", "Lifetime", NETWORKS, mdb("shookydooky/lifetime-movies")),
            s("bbc", "BBC", NETWORKS, Src.Service("bbc")),
            s("itv", "ITVX", NETWORKS, Src.Service("itv")),
            s("skyshowtime", "SkyShowtime", NETWORKS, Src.Service("sst")),
        ) + holidays + listOf(
            s("c:mcu", "Marvel Cinematic Universe", FRANCHISES, mdb("rip/marvel-cinematic-universe-mcu-in-universe-chronological-order", "dhun_nuniden/marvel-cinematic-universe-mcu")),
            s("c:starwars", "Star Wars", FRANCHISES, mdb("andyhawks/universe-star-wars-complete"), search("star wars")),
            s("c:bond", "James Bond 007", FRANCHISES, mdb("hdlists/james-bond-movies", "andyhawks/universe-james-bond")),
            s("c:potter", "Wizarding World", FRANCHISES, mdb("thebirdod/harry-potter-collection"), search("harry potter", "fantastic beasts")),
            s("c:lotr", "Middle-earth", FRANCHISES, mdb("nobnobz/collection-the-lord-of-the-rings-universe"), search("lord of the rings", "hobbit")),
            s("c:dc", "DC", FRANCHISES, mdb("jarvis-5553408/dc-extended-universe"), search("batman", "superman", "justice league", "joker", "wonder woman")),
            s("c:fast", "Fast & Furious", FRANCHISES, search("fast furious", "fast and the furious", "hobbs")),
            s("c:mi", "Mission: Impossible", FRANCHISES, search("mission impossible")),
            s("c:wick", "John Wick", FRANCHISES, mdb("inshanemagic/john-wick-universe")),
            s("c:jurassic", "Jurassic Park", FRANCHISES, search("jurassic")),
            s("c:startrek", "Star Trek", FRANCHISES, mdb("csmith1210/star-trek-chronological-order"), search("star trek")),
            s("c:pixar", "Pixar", FRANCHISES, mdb("hdlists/pixar-movie-collection")),
            s("c:dreamworks", "DreamWorks Animation", FRANCHISES, mdb("hdlists/dreamworks-movie-collection", "vancityguy/dreamworks-animation")),
            s("c:disneyanim", "Disney Animation", FRANCHISES, mdb("tubeman/walt-disney-animation-studios")),

            s("g:action", "Action", GENRES, intl("snoak/action-movies"), mdb("hdlists/latest-hd-action-movies-from-1980-to-today"), Src.Cine("top", "Action")),
            s("g:comedy", "Comedy", GENRES, intl("snoak/comedy-movies"), mdb("hdlists/comedy-movies-2001-2020"), Src.Cine("top", "Comedy")),
            s("g:horror", "Horror", GENRES, intl("snoak/horror-movies", "snoak/latest-horror-movies"), mdb("hdlists/latest-hd-horror-movies-top-rated-from-1980-to-today"), Src.Cine("top", "Horror")),
            s("g:thriller", "Thriller", GENRES, Src.Cine("top", "Thriller", 4)),
            s("g:scifi", "Sci-Fi & Fantasy", GENRES, mdb("hdlists/latest-hd-fantasy-sci-fi-movies-top-rated-from-1980-to-today"), Src.Cine("top", "Sci-Fi")),
            s("g:crime", "Crime", GENRES, mdb("hdlists/latest-hd-crime-movies-top-rated-from-1980-to-today"), Src.Cine("top", "Crime")),
            s("g:mystery", "Mystery", GENRES, mdb("hdlists/latest-hd-mystery-movies-top-rated-from-1980-to-today"), Src.Cine("top", "Mystery")),
            s("g:drama", "Drama", GENRES, mdb("hdlists/latest-hd-drama-movies-from-1980-to-today"), Src.Cine("top", "Drama")),
            s("g:romance", "Romance", GENRES, mdb("hdlists/romantic-comedies-rotten-tomatoes-top-rated"), Src.Cine("top", "Romance", 4)),
            s("g:family", "Family & Kids", GENRES, intl("snoak/trending-kids-movies"), mdb("hdlists/latest-hd-family-movies-top-rated-from-1980-to-today"), Src.Cine("top", "Family")),
            s("g:animation", "Animation", GENRES, mdb("a9s2w5/all-animated-movies-for-kids", "hdlists/latest-hd-animated-movies-from-1980-to-today"), Src.Cine("top", "Animation")),
            s("g:docs", "Documentary", GENRES, intl("snoak/latest-documentary-movies"), Src.Cine("top", "Documentary")),
            s("g:war", "War", GENRES, Src.Cine("top", "War", 4)),
            s("g:western", "Western", GENRES, Src.Cine("top", "Western", 4)),
            s("g:history", "History", GENRES, Src.Cine("top", "History", 4)),

            s("d:2010s", "2010s", DECADES, mdb("snoak/top-2010s-movies")),
            s("d:2000s", "2000s", DECADES, mdb("snoak/top-2000s-movies")),
            s("d:1990s", "1990s", DECADES, mdb("snoak/top-1990s-movies")),
            s("d:80s90s", "80s & 90s Nostalgia", DECADES, mdb("hdlists/nostalgiac-movies-from-the-80s-90s")),
        )
    }
}
