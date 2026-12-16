package com.aussie.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.util.Locale

/**
 * Live team, player and matchup data from the public ESPN feed (no key).
 *
 * One [Board] per league carries the scoreboard, the table and the detail of
 * the featured match: recent form, head-to-head, leaders, injuries and odds.
 * Every field is optional because each sport sends a different subset, and a
 * missing field is reported as missing instead of being invented.
 *
 * The cache is short lived: live scores move, and the hub polls on screen.
 */
object SportsFeed {

    private const val BASE = "https://site.api.espn.com/apis/site/v2/sports"
    private const val TABLE = "https://site.api.espn.com/apis/v2/sports"
    private const val TTL_MS = 2 * 60_000L

    data class Team(
        val id: String,
        val name: String,
        val abbr: String,
        val logo: String?,
        /** ESPN team colour as six hex digits, e.g. "00338D". */
        val color: String? = null,
        val score: Int?,
        val record: String?,
        val form: List<String>,
        val home: Boolean,
        val winner: Boolean,
    )

    data class Odds(
        val provider: String,
        val line: String?,
        val overUnder: Double?,
        val homeMoney: Int?,
        val awayMoney: Int?,
    )

    /** One team-vs-team stat row from the boxscore (e.g. Possession, Shots, Rebounds). */
    data class Stat(
        val label: String,
        val home: String,
        val away: String,
        val homeValue: Double? = null,
        val awayValue: Double? = null,
    )

    /** Pre-game / live win predictor (percent 0..100). */
    data class Predictor(
        val homePct: Double,
        val awayPct: Double,
        val drawPct: Double = 0.0,
    )

    data class PlayEvent(
        val clock: String,
        val period: String,
        val text: String,
        val team: String? = null,
        val homeScore: String? = null,
        val awayScore: String? = null,
    )

    data class GameInfo(
        val attendance: String? = null,
        val officials: List<String> = emptyList(),
        val weather: String? = null,
        val note: String? = null,
    )

    data class RosterEntry(
        val name: String,
        val position: String? = null,
        val starter: Boolean = false,
        val headshot: String? = null,
    )

    data class Lineup(
        val team: String,
        val formation: String? = null,
        val players: List<RosterEntry> = emptyList(),
    )

    data class Shot(
        val x: Double,
        val y: Double,
        val made: Boolean,
        val home: Boolean,
        val label: String? = null,
    )

    data class Player(
        val name: String,
        val team: String,
        val position: String?,
        val headshot: String?,
        val statLabel: String,
        val stat: String,
    )

    data class Injury(
        val team: String,
        val player: String,
        val status: String,
        val note: String?,
    )

    /** One past match: date, score line and outcome letter (W/D/L). */
    data class Result(
        val date: Long,
        val score: String,
        val outcome: String,
        val opponent: String?,
    )

    data class TeamRun(val team: String, val results: List<Result>)

    data class Match(
        val id: String,
        val name: String,
        val start: Long,
        /** "pre", "in" or "post". */
        val state: String,
        val detail: String,
        val venue: String?,
        val broadcast: String?,
        val broadcasts: List<String> = emptyList(),
        val home: Team,
        val away: Team,
        val odds: Odds?,
        val form: List<TeamRun> = emptyList(),
        val h2h: List<Result> = emptyList(),
        val players: List<Player> = emptyList(),
        val injuries: List<Injury> = emptyList(),
        val headline: String? = null,
        /** Game clock as ESPN prints it, e.g. "4:21" or "67'". */
        val clock: String = "",
        /** Team-vs-team boxscore stats (home/away). */
        val stats: List<Stat> = emptyList(),
        /** Win probability / predictor when the feed provides it. */
        val predictor: Predictor? = null,
        /** Recent key plays / scoring plays. */
        val plays: List<PlayEvent> = emptyList(),
        val gameInfo: GameInfo? = null,
        val lineups: List<Lineup> = emptyList(),
        val shots: List<Shot> = emptyList(),
    ) {
        val live: Boolean get() = state == "in"
        val finished: Boolean get() = state == "post"
        val matchup: String get() = "${home.name} vs ${away.name}"
    }

    data class Standing(
        val rank: Int,
        val team: String,
        val logo: String?,
        val played: String?,
        val wins: String?,
        val draws: String?,
        val losses: String?,
        val points: String?,
        val diff: String?,
    )

    data class Board(
        val leagueKey: String,
        val matches: List<Match>,
        val standings: List<Standing>,
        val featured: Match?,
        val updated: Long,
    )

    /** One match with the league it belongs to, for the home row. */
    data class Fixture(val league: SportsEngine.League, val match: Match)

    /**
     * League key -> TheSportsDB league id, for leagues with no ESPN feed.
     *
     * Empty for now. TheSportsDB's public key answers the schedule endpoints with
     * a single event and the table with five rows, which is worse than no board;
     * a league returns here once a key of the viewer's own can be entered.
     */
    private val TSDB_FEEDS: Map<String, String> = emptyMap()

