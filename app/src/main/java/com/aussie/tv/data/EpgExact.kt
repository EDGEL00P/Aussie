package com.aussie.tv.data

import java.util.Locale

/**
 * Exact guide matching. A playlist channel gets a guide channel only when one
 * of these holds, tried in order:
 *
 *  1. Its own guide id (the panel's root id, e.g. `espn.us`) is in a guide.
 *  2. A US callsign in its name, `(KCRG)` or `KCRG-DT`, names a guide channel.
 *  3. Its name and a guide name have the same significant words, in a guide
 *     for the same market. Words that never tell channels apart are ignored
 *     (quality tags, "channel", "network", "tv", "the", "and", country words,
 *     "east"). Words that do tell them apart never are: "west", "plus", "+1",
 *     numbers. A name that two different guide channels share in one source
 *     ("9GO!" per state) is ambiguous and skipped.
 *
 * No fuzzy scoring: a wrong guide is worse than none. Event slots ("ESPN+ 176
 * [game ...]") are only matched by their own id. Everything is hash lookups,
 * so thousands of channels against tens of thousands of guide channels take
 * milliseconds.
 */
object EpgExact {

    private val NOISE = setOf(
        "hd", "fhd", "uhd", "sd", "4k", "8k", "hevc", "h264", "h265", "x264", "x265",
        "1080p", "1080i", "720p", "720i", "576p", "480p", "50fps", "60fps", "fps", "hdr", "hdr10",
        "the", "and", "channel", "network", "tv", "television", "east",
        "us", "usa", "us1", "us2", "uk", "uk1", "ca", "ca1", "ca2", "canada",
        "au", "au1", "aus", "australia", "nz", "nz1", "ie", "ie1", "ireland",
    )
    private val NUMBER_WORDS = mapOf(
        "one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5",
        "six" to "6", "seven" to "7", "eight" to "8", "nine" to "9", "ten" to "10",
    )
    /** Common English/sport words that look like US callsigns when standing alone. */
    private val NOT_CALLSIGNS = setOf(
        "WEST", "KIDS", "WWE", "WTA", "WNBA", "WRC", "WBA", "WBC", "WBO", "WCW",
        "WSOP", "WEC", "WSL", "KHL", "KBO", "KING", "KISS", "KINO", "WORD", "WORK",
        "WILD", "WIDE", "WIFI", "WIKI", "WINE", "WING", "WIRE", "WISE", "WISH", "WOLF",
        "WOOD", "KEEP", "KICK", "KILL", "KIND", "KITE", "KNIT", "KNOT", "KNOW", "WAVE", "WHO",
    )
    /** Real US broadcast stations present in [NOT_CALLSIGNS] that can be rescued when confirmed in the EPG DB. */
    private val RESCUABLE_CALLSIGNS = setOf("KING", "WOOD", "WAVE", "WHO", "WORD", "WOLF", "KISS", "WILD")

    private val CALLSIGN_PAREN = Regex("\\(([KW][A-Z]{2,3})(?:-[A-Z]{2})?\\)")
    private val CALLSIGN_SUFFIX = Regex("\\b([KW][A-Z]{2,3})-(?:DT1?|TV|LD|CD)\\b")
    private val CALLSIGN_SUB = Regex("\\b([KW][A-Z]{2,3}-DT[2-9]\\d*)\\b")
    private val CALLSIGN_BARE = Regex("^([KW][A-Z]{2,3})$")

    /** `bbc1`, `tsn12`: a guide writes the same channel as `BBC 1`. */
    private val LETTERS_THEN_DIGITS = Regex("^([a-z]+)(\\d+)$")
    private val DIGITS_THEN_LETTERS = Regex("^(\\d+)([a-z]+)$")
    private val PLUS_SHIFT = Regex("\\+\\s*(\\d+)")
    private val NON_ALNUM = Regex("[^a-z0-9]+")
    private val CAMEL_SPLIT = Regex("(?<=[a-z])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])")
    private val MARKS_RE = Regex("\\p{M}+")

