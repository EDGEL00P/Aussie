package com.aussie.tv.data

import java.util.Locale

/**
 * One deterministic search engine shared by every vertical. No models, no
 * embeddings, no network calls here: just normalization, banded matching,
 * local edit distance and rank fusion. Everything runs on device.
 *
 * The pipeline follows three ideas that work well without learned ranking:
 *  - match strength is a band (exact > prefix > word start > substring >
 *    subsequence > acronym > fuzzy), so a strong match kind always outranks a
 *    weaker one;
 *  - fuzzy matching is a cheap pre-filter plus a local (Smith-Waterman style)
 *    Levenshtein computation, gated so short queries do not explode the result
 *    set;
 *  - results from independent sources are merged by rank (Reciprocal Rank
 *    Fusion), because raw scores from different sources are incomparable.
 */
object SearchText {

    // Higher band always beats a lower band, whatever the weights did.
    const val BAND_NONE = 0
    const val BAND_FUZZY = 20
    const val BAND_ACRONYM = 30
    const val BAND_SUBSEQUENCE = 40
    const val BAND_SUBSTRING = 60
    const val BAND_WORD_START = 80
    const val BAND_PREFIX = 90
    const val BAND_EXACT = 100

    /** A searchable field with a relative importance. Aliases beat package ids. */
    data class Field(val text: String, val weight: Double = 1.0)

    data class Match(val score: Double, val band: Int)

    data class Ranked<out T>(val value: T, val score: Double, val band: Int, val rank: Int)

    /** Rule-based vertical routing. No classifier, just keyword rules. */
    enum class Intent { APPS, CHANNELS, LIBRARY, MOVIES, WEATHER, YOUTUBE, STREAMS, WEB }

    private val BRACKETS = Regex("""[\(\[][^\)\]]*[\)\]]""")

    private val RELEASE_NOISE = Regex(
        """(?i)\b(2160p|1080p|720p|480p|bluray|bdrip|webrip|web-?dl|hdtv|x264|x265|hevc|aac|ddp5\.1|dd\+?5\.1|remux|proper|repack|extended|uncut|complete|batch|hldr|hdr|xvid)\b""",
    )

    private val EPISODE = Regex(
        """(?i)(?:s|season\s*)\d{1,2}\s*e(?:pisode\s*)?\d{1,3}|\b\d{1,2}x\d{1,3}\b""",
    )

    private val COMBINING_MARKS = Regex("""\p{M}+""")
    private val NON_ALNUM = Regex("""[^\p{L}\p{N}]+""")
    private val IMDb = Regex("""tt\d+""")
    // Require a real alphabetic 2+ char TLD and no whitespace so "E.T.", "S.W.A.T.", and "3.10 to Yuma" are never URLs.
    private val DOMAIN = Regex(
        """^(?:https?://)?(?:www\.)?([a-z0-9-]+(?:\.[a-z0-9-]+)*\.[a-z]{2,24})(?::\d{1,5})?(?:/\S*)?$""",
        RegexOption.IGNORE_CASE,
    )

    private val STEM_KEEP = setOf("series", "species")
    private val STEM_EXCEPTIONS = setOf("cookies", "zombies", "rookies", "indies", "oldies")

    /**
     * Conservative terminology groups. A query in one form also matches the
     * other forms, which is the classic synonym/terminology-mapping technique.
     */
    private val SYNONYM_GROUPS = listOf(
        setOf("movie", "film", "flick", "cinema"),
        setOf("show", "series", "tv", "television"),
        setOf("youtube", "tube"),
        setOf("weather", "forecast"),
        setOf("stream", "torrent", "watch", "find"),
    )