    /** Our league key -> ESPN "sport/league" path. Verified against the feed. */
    private val FEEDS: Map<String, String> = mapOf(
        // football
        "ucl" to "soccer/uefa.champions",
        "uel" to "soccer/uefa.europa",
        "uecl" to "soccer/uefa.europa.conf",
        "uwcl" to "soccer/uefa.wchampions",
        "epl" to "soccer/eng.1",
        "efl-championship" to "soccer/eng.2",
        "efl-league-one" to "soccer/eng.3",
        "efl-league-two" to "soccer/eng.4",
        "fa-cup" to "soccer/eng.fa",
        "carabao-cup" to "soccer/eng.league_cup",
        "scottish-premiership" to "soccer/sco.1",
        "la-liga" to "soccer/esp.1",
        "copa-del-rey" to "soccer/esp.copa_del_rey",
        "serie-a" to "soccer/ita.1",
        "coppa-italia" to "soccer/ita.coppa_italia",
        "bundesliga" to "soccer/ger.1",
        "bundesliga-2" to "soccer/ger.2",
        "dfb-pokal" to "soccer/ger.dfb_pokal",
        "ligue-1" to "soccer/fra.1",
        "eredivisie" to "soccer/ned.1",
        "primeira-liga" to "soccer/por.1",
        "super-lig" to "soccer/tur.1",
        "a-league" to "soccer/aus.1",
        "mls" to "soccer/usa.1",
        "liga-mx" to "soccer/mex.1",
        "brasileirao" to "soccer/bra.1",
        "libertadores" to "soccer/conmebol.libertadores",
        "argentina-primera" to "soccer/arg.1",
        "saudi-pro-league" to "soccer/ksa.1",
        "j1-league" to "soccer/jpn.1",
        "csl" to "soccer/chn.1",
        "isl" to "soccer/ind.1",
        "fifa-world-cup" to "soccer/fifa.world",
        "euro" to "soccer/uefa.euro",
        "copa-america" to "soccer/conmebol.america",
        "afcon" to "soccer/caf.nations",
        "asian-cup" to "soccer/afc.asian.cup",
        "nations-league" to "soccer/uefa.nations",
        "wsl" to "soccer/eng.w.1",
        "nwsl" to "soccer/usa.nwsl",
        // basketball
        "nba" to "basketball/nba",
        "nba-g" to "basketball/nba-development",
        "wnba" to "basketball/wnba",
        "nbl" to "basketball/nbl",
        "ncaa-basketball" to "basketball/mens-college-basketball",
        "euroleague" to "basketball/euroleague",
        "fiba-world-cup" to "basketball/fiba",
        // american football, baseball, hockey
        "nfl" to "football/nfl",
        "ncaa-football" to "football/college-football",
        "mlb" to "baseball/mlb",
        "wbc" to "baseball/world-baseball-classic",
        "nhl" to "hockey/nhl",
        "iihf" to "hockey/hockey-world-cup",
        // rugby league and AFL
        "nrl" to "rugby-league/3",
        "afl" to "australian-football/afl",
        // rugby union
        "super-rugby" to "rugby/242041",
        "premiership-rugby" to "rugby/267979",
        "six-nations" to "rugby/180659",
        "rugby-championship" to "rugby/244293",
        "rugby-world-cup" to "rugby/164205",
        "rugby-champions-cup" to "rugby/271937",
        "urc" to "rugby/270557",
        // motorsport, fighting, tennis, golf
        "f1" to "racing/f1",
        "nascar" to "racing/nascar-premier",
        "indycar" to "racing/irl",
        "ufc" to "mma/ufc",
        "pfl" to "mma/pfl",
        "bellator" to "mma/bellator",
        "atp" to "tennis/atp",
        "wta" to "tennis/wta",
        "pga" to "golf/pga",
        "lpga" to "golf/lpga",
        "dp-world-tour" to "golf/eur",
        "liv-golf" to "golf/liv",
    )

    fun hasFeed(leagueKey: String?): Boolean = leagueKey != null && (leagueKey in FEEDS || leagueKey in TSDB_FEEDS)

    private val cache = java.util.concurrent.ConcurrentHashMap<String, Board>()
    private val stamps = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun cached(leagueKey: String?): Board? = leagueKey?.let { cache[it] }

    fun isFresh(leagueKey: String): Boolean =
        stamps[leagueKey]?.let { System.currentTimeMillis() - it < TTL_MS } == true

    private val scoreCache = java.util.concurrent.ConcurrentHashMap<String, List<Match>>()
    private val scoreStamps = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val scoreLocks = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()
    private val boardLocks = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()

    /**
     * Scoreboard only: one request per league, with no table and no summary.
     * The home row uses this, so eight leagues cost eight small calls.
     */
    suspend fun scores(league: SportsEngine.League, force: Boolean = false): List<Match> {
        val stamp = scoreStamps[league.key]
        if (!force && stamp != null && System.currentTimeMillis() - stamp < TTL_MS) {
            return scoreCache[league.key].orEmpty()
        }
        val lock = scoreLocks.computeIfAbsent(league.key) { kotlinx.coroutines.sync.Mutex() }
        return lock.withLock {
            val recheck = scoreStamps[league.key]
            if (!force && recheck != null && System.currentTimeMillis() - recheck < TTL_MS) {
                return@withLock scoreCache[league.key].orEmpty()
            }
            val matches = withContext(Dispatchers.IO) {
                val feed = FEEDS[league.key]
                if (feed != null) {
                    parseScoreboard(JSONObject(Net.get("$BASE/$feed/scoreboard", timeoutMs = 15_000)))
                } else {
                    val tsdb = TSDB_FEEDS[league.key] ?: return@withContext emptyList()
                    parseTsdbMatches(tsdb)
                }
            }
            // Cache an empty scoreboard too: an off-season league must not
            // send the same request again on every call.
            scoreCache[league.key] = matches
            scoreStamps[league.key] = System.currentTimeMillis()
            matches
        }
    }

    suspend fun board(league: SportsEngine.League, force: Boolean = false): Board {
        val feed = FEEDS[league.key]
        val tsdb = TSDB_FEEDS[league.key]
        if (feed == null && tsdb == null) throw IOException("No live data for ${league.name}.")
        if (!force && isFresh(league.key)) cache[league.key]?.let { return it }
        val lock = boardLocks.computeIfAbsent(league.key) { kotlinx.coroutines.sync.Mutex() }
        return lock.withLock {
            if (!force && isFresh(league.key)) cache[league.key]?.let { return@withLock it }
            val loaded = if (feed != null) fetchEspn(league, feed) else fetchTsdb(league, tsdb ?: throw IOException("TSDB feed missing"))
            // Keep an empty board for the whole TTL, as a full one is kept.
            cache[league.key] = loaded
            stamps[league.key] = System.currentTimeMillis()
            loaded
        }
    }

