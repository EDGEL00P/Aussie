package com.aussie.tv.data

import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Universal, deterministic EPG channel matcher.
 *
 * The pipeline follows what the good open-source matchers do (EPG suggester,
 * EPG Janitor, MXCM) but runs entirely on-device with no network AI:
 *
 *   0. strip provider/quality noise, keep country + callsign signals
 *   1. exact tvg-id / display-name match
 *   2. callsign match (KSDK -> KSDK-DT)
 *   3. alias match (BBC One -> BBC1, FS1 -> Fox Sports 1)
 *   4. composite fuzzy score (Jaro-Winkler + token overlap + edit distance)
 *   5. guards against sibling channels (History 1 vs History 2, +1, East/West)
 *   6. country scoping and source-priority tie-breaks
 *
 * Scores are 0-100. >= [EpgMatch.AUTO_APPLY_MIN] is safe to apply unattended;
 * lower scores are reported as review suggestions only.
 */
object EpgMatch {

    /** One channel advertised by an EPG source. */
    data class Entry(
        val id: String,
        val names: List<String>,
        val source: String,
        val rank: Int,
        /** Channel icon from the guide, when it publishes one. */
        val icon: String? = null,
    ) {
        val primaryName: String get() = names.firstOrNull().orEmpty()
    }

    /** Outcome for one playlist channel. */
    data class Result(
        val channelId: String,
        val channelName: String,
        val epgId: String?,
        val epgName: String?,
        val source: String?,
        val score: Int,
        val type: String,
    ) {
        val confidence: String
            get() = when {
                score >= 90 -> "HIGH"
                score >= 75 -> "REVIEW"
                score > 0 -> "LOW"
                else -> "NONE"
            }

        val autoApply: Boolean get() = score >= AUTO_APPLY_MIN && !epgId.isNullOrBlank()
    }

    const val AUTO_APPLY_MIN = 80
    private const val MAX_CANDIDATES_PER_TOKEN = 320

    // ------------------------------------------------------------ tables

    private val COUNTRIES = setOf(
        "US", "UK", "GB", "CA", "AU", "NZ", "IE", "NO", "SE", "DK", "FI", "IS",
        "DE", "FR", "IT", "ES", "PT", "NL", "BE", "CH", "AT", "PL", "CZ", "SK",
        "HU", "RO", "BG", "GR", "TR", "RU", "UA", "RS", "HR", "SI", "BA", "ME",
        "MK", "AL", "EE", "LV", "LT", "MT", "CY", "LU", "IN", "JP", "KR", "CN",
        "TW", "HK", "SG", "MY", "ID", "PH", "TH", "VN", "BD", "PK", "LK", "NP",
        "AE", "SA", "IL", "QA", "KW", "BH", "OM", "JO", "LB", "EG", "MA", "DZ", "TN", "NG", "KE", "GH",
        "ZA", "AR", "CL", "BR", "MX", "CO", "PE", "VE", "UY", "KZ", "UZ", "BY",
        "GE", "AM", "AZ", "MD", "AF", "IQ", "IR",
    )

    /** Provider clutter is dropped; real network/league brands (sky, nba, nfl, mlb, nhl, red) stay. */
    private val PROVIDER_PREFIXES = setOf(
        "now", "vip", "prime", "dstv",
        "vo", "mxc", "wow", "mnc", "total", "live", "xtream", "ultra",
        "max", "smart", "fast", "top", "best", "x", "iptv", "tv", "ott",
    )

    private val STOPWORDS = setOf(
        "the", "and", "for", "with", "of", "a", "an", "to", "in", "on", "at",
        "channel", "ch", "tv", "network", "television", "official",
    )

