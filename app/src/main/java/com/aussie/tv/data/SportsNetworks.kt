package com.aussie.tv.data

import java.util.Locale

/**
 * Matches ESPN broadcast network tags (e.g. "TNT", "FS1", "Sky Sports Main Event",
 * "Fox Footy", "NESN") to IPTV playlist channels when EPG is missing or generic.
 */
object SportsNetworks {
    private val NON_ALNUM = Regex("[^a-z0-9+]+")
    private val WS = Regex("\\s+")

    /** Normalized channel name index with inverted token postings, cached per playlist. */
    class Index(channels: List<Channel>) {
        val entries: List<Entry> = channels.mapNotNull { ch ->
            val clean = ChannelHygiene.clean(EpgExact.preprocess(ch.name))
            val norm = normalize(clean)
            if (norm.isEmpty()) null
            else Entry(
                channel = ch,
                norm = norm,
                padded = " $norm ",
                tokens = norm.split(' ').toHashSet(),
                isSports = SportsEngine.isSportsChannel(ch),
                market = ChannelHygiene.marketOf(ch),
                callsign = EpgExact.callsign(ch.name),
                qualityRank = SearchText.titleQuality(ch.name).first,
            )
        }

        val byCallsign: Map<String, List<Entry>> = entries
            .filter { it.callsign != null }
            .groupBy { it.callsign!! }

        val byToken: Map<String, List<Entry>> = run {
            val map = HashMap<String, MutableList<Entry>>(entries.size * 2)
            for (entry in entries) {
                for (tok in entry.tokens) {
                    map.getOrPut(tok) { ArrayList() }.add(entry)
                }
            }
            map
        }

        data class Entry(
            val channel: Channel,
            val norm: String,
            val padded: String,
            val tokens: Set<String>,
            val isSports: Boolean,
            val market: String? = null,
            val callsign: String? = null,
            val qualityRank: Int = 0,
        )
    }

    /** Networks whose short names collide with non-sports or unrelated channels if matched loosely. */
    private val NON_SPORTS_EXCLUSIONS = mapOf(
        "fox" to setOf("news", "business", "weather", "soul"),
        "cbs" to setOf("news"),
        "nbc" to setOf("news", "msnbc", "cnbc"),
        "abc" to setOf("news"),
        "usa" to setOf("today"),
        "tbs" to setOf("superstation"),
        "ten" to setOf("big"),
    )

    /** League -> preferred broadcast market so regional feeds rank ahead of foreign feeds. */
    private val LEAGUE_HOME_MARKETS: Map<String, Set<String>> = mapOf(
        "afl" to setOf("au"),
        "nrl" to setOf("au", "nz"),
        "nbl" to setOf("au", "nz"),
        "a-league" to setOf("au", "nz"),
        "bbl" to setOf("au"),
        "super-rugby" to setOf("au", "nz"),
        "epl" to setOf("uk", "ie", "au", "us"),
        "championship" to setOf("uk", "ie"),
        "fa-cup" to setOf("uk", "ie"),
        "carabao-cup" to setOf("uk", "ie"),
        "super-league" to setOf("uk", "au"),
        "six-nations" to setOf("uk", "ie"),
        "cfl" to setOf("ca"),
        "nba" to setOf("us", "ca"),
        "nfl" to setOf("us", "ca"),
        "mlb" to setOf("us", "ca"),
        "nhl" to setOf("us", "ca"),
        "mls" to setOf("us", "ca"),
    )