    private suspend fun fetchEspn(league: SportsEngine.League, feed: String): Board = withContext(Dispatchers.IO) {
        val (scoreboard, standings) = kotlinx.coroutines.coroutineScope {
            val sb = async { JSONObject(Net.get("$BASE/$feed/scoreboard", timeoutMs = 15_000)) }
            val st = async {
                attempt {
                    parseStandings(JSONObject(Net.get("$TABLE/$feed/standings", timeoutMs = 15_000)))
                }.getOrDefault(emptyList())
            }
            sb.await() to st.await()
        }
        val matches = parseScoreboard(scoreboard).toMutableList()
        val featuredIndex = matches.indexOfFirst { it.state == "in" }
            .takeIf { it >= 0 }
            ?: matches.indexOfFirst { it.state == "pre" }.takeIf { it >= 0 }
            ?: matches.indexOfFirst { it.state == "post" }.takeIf { it >= 0 }
            ?: -1
        // Racing, golf, tennis and MMA are athlete sports. Their summary endpoint
        // answers 404, so the match is left as the scoreboard describes it.
        val athleteSport = feed.startsWith("racing/") || feed.startsWith("golf/") ||
            feed.startsWith("tennis/") || feed.startsWith("mma/")
        if (featuredIndex >= 0 && !athleteSport) {
            val featured = matches[featuredIndex]
            attempt {
                val summary = JSONObject(
                    Net.get("$BASE/$feed/summary?event=${featured.id}", timeoutMs = 15_000),
                )
                matches[featuredIndex] = enrich(featured, summary)
            }
        }
        Board(
            leagueKey = league.key,
            matches = matches,
            standings = standings,
            featured = matches.getOrNull(featuredIndex),
            updated = System.currentTimeMillis(),
        )
    }

    private suspend fun fetchTsdb(league: SportsEngine.League, leagueId: String): Board = withContext(Dispatchers.IO) {
        val matches = parseTsdbMatches(leagueId)
        val standings = attempt { parseTsdbStandings(leagueId) }.getOrDefault(emptyList())
        val featuredIndex = matches.indexOfFirst { it.state == "in" }
            .takeIf { it >= 0 }
            ?: matches.indexOfFirst { it.state == "pre" }.takeIf { it >= 0 }
            ?: matches.indexOfFirst { it.state == "post" }.takeIf { it >= 0 }
            ?: -1
        Board(
            leagueKey = league.key,
            matches = matches,
            standings = standings,
            featured = matches.getOrNull(featuredIndex),
            updated = System.currentTimeMillis(),
        )
    }

    // ------------------------------------------------------------ parsing

    private suspend fun parseTsdbMatches(leagueId: String): List<Match> {
        val next = attempt {
            JSONObject(Net.get("https://www.thesportsdb.com/api/v1/json/123/eventsnextleague.php?id=$leagueId", timeoutMs = 15_000))
        }.getOrNull()
        val past = attempt {
            JSONObject(Net.get("https://www.thesportsdb.com/api/v1/json/123/eventspastleague.php?id=$leagueId", timeoutMs = 15_000))
        }.getOrNull()
        val out = ArrayList<Match>()
        fun addAll(root: JSONObject?) {
            val events = root?.optJSONArray("events") ?: return
            for (i in 0 until events.length()) {
                val e = events.optJSONObject(i) ?: continue
                out.add(parseTsdbEvent(e))
            }
        }
        addAll(past)
        addAll(next)
        return out.distinctBy { it.id }.sortedBy { it.start }
    }

    private fun parseTsdbEvent(e: JSONObject): Match {
        val homeName = e.str("strHomeTeam")
        val awayName = e.str("strAwayTeam")
        val homeScore = e.str("intHomeScore").toIntOrNull()
        val awayScore = e.str("intAwayScore").toIntOrNull()
        val status = e.str("strStatus").trim().lowercase(Locale.US)
        val state = when {
            status.contains("not started") || status == "ns" || status.isBlank() && homeScore == null -> "pre"
            status.contains("inprogress") || status.contains("live") || status.contains("1h") || status.contains("2h") || status == "ht" -> "in"
            status.contains("match finished") || status == "ft" || status == "aet" || status == "pen" || status == "ap" -> "post"
            homeScore != null && awayScore != null -> "post"
            else -> "pre"
        }
        val start = e.str("strTimestamp").trim().let { t ->
            if (t.isEmpty()) 0L else isoMillis(t.replace(' ', 'T'))
        }.takeIf { it > 0L } ?: run {
            val date = e.str("dateEvent").trim()
            val time = e.str("strTime").trim().ifBlank { "00:00:00" }
            if (date.isBlank()) 0L else isoMillis("${date}T$time")
        }
        val detail = when (state) {
            "post" -> "FT"
            "in" -> "Live"
            else -> e.str("strTime").take(5)
        }
        fun team(name: String, score: Int?, home: Boolean): Team = Team(
            id = e.str(if (home) "idHomeTeam" else "idAwayTeam"),
            name = name,
            abbr = name.split(' ').mapNotNull { it.firstOrNull()?.uppercaseChar()?.toString() }.take(3).joinToString("").ifBlank { name.take(3).uppercase(Locale.US) },
            logo = e.str("str${if (home) "Home" else "Away"}TeamBadge").takeIf { it.startsWith("http") },
            color = null,
            score = score,
            record = null,
            form = emptyList(),
            home = home,
            winner = score != null && (if (home) (awayScore != null && score > awayScore) else (homeScore != null && score > homeScore)),
        )
        return Match(
            id = e.str("idEvent"),
            name = e.str("strEvent").ifBlank { "$homeName vs $awayName" },
            start = start,
            state = state,
            detail = detail,
            venue = e.strOrNull("strVenue"),
            broadcast = null,
            home = team(homeName, homeScore, true),
            away = team(awayName, awayScore, false),
            odds = null,
        )
    }

    private suspend fun parseTsdbStandings(leagueId: String): List<Standing> {
        val season = java.time.LocalDate.now().year.toString()
        val root = attempt {
            JSONObject(Net.get("https://www.thesportsdb.com/api/v1/json/123/lookuptable.php?l=$leagueId&s=$season", timeoutMs = 15_000))
        }.getOrNull() ?: return emptyList()
        val table = root.optJSONArray("table") ?: return emptyList()
        val out = ArrayList<Standing>()
        for (i in 0 until table.length()) {
            val row = table.optJSONObject(i) ?: continue
            out.add(
                Standing(
                    rank = row.str("intRank").toIntOrNull() ?: (i + 1),
                    team = row.str("strTeam"),
                    logo = row.str("strBadge").takeIf { it.startsWith("http") },
                    played = row.strOrNull("intPlayed"),
                    wins = row.strOrNull("intWin"),
                    draws = row.strOrNull("intDraw"),
                    losses = row.strOrNull("intLoss"),
                    points = row.strOrNull("intPoints"),
                    diff = row.strOrNull("intGoalDifference"),
                )
            )
        }
        return out
    }