    private val NOISE = Regex(
        "\\b(?:vip|backup|back up|raw|alt|alternative|replay|promo|sample|test)\\b"
    )
    private val QUALITY = Regex(
        "\\b(?:fhd|hd|uhd|sd|4k|8k|1080p|720p|2160p|\\d+fps|\\d+bit)\\b"
    )
    private val SUPERSCRIPTS = Regex("[\\u1D00-\\u1DFF\\u2070-\\u209F]")
    private val NON_ALNUM = Regex("[^a-z0-9]+")
    private val SHIFT_RE = Regex("\\+\\d+")
    private val COUNTRY_RE = Regex("^\\s*([A-Za-z]{2})\\s*(?:[:|]|(?=\\s))")
    private val CALLSIGN_PAREN_RE = Regex("\\(([KW][A-Z]{2,3})(?:-[A-Z]{2})?\\)")
    private val CALLSIGN_SUFFIX_RE = Regex("\\b([KW][A-Z]{2,3}-(?:DT|TV|LD))\\b")
    private val DIGITS_RE = Regex("\\b\\d+\\b")
    private val EAST_RE = Regex("\\beast\\b")
    private val WEST_RE = Regex("\\bwest\\b|\\bpacific\\b")

    private val NUMBER_WORDS = mapOf(
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
        "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10,
        "eleven" to 11, "twelve" to 12,
    )

    private val NUMBER_WORD_PATTERNS: List<Pair<Regex, Int>> = NUMBER_WORDS.map { (word, value) ->
        Regex("\\b$word\\b") to value
    }

    /** Phrases that mean the same channel in different playlists/EPGs. */
    private val ALIAS_GROUPS = listOf(
        listOf("bbc1", "bbc one", "bbc 1"),
        listOf("bbc2", "bbc two", "bbc 2"),
        listOf("bbc3", "bbc three", "bbc 3"),
        listOf("cnn", "cnn international", "cnn intl", "cnn int"),
        listOf("espn2", "espn 2", "espn two"),
        listOf("espn3", "espn 3"),
        listOf("fs1", "fox sports 1", "fox sports one", "foxsports1"),
        listOf("fs2", "fox sports 2", "fox sports two", "foxsports2"),
        listOf("eurosport1", "eurosport 1"),
        listOf("eurosport2", "eurosport 2"),
        listOf("skysports", "sky sports"),
        listOf("beinsports", "bein sports"),
        listOf("natgeo", "nat geo", "national geographic"),
        listOf("discovery", "discovery channel"),
        listOf("tntsports", "tnt sports", "bt sport", "btsport"),
        listOf("paramount", "paramount network"),
        listOf("comedycentral", "comedy central"),
        listOf("history2", "history 2", "history two"),
        listOf("mtv", "mtv music"),
        listOf("nick", "nickelodeon"),
        listOf("cartoonnetwork", "cartoon network"),
        listOf("hgtv", "home and garden"),
        listOf("foodnetwork", "food network"),
        listOf("travelschannel", "travel channel"),
        listOf("optussport", "optus sport"),
        listOf("supersport", "super sport"),
        listOf("sportsnet", "sports net"),
        listOf("afl", "australian football league"),
        listOf("nrl", "national rugby league"),
    )

    // ------------------------------------------------------------ normalise

    /** Lowercase, strip provider/quality noise, collapse to word tokens. */
    fun normalize(raw: String): String {
        var s = raw.lowercase(Locale.US)
        if (s.any { it.code >= 0x1D00 }) s = s.replace(SUPERSCRIPTS, " ")
        s = s.replace(QUALITY, " ")
        s = s.replace(NOISE, " ")
        if ('+' in s) s = s.replace(SHIFT_RE, " ")
        val tokens = ArrayList<String>(8)
        val sb = StringBuilder(16)
        for (i in 0 until s.length) {
            val c = s[i]
            if ((c in 'a'..'z') || (c in '0'..'9')) {
                sb.append(c)
            } else if (sb.isNotEmpty()) {
                tokens.add(sb.toString())
                sb.setLength(0)
            }
        }
        if (sb.isNotEmpty()) tokens.add(sb.toString())
        var skip = 0
        while (skip < tokens.size - 1 && tokens[skip] in PROVIDER_PREFIXES) skip++
        if (skip == 0) return tokens.joinToString(" ")
        return tokens.subList(skip, tokens.size).joinToString(" ")
    }