    /** Common ESPN broadcast abbreviations -> IPTV channel name aliases. */
    private val ALIASES: Map<String, List<String>> = mapOf(
        "fs1" to listOf("fs1", "fox sports 1"),
        "fs2" to listOf("fs2", "fox sports 2"),
        "espn2" to listOf("espn2", "espn 2"),
        "espnu" to listOf("espnu", "espn u"),
        "espnews" to listOf("espnews", "espn news"),
        "nbatv" to listOf("nba tv", "nbatv"),
        "nba tv" to listOf("nba tv", "nbatv"),
        "nfln" to listOf("nfl network", "nfl net"),
        "nfl network" to listOf("nfl network", "nfl net"),
        "nhln" to listOf("nhl network", "nhl net"),
        "nhl network" to listOf("nhl network", "nhl net"),
        "mlbn" to listOf("mlb network", "mlb net"),
        "mlb network" to listOf("mlb network", "mlb net"),
        "cbssn" to listOf("cbs sports network", "cbs sports", "cbssn"),
        "cbs sports network" to listOf("cbs sports network", "cbs sports", "cbssn"),
        "nbcsn" to listOf("nbc sports", "nbcsn"),
        "secn" to listOf("sec network", "secn"),
        "sec network" to listOf("sec network", "secn"),
        "accn" to listOf("acc network", "accn"),
        "acc network" to listOf("acc network", "accn"),
        "btn" to listOf("big ten network", "big ten", "btn"),
        "big ten network" to listOf("big ten network", "big ten", "btn"),
        "usa net" to listOf("usa network", "usa"),
        "usa network" to listOf("usa network", "usa"),
        "tnt" to listOf("tnt"),
        "tnt sports" to listOf("tnt sports", "tnt sports 1"),
        "tnt sports 1" to listOf("tnt sports 1", "bt sport 1"),
        "tnt sports 2" to listOf("tnt sports 2", "bt sport 2"),
        "tnt sports 3" to listOf("tnt sports 3", "bt sport 3"),
        "tnt sports 4" to listOf("tnt sports 4", "bt sport 4"),
        "tru" to listOf("trutv", "tru tv"),
        "trutv" to listOf("trutv", "tru tv"),
        "sky sports" to listOf("sky sports main event", "sky sports"),
        "sky sports main event" to listOf("sky sports main event", "sky sports me"),
        "sky sports football" to listOf("sky sports football"),
        "sky sports premier league" to listOf("sky sports premier league", "sky sports pl"),
        "sky sports cricket" to listOf("sky sports cricket"),
        "sky sports f1" to listOf("sky sports f1"),
        "sky sports arena" to listOf("sky sports arena"),
        "sky sports action" to listOf("sky sports action"),
        "sky sports golf" to listOf("sky sports golf"),
        "sky sports tennis" to listOf("sky sports tennis"),
        "bein" to listOf("bein sports", "bein sport"),
        "bein sports" to listOf("bein sports", "bein sport"),
        "fox footy" to listOf("fox footy", "fox sports 504"),
        "fox league" to listOf("fox league", "fox sports 502"),
        "fox cricket" to listOf("fox cricket", "fox sports 501"),
        "stan sport" to listOf("stan sport"),
        "optus sport" to listOf("optus sport", "optus sport 1"),
        "kayo" to listOf("kayo", "fox footy", "fox league"),
        "seven" to listOf("channel 7", "7mate", "seven"),
        "nine" to listOf("channel 9", "9gem", "nine"),
        "ten" to listOf("channel 10", "10 bold", "network 10"),
        "tsn" to listOf("tsn 1", "tsn1", "tsn"),
        "sn" to listOf("sportsnet", "sportsnet one", "sportsnet 360"),
        "sportsnet" to listOf("sportsnet", "sportsnet one", "sportsnet 360"),
        "sn1" to listOf("sportsnet one", "sportsnet 1", "sn1"),
        "sn360" to listOf("sportsnet 360", "sn360"),
        "yes" to listOf("yes network", "yes"),
        "nesn" to listOf("nesn"),
        "msg" to listOf("msg", "msg network"),
        "masn" to listOf("masn"),
        "sny" to listOf("sny"),
        "mnmt" to listOf("monumental sports", "monumental", "mnmt"),
        "chsn" to listOf("chicago sports network", "chsn"),
        "alt" to listOf("altitude sports", "altitude"),
        "root" to listOf("root sports"),
        "marq" to listOf("marquee sports", "marquee"),
        "fdsn" to listOf("fanduel sports", "bally sports"),
        "fanduel sports" to listOf("fanduel sports", "bally sports"),
    )

    /**
     * Streaming-only OTT platforms excluded from broadcaster fallback: having "ESPN+"
     * in a playlist does not prove which numbered event slot carries a game;
     * real event-slot streams are matched by team name directly.
     */
    private val SKIP_NETWORKS = setOf(
        "peacock", "paramount+", "apple tv+", "prime video", "amazon prime",
        "hulu", "max", "espn+", "espn plus", "espn+ only", "dazn", "nfl+",
        "nba league pass", "nhl.tv", "mlb.tv", "fubo", "youtube tv",
    )