    private fun parseScoreboard(root: JSONObject): List<Match> {
        val events = root.optJSONArray("events") ?: return emptyList()
        val out = ArrayList<Match>()
        fun readCompetition(event: JSONObject, comp: JSONObject) {
            val competitors = comp.optJSONArray("competitors") ?: return
            var home: Team? = null
            var away: Team? = null
            val fallback = ArrayList<Team>(2)
            for (c in 0 until competitors.length()) {
                val entry = competitors.optJSONObject(c) ?: continue
                val team = parseTeam(entry) ?: continue
                if (fallback.size < 2) fallback += team
                if (entry.str("homeAway") == "home") home = team
                else if (entry.str("homeAway") == "away") away = team
            }
            // A duel needs exactly two sides. An F1 session sends 22 drivers and
            // a golf field 100+ players, all without a home/away tag; those must
            // not become a two-team match. A tennis match sends two.
            if ((home == null || away == null) && competitors.length() != 2) return
            val homeTeam = home ?: fallback.getOrNull(0)?.copy(home = true) ?: return
            val awayTeam = away ?: fallback.firstOrNull { it.id != homeTeam.id }?.copy(home = false) ?: return
            val status = comp.optJSONObject("status") ?: event.optJSONObject("status")
            val statusType = status?.optJSONObject("type")
            val state = statusType?.str("state").orEmpty().ifBlank { "pre" }
            val detail = statusType?.str("shortDetail").orEmpty()
                .ifBlank { statusType?.str("detail").orEmpty() }
            val compId = comp.str("id").ifBlank { event.str("id") }
            val matchName = comp.str("shortName").ifBlank { event.str("shortName").ifBlank { event.str("name") } }
            val startRaw = comp.str("date").ifBlank { event.str("date") }
            out.add(
                Match(
                    id = compId,
                    name = matchName,
                    start = isoMillis(startRaw),
                    state = state,
                    detail = detail,
                    venue = comp.optJSONObject("venue")?.strOrNull("fullName"),
                    broadcast = parseBroadcasts(comp).firstOrNull(),
                    broadcasts = parseBroadcasts(comp),
                    home = homeTeam,
                    away = awayTeam,
                    odds = parseOdds(comp),
                    clock = status?.str("displayClock").orEmpty(),
                ),
            )
        }
        for (i in 0 until events.length()) {
            val event = events.optJSONObject(i) ?: continue
            val comps = event.optJSONArray("competitions")
            if (comps != null && comps.length() > 0) {
                for (k in 0 until minOf(comps.length(), 16)) {
                    comps.optJSONObject(k)?.let { readCompetition(event, it) }
                }
            } else {
                // Tennis nests matches under groupings[].competitions[].
                val groupings = event.optJSONArray("groupings") ?: continue
                for (g in 0 until groupings.length()) {
                    val gComps = groupings.optJSONObject(g)?.optJSONArray("competitions") ?: continue
                    for (k in 0 until minOf(gComps.length(), 16)) {
                        gComps.optJSONObject(k)?.let { readCompetition(event, it) }
                    }
                }
            }
        }
        return out.distinctBy { it.id }.sortedBy { it.start }
    }

    /** Extract all broadcast network names from ESPN's broadcasts[] and geoBroadcasts[]. */
    private fun parseBroadcasts(comp: JSONObject): List<String> {
        val out = LinkedHashSet<String>()
        val broadcasts = comp.optJSONArray("broadcasts")
        if (broadcasts != null) {
            for (i in 0 until broadcasts.length()) {
                val names = broadcasts.optJSONObject(i)?.optJSONArray("names") ?: continue
                for (j in 0 until names.length()) {
                    names.strOrNull(j)?.trim()?.takeIf { it.isNotEmpty() }?.let(out::add)
                }
            }
        }
        val geo = comp.optJSONArray("geoBroadcasts")
        if (geo != null) {
            for (i in 0 until geo.length()) {
                val shortName = geo.optJSONObject(i)?.optJSONObject("media")?.strOrNull("shortName")
                    ?.trim()?.takeIf { it.isNotEmpty() }
                if (shortName != null) out.add(shortName)
            }
        }
        return out.toList()
    }

    private fun parseTeam(entry: JSONObject): Team? {
        val team = entry.optJSONObject("team")
        val athlete = if (team == null) entry.optJSONObject("athlete") else null
        val src = team ?: athlete ?: return null
        val logo = src.strOrNull("logo")
            ?: src.optJSONArray("logos")?.optJSONObject(0)?.strOrNull("href")
            ?: src.optJSONObject("flag")?.strOrNull("href")
            ?: src.optJSONObject("headshot")?.strOrNull("href")
        val formText = entry.str("form")
        val name = src.str("displayName").ifBlank { src.str("fullName").ifBlank { src.str("name") } }
        if (name.isBlank()) return null
        val scoreRaw = entry.opt("score")
        val score = when (scoreRaw) {
            is Number -> scoreRaw.toInt()
            is String -> scoreRaw.toIntOrNull()
            is JSONObject -> scoreRaw.str("displayValue").toIntOrNull() ?: scoreRaw.optInt("value", Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }
            null -> null
            else -> null
        }
        return Team(
            id = src.str("id").ifBlank { entry.str("id") },
            name = name,
            abbr = src.strOrNull("abbreviation")
                ?: src.str("shortDisplayName").ifBlank { name }.trim().take(3).uppercase(Locale.US),
            logo = logo,
            color = src.str("color").trim()
                .takeIf { it.length == 6 && it.all(Char::isLetterOrDigit) },
            score = score,
            record = entry.optJSONArray("records")?.optJSONObject(0)?.strOrNull("summary"),
            form = if (formText.isBlank()) emptyList() else formText.map { it.toString() },
            home = entry.str("homeAway") == "home",
            winner = entry.optBoolean("winner"),
        )
    }

