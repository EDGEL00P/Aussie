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
        "hd", "fhd", "uhd", "sd", "4k", "8k", "hevc", "h264", "h265", "1080p", "720p", "50fps", "fps",
        "the", "and", "channel", "network", "tv", "television", "east",
        "us", "usa", "us1", "us2", "uk", "uk1", "ca", "ca1", "ca2", "canada",
        "au", "au1", "aus", "australia", "nz", "nz1", "ie", "ie1", "ireland",
    )
    private val NUMBER_WORDS = mapOf(
        "one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5",
        "six" to "6", "seven" to "7", "eight" to "8", "nine" to "9", "ten" to "10",
    )
    private val NOT_CALLSIGNS = setOf(
        "WEST", "KIDS", "WWE", "WTA", "WNBA", "WRC", "WBA", "WBC", "WBO", "WCW",
        "WSOP", "WEC", "WSL", "KHL", "KBO", "KING", "KISS", "KINO", "WORD", "WORK",
        "WILD", "WIDE", "WIFI", "WIKI", "WINE", "WING", "WIRE", "WISE", "WISH", "WOLF",
        "WOOD", "KEEP", "KICK", "KILL", "KIND", "KITE", "KNIT", "KNOT", "KNOW",
    )
    private val CALLSIGN_PAREN = Regex("\\(([KW][A-Z]{2,3})(?:-[A-Z]{2})?\\)")
    private val CALLSIGN_SUFFIX = Regex("\\b([KW][A-Z]{2,3})-(?:DT1?|TV|LD|CD)\\b")
    private val CALLSIGN_SUB = Regex("\\b([KW][A-Z]{2,3}-DT[2-9]\\d*)\\b")
    private val CALLSIGN_BARE = Regex("^([KW][A-Z]{2,3})$")

    /** `bbc1`, `tsn12`: a guide writes the same channel as `BBC 1`. */
    private val LETTERS_THEN_DIGITS = Regex("^([a-z]+)(\\d+)$")
    private val DIGITS_THEN_LETTERS = Regex("^(\\d+)([a-z]+)$")
    private val PLUS_SHIFT = Regex("\\+\\s*(\\d+)")
    private val NON_ALNUM = Regex("[^a-z0-9]+")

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
        var s = ChannelHygiene.clean(raw).lowercase(Locale.US)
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
     * A guide id that is a US callsign: `KQTV.us`, `WSPA.us`, `KGNS-DT2.us`.
     * A file of local affiliates also lists networks (`ESPN.us`); those are
     * not locals and are dropped.
     */
    internal fun isCallsignId(id: String): Boolean {
        val head = id.trim().substringBefore('.').uppercase(Locale.US)
        if (head.isEmpty()) return false
        return CALLSIGN_BARE.matches(head.substringBefore('-'))
    }

    fun callsign(raw: String): String? {
        val upper = raw.uppercase(Locale.US)
        CALLSIGN_SUB.find(upper)?.let { return it.groupValues[1] }
        CALLSIGN_PAREN.find(upper)?.groupValues?.get(1)?.takeIf { it !in NOT_CALLSIGNS }?.let { return it }
        CALLSIGN_SUFFIX.find(upper)?.groupValues?.get(1)?.takeIf { it !in NOT_CALLSIGNS }?.let { return it }
        return null
    }

    /** The callsign a guide channel is filed under: `KQTV.us2` is KQTV. */
    internal fun callsignOf(entry: EpgMatch.Entry): String? {
        for (name in entry.names) {
            val upper = name.uppercase(Locale.US).substringBefore('.')
            CALLSIGN_SUB.find(upper)?.let { return it.groupValues[1] }
            CALLSIGN_SUFFIX.find(upper)?.groupValues?.get(1)?.takeIf { it !in NOT_CALLSIGNS }?.let { return it }
            CALLSIGN_BARE.find(upper)?.groupValues?.get(1)?.takeIf { it !in NOT_CALLSIGNS }?.let { return it }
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
            val keys = (entry.names + entry.id.replace('.', ' ')).map(::key).filter { it.isNotEmpty() }.toSet()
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
                callsign(channel.name)?.let(byCallsign::get)?.let {
                    out[channel.id] = result(channel, it, "callsign", 100)
                }
                if (channel.id in out) continue
            }

            val k = key(channel.name)
            if (k.isEmpty()) continue
            for (bucketKey in listOfNotNull(market, "")) {
                val bucket = byName[bucketKey] ?: continue
                if (!bucket.containsKey(k)) continue
                bucket[k]?.let { out[channel.id] = result(channel, it, "exact", 98) }
                break // found, or ambiguous: either way stop here
            }
        }
        return out
    }
}