    fun tokens(normalized: String): List<String> =
        normalized.split(' ').filter { it.length >= 2 && it !in STOPWORDS }.distinct()

    /** Country prefix such as `US:` or `NO |`. */
    fun countryOf(raw: String): String? {
        val match = COUNTRY_RE.find(raw) ?: return null
        val code = match.groupValues[1].uppercase(Locale.US)
        return code.takeIf { it in COUNTRIES }
    }

    /** US broadcast callsigns, e.g. `(KSDK)` or `WCAU-DT`. */
    fun callsigns(raw: String): Set<String> {
        if ('(' !in raw && '-' !in raw) return emptySet()
        val out = HashSet<String>()
        val upper = raw.uppercase(Locale.US)
        CALLSIGN_PAREN_RE.findAll(upper).forEach {
            out.add(it.groupValues[1])
        }
        CALLSIGN_SUFFIX_RE.findAll(upper).forEach {
            out.add(it.groupValues[1].substringBefore('-'))
        }
        return out
    }

    private fun shifts(raw: String): Set<String> =
        if ('+' !in raw) emptySet() else SHIFT_RE.findAll(raw).map { it.value }.toSet()

    private fun numbers(raw: String): Set<Int> {
        val out = HashSet<Int>()
        DIGITS_RE.findAll(raw).forEach { it.value.toIntOrNull()?.let(out::add) }
        for ((pattern, value) in NUMBER_WORD_PATTERNS) {
            if (pattern.containsMatchIn(raw)) out.add(value)
        }
        return out
    }

    private fun region(raw: String): String? = when {
        EAST_RE.containsMatchIn(raw) -> "EAST"
        WEST_RE.containsMatchIn(raw) -> "WEST"
        else -> null
    }

    private fun canonical(raw: String): String {
        var padded = " $raw "
        for (group in ALIAS_GROUPS) {
            val head = group.first()
            for (alias in group.drop(1)) padded = padded.replace(" $alias ", " $head ")
        }
        return padded.trim()
    }

    // ------------------------------------------------------------ similarity

    private fun jaro(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val window = maxOf(a.length, b.length) / 2 - 1
        val aHit = BooleanArray(a.length)
        val bHit = BooleanArray(b.length)
        var found = 0
        for (i in a.indices) {
            val start = maxOf(0, i - window)
            val end = minOf(b.length - 1, i + window)
            for (j in start..end) {
                if (!bHit[j] && a[i] == b[j]) {
                    aHit[i] = true
                    bHit[j] = true
                    found++
                    break
                }
            }
        }
        if (found == 0) return 0.0
        var swaps = 0
        var k = 0
        for (i in a.indices) {
            if (!aHit[i]) continue
            while (!bHit[k]) k++
            if (a[i] != b[k]) swaps++
            k++
        }
        val m = found.toDouble()
        return (m / a.length + m / b.length + (m - swaps / 2.0) / m) / 3.0
    }