    private fun parseOdds(comp: JSONObject): Odds? {
        val o = comp.optJSONArray("odds")?.optJSONObject(0) ?: return null
        val home = o.optJSONObject("homeTeamOdds")
        val away = o.optJSONObject("awayTeamOdds")
        val ou = o.optDouble("overUnder", Double.NaN)
        return Odds(
            provider = o.optJSONObject("provider")?.str("name").orEmpty(),
            line = o.strOrNull("details"),
            overUnder = if (ou.isNaN()) null else ou,
            homeMoney = moneyLine(home),
            awayMoney = moneyLine(away),
        )
    }

    /** A moneyline can arrive as a number or as a string such as "-110". */
    private fun moneyLine(o: JSONObject?): Int? = o?.let {
        it.strOrNull("moneyLine")?.toIntOrNull() ?: it.optInt("moneyLine", 0).takeIf { v -> v != 0 }
    }

    /** Adds the detail only the summary endpoint carries. */
    private fun enrich(match: Match, summary: JSONObject): Match {
        val form = parseRuns(summary.optJSONArray("lastFiveGames"))
        val h2hRuns = parseRuns(summary.optJSONArray("headToHeadGames"))
        val homeRun = h2hRuns.firstOrNull { it.team.equals(match.home.name, true) }
        val h2h = if (homeRun != null) {
            homeRun.results
        } else {
            val awayRun = h2hRuns.firstOrNull { it.team.equals(match.away.name, true) }
            if (awayRun != null) {
                awayRun.results.map { r ->
                    val flipped = when (r.outcome) {
                        "W" -> "L"
                        "L" -> "W"
                        else -> r.outcome
                    }
                    r.copy(outcome = flipped)
                }
            } else {
                h2hRuns.firstOrNull()?.results.orEmpty()
            }
        }
        val players = parseLeaders(summary.optJSONArray("leaders"))
        val injuries = parseInjuries(summary.optJSONArray("injuries"))
        val extraOdds = parsePickOdds(summary)
        val headline = summary.optJSONObject("news")?.optJSONArray("articles")
            ?.optJSONObject(0)?.strOrNull("headline")
        val stats = parseTeamStats(summary.optJSONObject("boxscore"), match)
        val predictor = parsePredictor(summary, match)
        val plays = parsePlays(summary)
        val gameInfo = parseGameInfo(summary)
        val lineups = parseLineups(summary, match)
        val shots = parseShots(summary, match)
        return match.copy(
            form = form,
            h2h = h2h.take(5),
            players = players,
            injuries = injuries,
            odds = match.odds ?: extraOdds,
            headline = headline,
            stats = stats,
            predictor = predictor,
            plays = plays,
            gameInfo = gameInfo,
            lineups = lineups,
            shots = shots,
        )
    }

    /** "last five" and "head to head" blocks share one shape. */
    private fun parseRuns(array: JSONArray?): List<TeamRun> {
        if (array == null) return emptyList()
        val out = ArrayList<TeamRun>()
        for (i in 0 until array.length()) {
            val block = array.optJSONObject(i) ?: continue
            val team = block.optJSONObject("team")?.str("displayName").orEmpty()
            val events = block.optJSONArray("events") ?: continue
            val results = ArrayList<Result>()
            for (e in 0 until events.length()) {
                val event = events.optJSONObject(e) ?: continue
                val homeScore = event.str("homeTeamScore").toIntOrNull()
                val awayScore = event.str("awayTeamScore").toIntOrNull()
                val score = if (homeScore != null && awayScore != null) {
                    "$homeScore-$awayScore"
                } else event.str("score")
                val outcome = event.str("gameResult").take(1).uppercase(Locale.US)
                results.add(
                    Result(
                        date = isoMillis(event.str("gameDate")),
                        score = score,
                        outcome = outcome,
                        opponent = null,
                    ),
                )
            }
            out.add(TeamRun(team, results.take(5)))
        }
        return out
    }

    private fun parseLeaders(array: JSONArray?): List<Player> {
        if (array == null) return emptyList()
        val out = ArrayList<Player>()
        for (i in 0 until array.length()) {
            val block = array.optJSONObject(i) ?: continue
            val team = block.optJSONObject("team")?.str("displayName").orEmpty()
            val categories = block.optJSONArray("leaders") ?: continue
            for (c in 0 until minOf(categories.length(), 3)) {
                val category = categories.optJSONObject(c) ?: continue
                val label = category.str("displayName")
                val rows = category.optJSONArray("leaders") ?: continue
                for (r in 0 until minOf(rows.length(), 2)) {
                    val row = rows.optJSONObject(r) ?: continue
                    val athlete = row.optJSONObject("athlete") ?: continue
                    val name = athlete.str("displayName")
                        .ifBlank { athlete.str("fullName") }
                    if (name.isBlank()) continue
                    if (out.any { it.name == name && it.team == team }) continue
                    out.add(
                        Player(
                            name = name,
                            team = team,
                            position = athlete.optJSONObject("position")?.strOrNull("abbreviation"),
                            headshot = athlete.optJSONObject("headshot")?.strOrNull("href"),
                            statLabel = label,
                            stat = row.str("displayValue"),
                        ),
                    )
                }
            }
        }
        return out
    }

    private fun parseInjuries(array: JSONArray?): List<Injury> {
        if (array == null) return emptyList()
        val out = ArrayList<Injury>()
        for (i in 0 until array.length()) {
            val block = array.optJSONObject(i) ?: continue
            val team = block.optJSONObject("team")?.str("displayName").orEmpty()
            val list = block.optJSONArray("injuries") ?: continue
            for (j in 0 until minOf(list.length(), 2)) {
                val injury = list.optJSONObject(j) ?: continue
                val athlete = injury.optJSONObject("athlete") ?: continue
                val name = athlete.str("displayName").ifBlank { athlete.str("fullName") }
                if (name.isBlank()) continue
                val status = injury.str("status")
                    .ifBlank { injury.optJSONObject("details")?.str("type").orEmpty() }
                    .ifBlank { "Out" }
                out.add(
                    Injury(
                        team = team,
                        player = name,
                        status = status,
                        note = athlete.optJSONObject("position")?.strOrNull("abbreviation"),
                    ),
                )
            }
        }
        return out
    }