    // Stream-Mapparr / Lineuparr preprocessing patterns: Unicode decorators, emoji-as-letter,
    // box-bar bouquet tags, FAST platform tags, and glued country+quality prefixes.
    private val LEADING_BAR_TAG = Regex("^\\s*[┃│]\\s*[^┃│]*[┃│]\\s*")
    private val FAST_PREFIX = Regex("^(?:RK|GO|TUBI|PLUTO|XUMO|PLEX|STIRR|FREEVEE|GLANCE)\\s*[:|\\-┃│]\\s*", RegexOption.IGNORE_CASE)
    private val GLUED_COUNTRY_QUALITY = Regex("^(?:US|UK|CA|AU|IE|NZ)(?:SD|HD|FHD|UHD|FD|HEVC|4K|8K)\\b\\s*[:|\\-┃│]?\\s*", RegexOption.IGNORE_CASE)
    private val USA_SPACE_PREFIX = Regex("^USA\\s+(?!NETWORK\\b)", RegexOption.IGNORE_CASE)
    private val EMOJI_O_MIDWORD = Regex("(?<=[A-Za-z])⚽(?=[A-Za-z])")
    private val ORNAMENT_CHARS = setOf('◉', '♬', '☾', '⚽', '★', '☆', '•', '●', '◆', '▶', '►')
    private val ZERO_WIDTH_CHARS = setOf('\uFE0F', '\u200D', '\u200B', '\uFEFF')

    private fun isDecorativeChar(ch: Char): Boolean {
        if (ch.code < 128) return false
        if (ch in ORNAMENT_CHARS) return true
        val type = Character.getType(ch)
        // Sm (Math Symbol) is deliberately excluded so '+' stays intact for Disney+/ESPN+/Canal+.
        if (type == Character.OTHER_SYMBOL.toInt() ||
            type == Character.OTHER_NUMBER.toInt() ||
            type == Character.MODIFIER_LETTER.toInt() ||
            type == Character.MODIFIER_SYMBOL.toInt()
        ) return true
        val code = ch.code
        return code in 0x1D00..0x1DBF || code in 0x2070..0x209F || code == 0x029C || code == 0x2C7D
    }

    /**
     * Strips decorative Unicode badges (superscript HD/RAW, small-caps, box-bar tags),
     * maps mid-word emoji-as-letter (`SP⚽RTS` -> `SPORTS`), strips FAST platform tags
     * (`RK:`, `GO:`, `PLUTO:`) and glued `UKHD:`/`USFHD:` prefixes while keeping `+` intact.
     */
    internal fun preprocess(raw: String): String {
        if (raw.isEmpty()) return ""
        var s = raw
        var nonAscii = false
        for (i in 0 until s.length) {
            if (s[i].code >= 128) { nonAscii = true; break }
        }
        if (nonAscii) {
            val cleaned = StringBuilder(s.length)
            for (ch in s) {
                if (ch !in ZERO_WIDTH_CHARS) cleaned.append(ch)
            }
            s = cleaned.toString()
            if ('⚽' in s) s = EMOJI_O_MIDWORD.replace(s, "o")
            val kept = ArrayList<String>()
            for (tok in s.split(' ')) {
                if (tok.isEmpty()) continue
                var hasDec = false
                var hasAsciiAlnum = false
                var onlyDecOrPunct = true
                for (c in tok) {
                    if (c.code < 128 && c.isLetterOrDigit()) {
                        hasAsciiAlnum = true
                        onlyDecOrPunct = false
                    } else if (isDecorativeChar(c)) {
                        hasDec = true
                    } else if (c.code >= 128 || c.isLetterOrDigit()) {
                        onlyDecOrPunct = false
                    }
                }
                if (hasDec && onlyDecOrPunct && !hasAsciiAlnum) continue
                val strippedTok = buildString(tok.length) {
                    for (c in tok) if (c !in ORNAMENT_CHARS) append(c)
                }
                if (strippedTok.isNotEmpty()) kept.add(strippedTok)
            }
            s = java.text.Normalizer.normalize(kept.joinToString(" "), java.text.Normalizer.Form.NFKD)
                .replace(MARKS_RE, "")
        }
        s = LEADING_BAR_TAG.replace(s, "")
        s = FAST_PREFIX.replace(s, "")
        s = GLUED_COUNTRY_QUALITY.replace(s, "")
        s = USA_SPACE_PREFIX.replace(s, "")
        return s.trim()
    }