    private val ESPN_SUBFEEDS = setOf("2", "3", "4", "news", "u", "plus", "deportes", "sec", "classic", "play")
    private val CALLSIGN_BARE = Regex("^[KW][A-Z]{2,3}$")

    fun normalize(raw: String): String =
        NON_ALNUM.replace(raw.lowercase(Locale.US), " ").replace(WS, " ").trim()

    /**
     * Returns up to [limit] distinct IPTV channels carrying [broadcasts], preferring
     * the league's home markets and sharpest quality copies while deduplicating quality copies.
     */
    fun matchChannels(
        broadcasts: List<String>,
        index: Index,
        leagueKey: String? = null,
        limit: Int = 3,
    ): List<Channel> {
        if (broadcasts.isEmpty() || index.entries.isEmpty()) return emptyList()
        val homeMarkets = leagueKey?.let { LEAGUE_HOME_MARKETS[it] }.orEmpty()
        val scoredByCopy = LinkedHashMap<String, Pair<Int, Index.Entry>>()
        for (raw in broadcasts) {
            val trimmed = raw.trim()
            val norm = normalize(trimmed)
            if (norm.length < 2 || norm in SKIP_NETWORKS) continue

            // Direct US station callsign match when ESPN names a local affiliate (e.g. "WABC", "KSDK").
            val upper = trimmed.uppercase(Locale.US)
            if (CALLSIGN_BARE.matches(upper)) {
                index.byCallsign[upper]?.forEach { entry ->
                    recordCandidate(scoredByCopy, entry, 95 + marketBonus(entry.market, homeMarkets))
                }
            }

            val patterns = ALIASES[norm] ?: listOf(norm)
            for (pattern in patterns) {
                // Exclusions are keyed by the alias-canonical name ("usa"), so look
                // them up per pattern: the broadcast name ("USA Network") only ever
                // expands into those keys afterwards.
                val exclusions = (NON_SPORTS_EXCLUSIONS[pattern].orEmpty() + NON_SPORTS_EXCLUSIONS[norm].orEmpty())
                val paddedPat = " $pattern "
                val patTokens = pattern.split(' ')
                // Every match path requires all pattern tokens in entry.tokens, so start from the rarest posting list.
                val candidates = patTokens
                    .map { index.byToken[it].orEmpty() }
                    .minByOrNull { it.size }
                    .orEmpty()
                for (entry in candidates) {
                    if (exclusions.any { it in entry.tokens }) continue
                    val base = when {
                        entry.norm == pattern -> 100
                        paddedPat in entry.padded -> {
                            when {
                                // Keep primary ESPN separate from sister feeds (ESPN2, ESPN3, ESPNU, Deportes, etc.).
                                pattern == "espn" && entry.tokens.any { it in ESPN_SUBFEEDS } -> 0
                                // US TNT (Turner) is distinct from UK TNT Sports / TNT Sport (formerly BT Sport).
                                pattern == "tnt" && ("sports" in entry.tokens || "sport" in entry.tokens) -> 0
                                entry.isSports -> 85
                                else -> 70
                            }
                        }
                        patTokens.size >= 2 && patTokens.all { it in entry.tokens } -> {
                            if (entry.isSports) 75 else 60
                        }
                        else -> 0
                    }
                    if (base >= 60) {
                        val score = base + marketBonus(entry.market, homeMarkets)
                        recordCandidate(scoredByCopy, entry, score)
                    }
                }
            }
        }
        return scoredByCopy.values
            .sortedWith(
                compareByDescending<Pair<Int, Index.Entry>> { it.first }
                    .thenByDescending { it.second.qualityRank }
                    .thenBy { it.second.channel.name.length },
            )
            .take(limit)
            .map { it.second.channel }
    }

    private fun marketBonus(market: String?, homeMarkets: Set<String>): Int = when {
        market == null || homeMarkets.isEmpty() -> 0
        market in homeMarkets -> 15
        market in setOf("us", "uk", "au", "ca", "nz", "ie") -> 0
        else -> -20
    }

    private fun recordCandidate(
        map: LinkedHashMap<String, Pair<Int, Index.Entry>>,
        entry: Index.Entry,
        score: Int,
    ) {
        val copyKey = "${entry.market.orEmpty()}|${entry.norm}"
        val prev = map[copyKey]
        if (prev == null || score > prev.first || (score == prev.first && entry.qualityRank > prev.second.qualityRank)) {
            map[copyKey] = score to entry
        }
    }
}