    private fun parseStandings(root: JSONObject): List<Standing> {
        val entries = ArrayList<JSONObject>()
        collectEntries(root, entries)
        val out = ArrayList<Pair<Standing, Double>>()
        entries.forEachIndexed { index, entry ->
            val team = entry.optJSONObject("team") ?: return@forEachIndexed
            val stats = entry.optJSONArray("stats") ?: return@forEachIndexed
            val map = HashMap<String, String>()
            for (i in 0 until stats.length()) {
                val stat = stats.optJSONObject(i) ?: continue
                val name = stat.str("name")
                val value = stat.str("displayValue")
                if (name.isNotBlank() && value.isNotBlank()) map[name] = value
            }
            // Rugby league and union name the same figures gamesWon, gamesLost and gamesDrawn.
            val wins = map["wins"] ?: map["otWins"] ?: map["gamesWon"]
            val losses = map["losses"] ?: map["otLosses"] ?: map["gamesLost"]
            val ties = map["ties"] ?: map["draws"] ?: map["gamesDrawn"]
            val winPct = map["winPercent"]?.toDoubleOrNull()
                ?: map["points"]?.toDoubleOrNull()
                ?: wins?.toDoubleOrNull()
                ?: 0.0
            val rank = map["rank"]?.toIntOrNull()
                ?: map["playoffSeed"]?.toIntOrNull()
                ?: (index + 1)
            out.add(
                Standing(
                    rank = rank,
                    team = team.str("displayName"),
                    logo = team.strOrNull("logo")
                        ?: team.optJSONArray("logos")?.optJSONObject(0)?.strOrNull("href"),
                    played = map["gamesPlayed"],
                    wins = wins,
                    draws = ties,
                    losses = losses,
                    // Basketball's "points" is a scoring margin such as "-7.5", not a table total.
                    points = map["points"]?.takeIf { raw ->
                        raw.toDoubleOrNull()?.let { it >= 0.0 && it == Math.floor(it) } == true
                    },
                    diff = map["pointDifferential"] ?: map["differential"] ?: map["pointsDifference"],
                ) to winPct,
            )
        }
        return out
            .sortedWith(compareBy<Pair<Standing, Double>> { it.first.rank }.thenByDescending { it.second })
            .map { it.first }
            .distinctBy { it.team }
    }