    /** High-confidence exact aliases (normalized EpgExact keys -> canonical EpgExact keys). */
    private val GLOBAL_KEY_ALIASES: Map<String, List<String>> = mapOf(
        "fs 1" to listOf("1 fox sports"),
        "1 fox sports" to listOf("fs 1"),
        "fs 2" to listOf("2 fox sports"),
        "2 fox sports" to listOf("fs 2"),
        "bt sport" to listOf("sports tnt"),
        "1 bt sport" to listOf("1 sports tnt"),
        "2 bt sport" to listOf("2 sports tnt"),
        "3 bt sport" to listOf("3 sports tnt"),
        "4 bt sport" to listOf("4 sports tnt"),
        "1 sports tnt" to listOf("1 bt sport"),
        "2 sports tnt" to listOf("2 bt sport"),
        "3 sports tnt" to listOf("3 bt sport"),
        "4 sports tnt" to listOf("4 bt sport"),
        "geo nat" to listOf("geographic national"),
        "geographic national" to listOf("geo nat"),
        "geo nat wild" to listOf("geographic national wild"),
        "geographic national wild" to listOf("geo nat wild"),
        "cbssn" to listOf("cbs sports"),
        "cbs sports" to listOf("cbssn"),
        "btn" to listOf("10 big", "big ten"),
        "10 big" to listOf("btn"),
        "accn" to listOf("acc"),
        "secn" to listOf("sec"),
        "espnews" to listOf("espn news"),
        "espn news" to listOf("espnews"),
        "fnc" to listOf("fox news"),
        "fbn" to listOf("business fox"),
        "msnbc" to listOf("ms now"),
        "ms now" to listOf("msnbc"),
        "hln" to listOf("headline news"),
        "headline news" to listOf("hln"),
        "twc" to listOf("weather"),
        "bally sports" to listOf("fanduel sports"),
        "fanduel sports" to listOf("bally sports"),
        "me sky sports" to listOf("event main sky sports"),
        "pl sky sports" to listOf("league premier sky sports"),
        "optussport" to listOf("optus sport"),
        "1 sn" to listOf("1 sportsnet"),
        "360 sn" to listOf("360 sportsnet"),
        "1 sportsnet" to listOf("1 sn"),
        "360 sportsnet" to listOf("360 sn"),
        "nfln" to listOf("nfl"),
        "nhln" to listOf("nhl"),
        "mlbn" to listOf("mlb"),
        "nbatv" to listOf("nba"),
        "newsnation" to listOf("america wgn", "news nation"),
        "america wgn" to listOf("newsnation"),
    )

    private val MARKET_KEY_ALIASES: Map<String, Map<String, List<String>>> = mapOf(
        "au" to mapOf(
            "7 mate" to listOf("7mate"),
            "7mate" to listOf("7 mate"),
            "9 gem" to listOf("9gem"),
            "9gem" to listOf("9 gem"),
            "9 go" to listOf("9go"),
            "9go" to listOf("9 go"),
            "10 bold" to listOf("bold ten"),
            "10 peach" to listOf("peach ten"),
            "footy foxtel" to listOf("footy fox"),
        ),
        "uk" to mapOf(
            "4 ch" to listOf("4"),
            "5 ch" to listOf("5"),
            "sky sports" to listOf("event main sky sports"),
        ),
    )

    private fun aliasKeys(k: String, market: String?): List<String> {
        val m = market?.let { MARKET_KEY_ALIASES[it]?.get(k) }
        val g = GLOBAL_KEY_ALIASES[k]
        return when {
            m != null && g != null -> (m + g).distinct()
            m != null -> m
            g != null -> g
            else -> emptyList()
        }
    }

    /** Split one word into its letters and its number; preserve time-shifts (`plus1`) and joined brands (`5usa`, `tv1`). */
    private fun splitNumber(word: String): List<String> {
        if (word.startsWith("plus") && word.length > 4 && word.substring(4).all { it.isDigit() }) {
            return listOf(word)
        }
        LETTERS_THEN_DIGITS.find(word)?.let { m ->
            val letters = m.groupValues[1]
            // Preserve joined brand names like "tv1"/"tv2" so they don't collapse to bare "1"/"2".
            if (letters in NOISE) return listOf(word)
            return listOf(letters, m.groupValues[2])
        }
        DIGITS_THEN_LETTERS.find(word)?.let { m ->
            val letters = m.groupValues[2]
            // Preserve brands like "5usa" so they don't lose "usa" and collide with "Channel 5".
            if (letters in NOISE) return listOf(word)
            return listOf(m.groupValues[1], letters)
        }
        return listOf(word)
    }