    private fun jaroWinkler(a: String, b: String): Double {
        val base = jaro(a, b)
        var prefix = 0
        for (i in 0 until minOf(4, minOf(a.length, b.length))) {
            if (a[i] == b[i]) prefix++ else break
        }
        return base + prefix * 0.1 * (1.0 - base)
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in a.indices) {
            current[0] = i + 1
            for (j in b.indices) {
                val cost = if (a[i] == b[j]) 0 else 1
                current[j + 1] = minOf(current[j] + 1, previous[j + 1] + 1, previous[j] + cost)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }

    private class NameFeatures(
        val norm: String,
        val canon: String,
        val tokens: Set<String>,
        val callsigns: Set<String>,
        val country: String?,
        val shifts: Set<String>,
        val numbers: Set<Int>,
        val region: String?,
    )

    private fun features(raw: String, preNorm: String? = null): NameFeatures {
        val lower = raw.lowercase(Locale.US)
        val norm = preNorm ?: normalize(raw)
        return NameFeatures(
            norm = norm,
            canon = if (norm.isBlank()) "" else canonical(norm),
            tokens = tokens(norm).toSet(),
            callsigns = callsigns(raw),
            country = countryOf(raw),
            shifts = shifts(lower),
            numbers = numbers(lower),
            region = region(lower),
        )
    }

    private fun tokenScore(setA: Set<String>, setB: Set<String>): Double {
        if (setA.isEmpty() || setB.isEmpty()) return 0.0
        var sharedCount = 0
        val smaller = if (setA.size <= setB.size) setA else setB
        val larger = if (setA.size <= setB.size) setB else setA
        for (t in smaller) if (t in larger) sharedCount++
        if (sharedCount == 0) return 0.0
        val shared = sharedCount.toDouble()
        val jaccard = shared / (setA.size + setB.size - sharedCount)
        val overlap = shared / smaller.size
        return jaccard * 0.6 + overlap * 0.4
    }

    /** Reject sibling/time-shift/regional traps before any fuzzy scoring. */
    private fun rejected(a: NameFeatures, b: NameFeatures): Boolean {
        if (a.shifts != b.shifts) return true
        if (a.numbers != b.numbers) {
            if (a.numbers.isNotEmpty() && b.numbers.isNotEmpty() && a.numbers.none { it in b.numbers }) return true
            // Sibling trap: "ESPN" vs "ESPN 2" (one side has a channel number, the other has none).
            val only = if (a.numbers.isEmpty()) b.numbers else if (b.numbers.isEmpty()) a.numbers else emptySet()
            if (only.any { it in 1..99 }) return true
        }
        return a.region != null && b.region != null && a.region != b.region
    }

    private data class Scored(val score: Int, val type: String)

    private fun scorePair(a: NameFeatures, b: NameFeatures): Scored {
        if (rejected(a, b)) return Scored(0, "none")
        val channelNorm = a.norm
        val nameNorm = b.norm
        if (channelNorm == nameNorm && channelNorm.isNotBlank()) return Scored(98, "exact")
        if (a.canon == b.canon && channelNorm.isNotBlank()) {
            return Scored(93, "alias")
        }
        if (a.callsigns.isNotEmpty() && b.callsigns.isNotEmpty() && a.callsigns.any { it in b.callsigns }) {
            return Scored(100, "callsign")
        }

        val jw = jaroWinkler(channelNorm, nameNorm)
        val token = tokenScore(a.tokens, b.tokens)
        val edit = 1.0 - levenshtein(channelNorm, nameNorm).toDouble() /
            maxOf(channelNorm.length, nameNorm.length, 1)
        var value = jw * 0.50 + token * 0.35 + edit * 0.15

        val shorter = minOf(channelNorm.length, nameNorm.length).toDouble()
        val longer = maxOf(channelNorm.length, nameNorm.length, 1).toDouble()
        if (shorter > 0 && shorter / longer >= 0.60 &&
            (channelNorm.contains(nameNorm) || nameNorm.contains(channelNorm))
        ) value += 0.07
        if (channelNorm.length >= 4 && nameNorm.startsWith(channelNorm.take(6))) value += 0.03

        val countryA = a.country
        val countryB = b.country
        when {
            countryA != null && countryB != null && countryA == countryB -> value += 0.04
            countryA != null && countryB != null && countryA != countryB -> value -= 0.22
        }

        val score = (value * 100).toInt().coerceIn(0, 100)
        return Scored(score, "fuzzy")
    }

    // ------------------------------------------------------------ matching

    /** Match every playlist channel against the combined EPG catalogue. */
    fun match(channels: List<Channel>, entries: List<Entry>): Map<String, Result> {
        if (entries.isEmpty()) return emptyMap()
        val byId = HashMap<String, Entry>(entries.size)
        val tokenIndex = HashMap<String, MutableList<Int>>()
        val callsignIndex = HashMap<String, MutableList<Int>>()
        val countryIndex = HashMap<String, MutableList<Int>>()
        val entryFeatures = arrayOfNulls<List<NameFeatures>>(entries.size)

        entries.forEachIndexed { index, entry ->
            val key = entry.id.trim().lowercase(Locale.US)
            if (key.isNotEmpty()) {
                val existing = byId[key]
                if (existing == null || entry.rank < existing.rank) byId[key] = entry
            }
            // Index entry.id too for candidate lookup, while scoring only display names.
            val idFeat = features(entry.id)
            idFeat.tokens.forEach { token ->
                val bucket = tokenIndex.getOrPut(token) { ArrayList() }
                if (bucket.size < MAX_CANDIDATES_PER_TOKEN) bucket.add(index)
            }
            idFeat.callsigns.forEach { callsignIndex.getOrPut(it) { ArrayList() }.add(index) }
            idFeat.country?.let { countryIndex.getOrPut(it) { ArrayList() }.add(index) }

            val feats = ArrayList<NameFeatures>(entry.names.size.coerceAtLeast(1))
            val primary = entry.primaryName
            val primaryFeat = features(primary)
            feats.add(primaryFeat)
            primaryFeat.tokens.forEach { token ->
                val bucket = tokenIndex.getOrPut(token) { ArrayList() }
                if (bucket.size < MAX_CANDIDATES_PER_TOKEN) bucket.add(index)
            }
            primaryFeat.callsigns.forEach { callsignIndex.getOrPut(it) { ArrayList() }.add(index) }
            primaryFeat.country?.let { countryIndex.getOrPut(it) { ArrayList() }.add(index) }

            for (aliasName in entry.names) {
                if (aliasName.equals(primary, true)) continue
                val f = features(aliasName)
                feats.add(f)
                f.tokens.forEach { token ->
                    val bucket = tokenIndex.getOrPut(token) { ArrayList() }
                    if (bucket.size < MAX_CANDIDATES_PER_TOKEN) bucket.add(index)
                }
                f.callsigns.forEach { callsignIndex.getOrPut(it) { ArrayList() }.add(index) }
                f.country?.let { countryIndex.getOrPut(it) { ArrayList() }.add(index) }
            }
            entryFeatures[index] = feats
        }

        val results = HashMap<String, Result>(channels.size)
        for (channel in channels) {
            val direct = channel.epgId?.trim()?.lowercase(Locale.US)?.let(byId::get)
            if (direct != null) {
                results[channel.id] = Result(
                    channelId = channel.id,
                    channelName = channel.name,
                    epgId = direct.id,
                    epgName = direct.primaryName.ifBlank { direct.id },
                    source = direct.source,
                    score = 100,
                    type = "id",
                )
                continue
            }
            val chFeat = features(channel.name)
            val candidates = HashSet<Int>()
            chFeat.callsigns.forEach { callsignIndex[it]?.let(candidates::addAll) }
            chFeat.tokens.forEach { tokenIndex[it]?.let(candidates::addAll) }
            chFeat.country?.let { countryIndex[it]?.let(candidates::addAll) }
            if (candidates.isEmpty()) candidates.addAll(0 until minOf(entries.size, 4_000))

            var best: Entry? = null
            var bestScore = 0
            var bestType = "none"
            for (index in candidates) {
                val entry = entries[index]
                val feats = entryFeatures[index] ?: continue
                var scored = Scored(0, "none")
                for (f in feats) {
                    val alt = scorePair(chFeat, f)
                    if (alt.score > scored.score) scored = alt
                }
                if (scored.score > bestScore ||
                    (scored.score == bestScore && best != null && entry.rank < best.rank)
                ) {
                    best = entry
                    bestScore = scored.score
                    bestType = scored.type
                }
            }

            results[channel.id] = if (best != null && bestScore > 0) {
                Result(
                    channelId = channel.id,
                    channelName = channel.name,
                    epgId = best.id,
                    epgName = best.primaryName.ifBlank { best.id },
                    source = best.source,
                    score = bestScore,
                    type = bestType,
                )
            } else {
                Result(
                    channelId = channel.id,
                    channelName = channel.name,
                    epgId = null,
                    epgName = null,
                    source = null,
                    score = 0,
                    type = "none",
                )
            }
        }
        return results
    }
}