    private fun collectEntries(node: JSONObject, out: MutableList<JSONObject>) {
        node.optJSONObject("standings")?.optJSONArray("entries")?.let { array ->
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let(out::add)
            }
        }
        node.optJSONArray("children")?.let { children ->
            for (i in 0 until children.length()) {
                children.optJSONObject(i)?.let { collectInto(it, out) }
            }
        }
    }

    private fun collectInto(node: JSONObject, out: MutableList<JSONObject>) = collectEntries(node, out)

    /**
     * Parses ESPN / TheSportsDB ISO-8601 stamps (including short "2026-12-09T00:00Z"
     * and numeric timezone offsets like "+00:00" or "-05:00").
     */
    private fun isoMillis(value: String): Long {
        val text = value.trim()
        if (text.isEmpty()) return 0L
        var normalized = if (text.length == 17 && text.endsWith("Z")) {
            text.dropLast(1) + ":00Z"
        } else if (text.length == 16 && text[10] == 'T') {
            "$text:00"
        } else text
        // Convert compact numeric offsets like +0000 / -0500 to +00:00 / -05:00 for OffsetDateTime.
        normalized = COMPACT_OFFSET_RE.replace(normalized) { m ->
            "${m.groupValues[1]}${m.groupValues[2]}:${m.groupValues[3]}"
        }
        runCatching { return java.time.OffsetDateTime.parse(normalized).toInstant().toEpochMilli() }
        runCatching { return Instant.parse(normalized).toEpochMilli() }
        val hasZone = normalized.endsWith("Z", true) || ISO_ZONE_RE.containsMatchIn(normalized)
        if (!hasZone) {
            runCatching { return Instant.parse("${normalized}Z").toEpochMilli() }
        }
        return 0L
    }

    private val ISO_ZONE_RE = Regex("""[+-]\d{2}:?\d{2}$""")
    private val COMPACT_OFFSET_RE = Regex("""([+-])(\d{2})(\d{2})$""")

    private fun parseTeamStats(box: JSONObject?, match: Match): List<Stat> {
        val teams = box?.optJSONArray("teams") ?: return emptyList()
        if (teams.length() < 2) return emptyList()
        val byHome = LinkedHashMap<String, Pair<String, Double?>>()
        val byAway = LinkedHashMap<String, Pair<String, Double?>>()
        for (i in 0 until teams.length()) {
            val teamObj = teams.optJSONObject(i) ?: continue
            val isHome = teamObj.str("homeAway") == "home" ||
                (match.home.id.isNotBlank() && teamObj.optJSONObject("team")?.str("id") == match.home.id)
            val target = if (isHome) byHome else byAway
            val stats = teamObj.optJSONArray("statistics") ?: continue
            for (s in 0 until stats.length()) {
                val stat = stats.optJSONObject(s) ?: continue
                val label = stat.str("label").ifBlank { stat.str("name").replaceFirstChar { it.uppercase() } }
                if (label.isBlank()) continue
                val display = stat.str("displayValue").ifBlank { stat.str("value") }
                val value = stat.optDouble("value", Double.NaN).let { if (it.isNaN()) display.toDoubleOrNull() else it }
                target[label] = display to value
            }
        }
        if (byHome.isEmpty() || byAway.isEmpty()) return emptyList()
        val keys = byHome.keys.filter { it in byAway.keys }
        val preferred = listOf("Possession", "Shots", "Shots on Goal", "Total Shots", "Corners", "Fouls", "Saves", "Passing Yards", "Rushing Yards", "Total Yards", "Rebounds", "Assists", "Turnovers", "Field Goal %", "3PT %", "Free Throw %")
        val ordered = (preferred.filter { it in keys } + keys.filter { it !in preferred }).take(8)
        return ordered.mapNotNull { key ->
            val h = byHome[key] ?: return@mapNotNull null
            val a = byAway[key] ?: return@mapNotNull null
            if (h.first.isBlank() && a.first.isBlank()) return@mapNotNull null
            Stat(key, h.first, a.first, h.second, a.second)
        }
    }

    private fun parsePredictor(summary: JSONObject, match: Match): Predictor? {
        summary.optJSONObject("predictor")?.let { pred ->
            val homePct = pred.optJSONObject("homeTeam")?.optDouble("gameProjection", Double.NaN)
                ?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)
            val awayPct = pred.optJSONObject("awayTeam")?.optDouble("gameProjection", Double.NaN)
                ?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)
            if (homePct != null && awayPct != null) {
                // Some feeds send each side as a share of 100, others as raw points.
                val total = homePct + awayPct
                val home = if (total > 100.0) homePct * 100.0 / total else homePct
                val away = if (total > 100.0) awayPct * 100.0 / total else awayPct
                val draw = (100.0 - home - away).coerceIn(0.0, 100.0)
                return Predictor(home, away, draw)
            }
        }
        // winprobability array (last point)
        val arr = summary.optJSONArray("winprobability") ?: return null
        if (arr.length() == 0) return null
        val last = arr.optJSONObject(arr.length() - 1) ?: return null
        val hc = last.optDouble("homeWinPercentage", Double.NaN)
        val ac = last.optDouble("awayWinPercentage", Double.NaN)
        val tie = last.optDouble("tiePercentage", 0.0).let { if (it.isNaN()) 0.0 else it }
        if (hc.isNaN()) return null
        // Scale uniformly: ESPN winprobability uses 0..1 fractions, whereas percentages use 0..100.
        val unitScale = hc <= 1.0 && (ac.isNaN() || ac <= 1.0) && tie <= 1.0
        val factor = if (unitScale) 100.0 else 1.0
        val home = (hc * factor).coerceIn(0.0, 100.0)
        val drawPct = (tie * factor).coerceIn(0.0, 100.0)
        val away = if (ac.isNaN()) (100.0 - home - drawPct).coerceAtLeast(0.0) else (ac * factor).coerceIn(0.0, 100.0)
        return Predictor(home, away, drawPct)
    }

    private fun parsePlays(summary: JSONObject): List<PlayEvent> {
        val out = ArrayList<PlayEvent>()

        /** Basketball and hockey name a play's team by id only; the match header has the short name. */
        fun teamOf(p: JSONObject): String? {
            val team = p.optJSONObject("team") ?: return null
            team.strOrNull("abbreviation")?.let { return it }
            val id = team.str("id")
            val header = summary.optJSONObject("header")?.optJSONArray("competitors")
            if (header != null && id.isNotBlank()) {
                for (i in 0 until header.length()) {
                    val side = header.optJSONObject(i) ?: continue
                    if (side.optJSONObject("team")?.str("id") == id) side.strOrNull("abbreviation")?.let { return it }
                }
            }
            return team.strOrNull("displayName")
        }

        fun add(p: JSONObject, withScore: Boolean) {
            val text = p.str("text").ifBlank { p.optJSONObject("type")?.str("text").orEmpty() }
            if (text.isBlank()) return
            val clockObj = p.opt("clock")
            val clock = when (clockObj) {
                is JSONObject -> clockObj.str("displayValue")
                is String -> clockObj
                null -> ""
                else -> ""
            }
            val periodObj = p.optJSONObject("period")
            val period = periodObj?.strOrNull("number")?.let { "P$it" } ?: periodObj?.str("displayValue").orEmpty()
            out.add(
                PlayEvent(
                    clock = clock,
                    period = period,
                    text = text,
                    team = teamOf(p),
                    homeScore = if (withScore) p.strOrNull("homeScore") else null,
                    awayScore = if (withScore) p.strOrNull("awayScore") else null,
                ),
            )
        }

        // scoringPlays is compact and cross-sport.
        val scoring = summary.optJSONArray("scoringPlays")
        if (scoring != null) {
            for (i in 0 until scoring.length()) scoring.optJSONObject(i)?.let { add(it, withScore = true) }
        }
        if (out.isEmpty()) {
            // Soccer keeps its key moments in keyEvents, and the NFL files its full
            // play list under drives. Other sports list plays directly.
            val drives = summary.optJSONObject("drives")?.optJSONArray("previous")
            val underDrives = JSONArray()
            if (drives != null) {
                for (i in 0 until drives.length()) {
                    val plays = drives.optJSONObject(i)?.optJSONArray("plays") ?: continue
                    for (j in 0 until plays.length()) plays.optJSONObject(j)?.let { underDrives.put(it) }
                }
            }
            val plays = summary.optJSONArray("keyEvents")
                ?: summary.optJSONObject("plays")?.optJSONArray("items")
                ?: summary.optJSONArray("plays")
                ?: underDrives.takeIf { it.length() > 0 }
            if (plays != null) {
                val start = (plays.length() - 8).coerceAtLeast(0)
                for (i in start until plays.length()) plays.optJSONObject(i)?.let { add(it, withScore = false) }
            }
        }
        return out.takeLast(8).reversed()
    }

    private fun parseGameInfo(summary: JSONObject): GameInfo? {
        val gi = summary.optJSONObject("gameInfo") ?: return null
        val attendance = (gi.strOrNull("attendance") ?: gi.optInt("attendance", 0).takeIf { it > 0 }?.toString())
            ?.filter { it.isDigit() }?.toLongOrNull()?.takeIf { it > 0 }
            ?.let { "%,d".format(Locale.US, it) }
        val officials = ArrayList<String>()
        val off = gi.optJSONArray("officials")
        if (off != null) {
            for (i in 0 until off.length()) {
                val o = off.optJSONObject(i) ?: continue
                val name = o.str("displayName").ifBlank { o.str("fullName") }
                if (name.isNotBlank()) officials.add(name)
            }
        }
        val weather = gi.optJSONObject("weather")?.let { w ->
            val temp = w.str("displayValue").ifBlank {
                w.optInt("temperature", Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }?.let { "$it F" }.orEmpty()
            }
            val gust = w.strOrNull("gust")?.takeIf { g -> g.toDoubleOrNull()?.let { it > 0.0 } ?: true }
            listOfNotNull(temp.takeIf { it.isNotBlank() }, gust?.let { "gust $it" }).joinToString(", ").ifBlank { null }
        }
        if (attendance == null && officials.isEmpty() && weather == null) return null
        return GameInfo(attendance = attendance, officials = officials.take(3), weather = weather, note = null)
    }

    private fun parseLineups(summary: JSONObject, match: Match): List<Lineup> {
        val out = ArrayList<Lineup>()
        val rosters = summary.optJSONArray("rosters")
        if (rosters != null) {
            for (i in 0 until rosters.length()) {
                val block = rosters.optJSONObject(i) ?: continue
                val teamName = block.optJSONObject("team")?.str("displayName").orEmpty()
                val isHome = block.str("homeAway") == "home" || teamName == match.home.name
                val formation = block.strOrNull("formation")
                // Australian football lists its players under playerPositions, not roster.
                val roster = block.optJSONArray("roster") ?: block.optJSONArray("playerPositions") ?: continue
                val players = ArrayList<RosterEntry>()
                for (j in 0 until roster.length()) {
                    val e = roster.optJSONObject(j) ?: continue
                    val athlete = e.optJSONObject("athlete") ?: e
                    val name = athlete.str("displayName").ifBlank { athlete.str("shortName") }
                    if (name.isBlank()) continue
                    val pos = e.optJSONObject("position")?.strOrNull("abbreviation")
                        ?: athlete.optJSONObject("position")?.strOrNull("abbreviation")
                    val starter = e.optBoolean("starter") || e.str("starter").equals("true", true)
                    val headshot = athlete.optJSONObject("headshot")?.strOrNull("href")
                    players.add(RosterEntry(name, pos, starter, headshot))
                }
                if (players.isNotEmpty()) out.add(Lineup(teamName.ifBlank { if (isHome) match.home.name else match.away.name }, formation, players.take(18)))
            }
        }
        if (out.isNotEmpty()) return out
        // fallback: boxscore.players
        val boxPlayers = summary.optJSONObject("boxscore")?.optJSONArray("players") ?: return out
        for (i in 0 until boxPlayers.length()) {
            val teamBlock = boxPlayers.optJSONObject(i) ?: continue
            val teamName = teamBlock.optJSONObject("team")?.str("displayName").orEmpty()
            val stats = teamBlock.optJSONArray("statistics") ?: continue
            val players = ArrayList<RosterEntry>()
            for (s in 0 until stats.length()) {
                val statBlock = stats.optJSONObject(s) ?: continue
                val athletes = statBlock.optJSONArray("athletes") ?: continue
                for (a in 0 until athletes.length()) {
                    val row = athletes.optJSONObject(a) ?: continue
                    val athlete = row.optJSONObject("athlete") ?: continue
                    val name = athlete.str("displayName").ifBlank { athlete.str("shortName") }
                    if (name.isBlank() || players.any { it.name == name }) continue
                    val pos = athlete.optJSONObject("position")?.strOrNull("abbreviation")
                    val starter = row.optBoolean("starter")
                    players.add(RosterEntry(name, pos, starter, athlete.optJSONObject("headshot")?.strOrNull("href")))
                    if (players.size >= 15) break
                }
                if (players.size >= 15) break
            }
            if (players.isNotEmpty()) out.add(Lineup(teamName, null, players))
        }
        return out
    }

    private fun parseShots(summary: JSONObject, match: Match): List<Shot> {
        val out = ArrayList<Shot>()
        fun addFrom(arr: JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                // The flag alone is the mark. Matching "Shot" in the text also
                // took "Shot Clock Turnover" for a shot.
                if (!p.optBoolean("shootingPlay")) continue
                val abbr = p.optJSONObject("type")?.str("abbreviation").orEmpty().lowercase(Locale.US)
                // Hockey flags every play (hits, faceoffs, penalties) and names its
                // types in words: only its real shot types count.
                if (abbr.any { it.isLetter() } && abbr !in SHOT_TYPES) continue
                val coord = p.optJSONObject("coordinate") ?: continue
                val x = coord.optDouble("x", Double.NaN)
                val y = coord.optDouble("y", Double.NaN)
                if (!x.isFinite() || !y.isFinite() || kotlin.math.abs(x) > 10_000.0 || kotlin.math.abs(y) > 10_000.0) continue
                val home = (match.home.id.isNotBlank() && p.optJSONObject("team")?.str("id") == match.home.id) || p.str("homeAway") == "home"
                val made = p.optBoolean("scoringPlay") || p.str("scoreValue").toIntOrNull()?.let { it > 0 } == true
                val label = p.optJSONObject("type")?.strOrNull("text")
                out.add(Shot(x, y, made, home, label))
                if (out.size >= 80) return
            }
        }
        addFrom(summary.optJSONArray("plays"))
        if (out.isEmpty()) addFrom(summary.optJSONObject("plays")?.optJSONArray("items"))
        if (out.isEmpty()) addFrom(summary.optJSONArray("scoringPlays"))
        if (out.isEmpty()) {
            // Soccer gives its key events a place on the pitch, not a coordinate object.
            val key = summary.optJSONArray("keyEvents")
            if (key != null) {
                for (i in 0 until key.length()) {
                    val p = key.optJSONObject(i) ?: continue
                    val x = p.optDouble("fieldPositionX", Double.NaN)
                    val y = p.optDouble("fieldPositionY", Double.NaN)
                    if (!x.isFinite() || !y.isFinite()) continue
                    val home = (match.home.id.isNotBlank() && p.optJSONObject("team")?.str("id") == match.home.id) || p.str("homeAway") == "home"
                    out.add(Shot(x, y, p.optBoolean("scoringPlay"), home, p.optJSONObject("type")?.strOrNull("text")))
                    if (out.size >= 80) break
                }
            }
        }
        return out
    }

    /** Hockey's shot types, as its feed abbreviates them. */
    private val SHOT_TYPES = setOf("goal", "shot-on-goal", "shot-missed", "shot-blocked")

    private fun parsePickOdds(summary: JSONObject): Odds? {
        val pick = summary.optJSONArray("pickcenter")?.optJSONObject(0) ?: return null
        val home = pick.optJSONObject("homeTeamOdds")
        val away = pick.optJSONObject("awayTeamOdds")
        val ou = pick.optDouble("overUnder", Double.NaN)
        return Odds(
            provider = pick.optJSONObject("provider")?.str("name").orEmpty(),
            line = pick.strOrNull("details"),
            overUnder = if (ou.isNaN()) null else ou,
            homeMoney = moneyLine(home),
            awayMoney = moneyLine(away),
        )
    }
}