    /** Significant words, sorted, as one key. Empty when nothing is left. */
    fun key(raw: String): String {
        var s = ChannelHygiene.clean(preprocess(raw)).lowercase(Locale.US)
        s = s.replace("\u2019", "'").replace("'", "")
        s = s.replace("&amp;", " and ").replace("&", " and ")
        if ('+' in s) {
            s = PLUS_SHIFT.replace(s) { " plus${it.groupValues[1]} " } // +1 time shift
            s = s.replace("+", " plus ")
        }
        val words = s.split(NON_ALNUM)
            .asSequence()
            .filter { it.isNotEmpty() && it !in NOISE }
            // "bbc1" is the guide's "BBC 1": a joined number never
            // tells two channels apart on its own.
            .flatMap { splitNumber(it).asSequence() }
            .map { NUMBER_WORDS[it] ?: it }
            .filter { it !in NOISE }
            .toSortedSet()
        return words.joinToString(" ")
    }

    /**
     * Key derived from an XMLTV `<channel id>` such as `BBCOne.uk` or `SkySportsMainEvent.uk`:
     * strips trailing market/provider suffix and splits CamelCase before keying.
     */
    fun idKey(id: String): String {
        val trimmed = id.trim()
        if (trimmed.isEmpty()) return ""
        val head = trimmed.substringBefore('.')
        val split = CAMEL_SPLIT.replace(head, " ")
        return key(split)
    }

    /**
     * A guide id that is a US callsign: `KQTV.us`, `WSPA.us`, `KGNS-DT2.us`.
     * A file of local affiliates also lists networks (`ESPN.us`); those are
     * not locals and are dropped.
     */
    internal fun isCallsignId(id: String): Boolean {
        val head = id.trim().substringBefore('.').uppercase(Locale.US)
        if (head.isEmpty()) return false
        return CALLSIGN_BARE.matches(head.substringBefore('-'))
    }

    fun callsign(raw: String, knownCallsigns: Set<String> = emptySet()): String? {
        val upper = raw.uppercase(Locale.US)
        fun allowed(sign: String): Boolean =
            sign !in NOT_CALLSIGNS || (sign in RESCUABLE_CALLSIGNS && sign in knownCallsigns)
        CALLSIGN_SUB.find(upper)?.let { return it.groupValues[1] }
        CALLSIGN_PAREN.find(upper)?.groupValues?.get(1)?.takeIf(::allowed)?.let { return it }
        CALLSIGN_SUFFIX.find(upper)?.groupValues?.get(1)?.takeIf(::allowed)?.let { return it }
        return null
    }

    /** The callsign a guide channel is filed under: `KQTV.us2` is KQTV. */
    internal fun callsignOf(entry: EpgMatch.Entry): String? {
        for (name in entry.names + entry.id) {
            val upper = name.uppercase(Locale.US).substringBefore('.')
            CALLSIGN_SUB.find(upper)?.let { return it.groupValues[1] }
            CALLSIGN_SUFFIX.find(upper)?.groupValues?.get(1)
                ?.takeIf { it !in NOT_CALLSIGNS || it in RESCUABLE_CALLSIGNS }?.let { return it }
            CALLSIGN_BARE.find(upper)?.groupValues?.get(1)
                ?.takeIf { it !in NOT_CALLSIGNS || it in RESCUABLE_CALLSIGNS }?.let { return it }
        }
        return null
    }

    private fun isEventSlot(channel: Channel): Boolean =
        channel.name.contains('[') && channel.name.contains(']')

    private fun result(channel: Channel, entry: EpgMatch.Entry, type: String, score: Int) =
        EpgMatch.Result(channel.id, channel.name, entry.id, entry.primaryName, entry.source, score, type)