    /** Canonical comparison form: Unicode/accent-folded, case-folded, punctuation-flattened, lightly stemmed. */
    fun normalize(value: String, releaseNoise: Boolean = false): String {
        var s = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFD)
            .replace(COMBINING_MARKS, "")
            .lowercase(Locale.US)
            .replace('&', ' ')
        s = s.replace(BRACKETS, " ")
        if (releaseNoise) {
            s = s.replace(RELEASE_NOISE, " ").replace(EPISODE, " ")
        }
        return stem(s.replace(NON_ALNUM, " ").trim())
    }

    private fun stem(value: String): String = value
        .split(' ')
        .joinToString(" ") { word ->
            when {
                word in STEM_KEEP -> word
                word == "movies" -> "movie"
                word in STEM_EXCEPTIONS -> word.dropLast(1)
                word.length > 5 && word.endsWith("ies") -> word.dropLast(3) + "y"
                word.length > 4 && word.endsWith("sses") -> word.dropLast(2)
                word.length > 4 && word.endsWith('s') && !word.endsWith("ss") -> word.dropLast(1)
                else -> word
            }
        }

    /**
     * Readable phrase sent to remote APIs. Release tags and episode numbers are
     * stripped, but case and spaces are kept so the query stays human.
     */
    private val DOTS_UNDERSCORES = Regex("""[._]+""")
    private val MULTI_SPACE = Regex("""\s{2,}""")

    fun searchPhrase(raw: String): String = raw.trim()
        .replace(BRACKETS, " ")
        .replace(RELEASE_NOISE, " ")
        .replace(EPISODE, " ")
        .replace(DOTS_UNDERSCORES, " ")
        .replace(MULTI_SPACE, " ")
        .trim()
        .take(120)

    fun imdbId(raw: String): String? = IMDb.find(raw)?.value

    fun isUrl(raw: String): Boolean =
        raw.startsWith("http://", true) || raw.startsWith("https://", true)

    fun domain(raw: String): String? = DOMAIN.find(raw.trim())?.groupValues?.getOrNull(1)

    /** Normalized query plus a few terminology variants, capped to keep matching cheap. */
    fun variants(raw: String): List<String> {
        val base = normalize(raw, releaseNoise = true)
        if (base.isEmpty()) return emptyList()
        val words = base.split(' ')
        val out = LinkedHashSet<String>()
        out.add(base)
        for (group in SYNONYM_GROUPS) {
            if (words.none { it in group }) continue
            for (synonym in group) {
                out.add(words.joinToString(" ") { if (it in group) synonym else it })
            }
            if (out.size >= 8) break
        }
        return out.take(8).toList()
    }

    fun acronym(value: String): String = normalize(value)
        .split(' ')
        .mapNotNull { it.firstOrNull() }
        .joinToString("")

    /** Best band and score over all normalized query variants. */
    fun match(query: String, candidate: String): Match = matchVariants(variants(query), candidate)

    private fun matchVariants(queryVariants: List<String>, candidateRaw: String): Match {
        val candidate = normalize(candidateRaw, releaseNoise = true)
        if (candidate.isEmpty() || queryVariants.isEmpty()) return Match(0.0, BAND_NONE)
        var best = Match(0.0, BAND_NONE)
        for (variant in queryVariants) {
            val next = matchOne(variant, candidate)
            if (next.score > best.score) best = next
        }
        return best
    }

    private fun matchOne(q: String, c: String): Match {
        val cWords = c.split(' ')
        val qWords = q.split(' ')
        val qCompact = q.replace(" ", "")
        val cCompact = c.replace(" ", "")
        val band = when {
            c == q || (qCompact.length >= 4 && cCompact == qCompact) -> BAND_EXACT
            c.startsWith(q) || (qCompact.length >= 4 && cCompact.startsWith(qCompact)) -> BAND_PREFIX
            cWords.any { it.startsWith(q) } ||
                (qWords.size >= 2 && qWords.all { qw -> cWords.any { cw -> cw.startsWith(qw) } }) -> BAND_WORD_START
            c.contains(q) || (qCompact.length >= 4 && cCompact.contains(qCompact)) -> BAND_SUBSTRING
            // Subsequence on very short queries matches nearly everything.
            q.length >= 3 && isSubsequence(q, c) -> BAND_SUBSEQUENCE
            q.length >= 2 -> {
                val acro = acronym(c)
                if (acro == q || acro.startsWith(q)) BAND_ACRONYM else BAND_NONE
            }
            else -> BAND_NONE
        }
        if (band != BAND_NONE) {
            // Tiny tie-break inside a band; the band itself still decides order.
            val penalty = ((c.length - q.length).coerceAtLeast(0) * 0.02).coerceAtMost(5.0)
            return Match(band - penalty, band)
        }
        // Fuzzy matching on 1-2 character queries matches almost everything; gate at 3+.
        if (q.length < 3) return Match(0.0, BAND_NONE)
        // Two edits on a four-character query is a 50% match: too loose.
        val maxDistance = if (q.length <= 4) 1 else 2
        val distance = localEditDistance(q, c, maxDistance)
        return if (distance <= maxDistance) {
            Match((BAND_FUZZY + maxDistance - distance).toDouble(), BAND_FUZZY)
        } else Match(0.0, BAND_NONE)
    }

    private fun isSubsequence(q: String, c: String): Boolean {
        var index = 0
        for (ch in c) {
            if (index < q.length && ch == q[index]) index++
            if (index == q.length) return true
        }
        return false
    }

    /**
     * Local Levenshtein: the first row stays zero (a match may start anywhere,
     * like Smith-Waterman) and the score is the minimum of the last row, so
     * "mike" vs "hi mcke!" is one edit rather than four. Adjacent transpositions
     * ("teh") cost one, which covers the common keyboard slip.
     */
    fun localEditDistance(query: String, target: String, maxDistance: Int): Int {
        val q = query.lowercase(Locale.US)
        val t = target.lowercase(Locale.US)
        if (q.isEmpty()) return 0
        if (q == t) return 0
        // A local match may start anywhere, so a much longer target is fine;
        // only a target too short to contain the query can be rejected.
        if (t.length + maxDistance < q.length) return maxDistance + 1

        val n = q.length
        val m = t.length
        val d = Array(n + 1) { IntArray(m + 1) }
        for (i in 1..n) d[i][0] = i

        for (i in 1..n) {
            var rowMin = Int.MAX_VALUE
            for (j in 1..m) {
                val cost = if (q[i - 1] == t[j - 1]) 0 else 1
                var best = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && q[i - 1] == t[j - 2] && q[i - 2] == t[j - 1]) {
                    best = minOf(best, d[i - 2][j - 2] + 1)
                }
                d[i][j] = best
                if (best < rowMin) rowMin = best
            }
            // Row minima never decrease, so this early exit is safe.
            if (rowMin > maxDistance) return maxDistance + 1
        }
        return (0..m).minOf { d[n][it] }
    }

    /** Rank arbitrary items by their best field, with a minimum match strength. */
    fun <T> rank(
        query: String,
        items: Iterable<T>,
        fields: (T) -> List<Field>,
    ): List<Ranked<T>> {
        val variants = variants(query)
        if (variants.isEmpty()) return emptyList()
        val out = ArrayList<Ranked<T>>()
        for (item in items) {
            var best = Match(0.0, BAND_NONE)
            for (field in fields(item)) {
                if (field.text.isBlank()) continue
                val match = matchVariants(variants, field.text)
                val weighted = Match(
                    match.score * field.weight.coerceIn(0.05, 3.0),
                    if (match.score > 0.0) match.band else BAND_NONE,
                )
                if (weighted.score > best.score) best = weighted
            }
            if (best.score > 0.0) {
                out.add(Ranked(item, best.score, best.band, 0))
            }
        }
        return out
            .sortedWith(compareByDescending<Ranked<T>> { it.score }.thenByDescending { it.band })
            .mapIndexed { index, ranked -> ranked.copy(rank = index + 1) }
    }

    /** Reciprocal Rank Fusion: merge ranked lists by position, not raw scores. */
    fun <T> fuse(lists: List<List<T>>, key: (T) -> String, k: Int = 60): List<T> =
        fuseWeighted(lists.map { it to 1.0 }, key, k)

    /** Weighted RRF; a weight above 1 lets one signal (e.g. relevance) lead. */
    fun <T> fuseWeighted(
        lists: List<Pair<List<T>, Double>>,
        key: (T) -> String,
        k: Int = 60,
    ): List<T> {
        val scores = LinkedHashMap<String, Double>()
        val representatives = LinkedHashMap<String, T>()
        for ((list, weight) in lists) {
            list.forEachIndexed { index, item ->
                val id = key(item)
                scores[id] = (scores[id] ?: 0.0) + weight / (k + index + 1)
                if (!representatives.containsKey(id)) representatives[id] = item
            }
        }
        return scores.entries
            .sortedByDescending { it.value }
            .mapNotNull { representatives[it.key] }
    }

    /** Multiple verticals can be hinted by one query; empty means search all. */
    fun intents(raw: String): Set<Intent> {
        val tokens = normalize(raw).split(' ').toSet()
        val id = imdbId(raw)
        val out = LinkedHashSet<Intent>()
        if (id != null) {
            out += Intent.MOVIES
            out += Intent.STREAMS
        }
        if (tokens.any { it in setOf("youtube", "tube", "yt") }) out += Intent.YOUTUBE
        if (tokens.any { it in setOf("weather", "forecast", "temp", "temperature", "rain") }) out += Intent.WEATHER
        if (tokens.any { it in setOf("stream", "torrent", "watch", "find") }) out += Intent.STREAMS
        if (tokens.any { it in setOf("app", "apps", "launch") }) out += Intent.APPS
        if (tokens.any { it in setOf("channel", "channels", "live", "sport", "sports", "guide") }) out += Intent.CHANNELS
        if (tokens.any { it in setOf("movie", "movies", "film", "show", "shows", "series", "flick", "cinema") }) out += Intent.MOVIES
        if (tokens.any { it in setOf("library", "debrid", "cached") }) out += Intent.LIBRARY
        if (isUrl(raw) || domain(raw) != null) out += Intent.WEB
        return out
    }

    private val PROVIDER_PREFIX = Regex(
        // Region and language tags (US, IT, CA, EN, ...) are deliberately not here:
        // they are indistinguishable from titles ("IT: Chapter Two", "US - 2019").
        """^(?:(?:\[[^\]]*\]|\([^)]*\))\s*|(?i:(?:4K\s*DV|4K\s*HDR|4KDV|4K|UHD|FHD|HD|SD|1080P|720P|2160P|H\.?265|HEVC|DOLBY\s+VISION|VIP|RAW|MULTI|ENG)\s*[:|\-]\s*))""",
    )
    private val TRAILING_DV = Regex("""(?i)\s+dolby\s+vision\s*$""")
    private val TITLE_YEAR = Regex("""(?:\((\d{4})\)|\[(\d{4})\]|\s+-\s+(19\d{2}|20\d{2})\s*$)""")

    /** Strips IPTV quality/region prefixes ("4KDV:", "EN -", "FHD |") while keeping real colons ("CSI: Miami"). */
    fun cleanDisplayTitle(raw: String): String {
        var s = raw.trim()
        repeat(3) {
            val next = PROVIDER_PREFIX.replaceFirst(s, "").trim()
            if (next == s || next.isBlank()) return@repeat
            s = next
        }
        return TRAILING_DV.replace(s, "").trim().ifBlank { raw.trim() }
    }

    /** Grouping key for collapsing duplicate IPTV quality variants of the same movie or show. */
    fun titleGroupKey(raw: String): String {
        val clean = cleanDisplayTitle(raw)
        val year = TITLE_YEAR.find(clean)?.let {
            it.groupValues[1].ifBlank { it.groupValues[2].ifBlank { it.groupValues[3] } }
        }.orEmpty()
        val bare = normalize(TITLE_YEAR.replace(clean, " "), releaseNoise = true)
        return "$bare|$year"
    }

    private val QUALITY_DV_RE = Regex("""\b(DV|DOVI|4KDV)\b|DOLBY\s*VISION""")
    private val QUALITY_HDR_RE = Regex("""\bHDR10\+?\b|\bHDR\b""")
    private val QUALITY_HD_RE = Regex("""\bHD\b|720P""")
    private val QUALITY_SD_RE = Regex("""\bSD\b|480P|576P""")

    /** Quality tag + sort rank for IPTV copies: 4K DV > 4K HDR > 4K > HDR > FHD > HD > SD. */
    fun titleQuality(raw: String): Pair<Int, String?> {
        val upper = raw.uppercase(Locale.US)
        val has4k = "4K" in upper || "UHD" in upper || "2160P" in upper
        val hasDv = QUALITY_DV_RE.containsMatchIn(upper)
        val hasHdr = QUALITY_HDR_RE.containsMatchIn(upper)
        return when {
            has4k && hasDv -> 7 to "4K DV"
            has4k && hasHdr -> 6 to "4K HDR"
            has4k -> 5 to "4K"
            hasHdr -> 4 to "HDR"
            "FHD" in upper || "1080P" in upper || "FULL HD" in upper -> 3 to "FHD"
            QUALITY_HD_RE.containsMatchIn(upper) -> 2 to "HD"
            QUALITY_SD_RE.containsMatchIn(upper) -> 1 to "SD"
            else -> 0 to null
        }
    }
}