    /**
     * Pair playlist channels with guide channels. [marketOf] gives an entry's
     * market (null for the panel's own guide, which serves every market).
     * Lower [EpgMatch.Entry.rank] wins when two sources carry the same channel.
     */
    fun match(
        channels: List<Channel>,
        catalogue: List<EpgMatch.Entry>,
        marketOf: (EpgMatch.Entry) -> String?,
    ): Map<String, EpgMatch.Result> {
        if (catalogue.isEmpty()) return emptyMap()
        val sorted = catalogue.filter { it.id.isNotBlank() }.sortedBy { it.rank }

        val byId = HashMap<String, EpgMatch.Entry>(sorted.size)
        val byCallsign = HashMap<String, EpgMatch.Entry>()
        // market key ("" = any) -> name key -> entry, or null when ambiguous.
        val byName = HashMap<String, HashMap<String, EpgMatch.Entry?>>()
        val ambiguousIn = HashSet<String>()

        for (entry in sorted) {
            byId.putIfAbsent(entry.id.lowercase(Locale.US), entry)
            val market = marketOf(entry)
            if (market == null || market == "us") {
                callsignOf(entry)?.let { byCallsign.putIfAbsent(it, entry) }
            }
            val keys = (entry.names.map(::key) + key(entry.id.replace('.', ' ')) + idKey(entry.id))
                .filter { it.isNotEmpty() }
                .toSet()
            for (k in keys) {
                // Market guides only serve their market; the panel's guide ("") serves all.
                for (bucket in listOf(market ?: "")) {
                    val map = byName.getOrPut(bucket) { HashMap() }
                    val prior = map[k]
                    when {
                        !map.containsKey(k) -> map[k] = entry
                        prior == null -> Unit // already ambiguous
                        prior.id.equals(entry.id, true) -> Unit
                        // Same name, different channel, same source: ambiguous.
                        prior.source == entry.source -> { map[k] = null; ambiguousIn.add("$bucket|$k") }
                        // Different sources: the better-ranked one already holds it.
                        else -> Unit
                    }
                }
            }
        }

        val out = HashMap<String, EpgMatch.Result>(channels.size)
        for (channel in channels) {
            channel.epgId?.trim()?.lowercase(Locale.US)?.let(byId::get)?.let {
                out[channel.id] = result(channel, it, "id", 100)
            }
            // Second id attribute (channel-id, tvg-epgid) when tvg-id missed.
            if (channel.id !in out) {
                for (alias in channel.epgAliases) {
                    val hit = byId[alias.trim().lowercase(Locale.US)] ?: continue
                    out[channel.id] = result(channel, hit, "id", 100)
                    break
                }
            }
            if (channel.id in out || isEventSlot(channel)) continue
            val market = ChannelHygiene.marketOf(channel)

            // Kodi's second pass: tvg-name against the guide's display-names,
            // before the channel's own (often decorated) name.
            for (alias in channel.epgAliases) {
                val aliasKey = key(alias)
                if (aliasKey.isEmpty()) continue
                for (bucketKey in listOfNotNull(market, "")) {
                    val bucket = byName[bucketKey] ?: continue
                    if (!bucket.containsKey(aliasKey)) continue
                    bucket[aliasKey]?.let { out[channel.id] = result(channel, it, "exact", 98) }
                    break // found, or ambiguous in this market: stop here
                }
                if (channel.id in out) break
            }
            if (channel.id in out) continue

            if (market == null || market == "us") {
                callsign(channel.name, byCallsign.keys)?.let(byCallsign::get)?.let {
                    out[channel.id] = result(channel, it, "callsign", 100)
                }
                if (channel.id in out) continue
            }

            val k = key(channel.name)
            if (k.isEmpty()) continue
            var resolved = false
            for (bucketKey in listOfNotNull(market, "")) {
                val bucket = byName[bucketKey] ?: continue
                if (!bucket.containsKey(k)) continue
                bucket[k]?.let { out[channel.id] = result(channel, it, "exact", 98) }
                resolved = true
                break // found, or ambiguous: either way stop here
            }
            if (!resolved) {
                // High-confidence broadcast rebrand / short-name alias pass (unique target only).
                for (alt in aliasKeys(k, market)) {
                    for (bucketKey in listOfNotNull(market, "")) {
                        val bucket = byName[bucketKey] ?: continue
                        if (!bucket.containsKey(alt)) continue
                        bucket[alt]?.let { out[channel.id] = result(channel, it, "alias", 95) }
                        resolved = true
                        break
                    }
                    if (resolved) break
                }
            }
        }
        return out
    }
}
