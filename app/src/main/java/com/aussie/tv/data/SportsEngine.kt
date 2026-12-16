package com.aussie.tv.data

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.text.RegexOption

/**
 * Sports detection for channels and guide programmes.
 *
 * Three deterministic signals are combined, with a small on-device Naive
 * Bayes classifier as a tie-breaker (trained from the term tables at startup,
 * no network calls and no external AI):
 *
 *   - weighted term hits in the title (strong) and description (weak)
 *   - phrase hits such as "premier league" or "formula 1"
 *   - a local multinomial classifier over the same vocabulary
 *
 * Negative markers ("movie", "documentary", "episode") suppress false
 * positives, and a "Team A vs Team B" parser pulls out the fixture.
 */
object SportsEngine {

    data class Info(
        val sport: String?,
        val label: String,
        val confidence: Int,
        val teams: String?,
        val live: Boolean,
        /** League or cup named in the listing, e.g. NRL, PREMIER LEAGUE. */
        val competition: String? = null,
        /** Sport key from the definition table, e.g. "football". */
        val sportKey: String? = null,
        /** Key into [LEAGUES], or null when the listing names no league. */
        val leagueKey: String? = null,
    ) {
        /** Compact badge shown on a guide block. */
        val badge: String get() = if (sport == null) "" else if (live) "$label - LIVE" else label
    }

    /**
     * One match. The same match can air on many channels, so [channels] holds
     * every copy and [channel] is the best one to start playback on.
     */
    data class Event(
        val channel: Channel,
        val program: Program,
        val info: Info,
        val channels: List<Channel> = listOf(channel),
    ) {
        val headline: String get() = info.teams ?: program.title
        val channelCount: Int get() = channels.size
    }

    private data class Definition(
        val key: String,
        val label: String,
        val terms: List<String>,
    )

    private val DEFINITIONS = listOf(
        Definition("football", "FOOTBALL", listOf(
            "football", "soccer", "premier league", "la liga", "serie a",
            "bundesliga", "ligue 1", "champions league", "europa league",
            "fa cup", "copa del rey", "copa america", "afcon", "world cup",
            "kick off", "goal", "penalty shootout",
        )),
        Definition("basketball", "BASKETBALL", listOf(
            "basketball", "nba", "euroleague", "fiba", "ncaa basketball",
            "finals", "three pointer", "dunk", "playoffs",
        )),
        Definition("cricket", "CRICKET", listOf(
            "cricket", "ipl", "test match", "t20", "one day international",
            "odi", "the ashes", "wicket", "batsman", "boundary",
        )),
        Definition("tennis", "TENNIS", listOf(
            "tennis", "atp", "wta", "grand slam", "wimbledon", "us open",
            "french open", "australian open", "tie break", "ace",
        )),
        Definition("rugby", "RUGBY", listOf(
            "rugby union", "six nations", "super rugby", "rugby championship",
            "scrum", "lineout", "conversion", "webb ellis",
        )),
        Definition("afl", "AFL", listOf(
            "afl", "australian football league", "brownlow", "grand final",
        )),
        Definition("nrl", "NRL", listOf(
            "nrl", "rugby league", "state of origin", "try", "clive churchill",
        )),
        Definition("baseball", "BASEBALL", listOf(
            "baseball", "mlb", "world series", "home run", "inning", "pitcher",
        )),
        Definition("hockey", "ICE HOCKEY", listOf(
            "ice hockey", "nhl", "stanley cup", "puck", "power play",
        )),
        Definition("motorsport", "MOTORSPORT", listOf(
            "formula 1", "formula one", "f1", "motogp", "nascar", "indycar",
            "grand prix", "qualifying", "pit lane", "chequered flag",
        )),
        Definition("boxing", "BOXING", listOf(
            "boxing", "heavyweight", "lightweight", "knockout", "title fight",
            "round", "judges' scorecards",
        )),
        Definition("mma", "MMA", listOf(
            "ufc", "mma", "octagon", "submission", "middleweight", "bellator",
        )),
        Definition("golf", "GOLF", listOf(
            "golf", "pga", "the masters", "open championship", "birdie",
            "eagle", "hole in one", "ryder cup",
        )),
        Definition("racing", "HORSE RACING", listOf(
            "horse racing", "thoroughbred", "melbourne cup", "derby", "racecourse",
        )),
        Definition("olympic", "OLYMPICS", listOf(
            "olympics", "olympic games", "gold medal", "podium", "paralympics",
        )),
        Definition("esports", "ESPORTS", listOf(
            "esports", "league of legends", "dota 2", "counter strike", "csgo",
            "valorant", "worlds",
        )),
        Definition("americanfootball", "NFL", listOf(
            "nfl", "ncaa football", "college football", "super bowl", "touchdown",
            "quarterback", "gridiron",
        )),
        Definition("darts", "DARTS", listOf(
            "darts", "pdc", "world darts championship", "nine dart finish",
        )),
        Definition("snooker", "SNOOKER", listOf(
            "snooker", "world snooker championship", "crucible", "break of 147",
        )),
        Definition("netball", "NETBALL", listOf(
            "netball", "super netball", "constellation cup",
        )),
        Definition("volleyball", "VOLLEYBALL", listOf(
            "volleyball", "fivb", "nations league volleyball",
        )),
    )

    private val SPORT_LABELS: Map<String, String> = DEFINITIONS.associate { it.key to it.label }

    private val STRONG_TERMS: Set<String> = DEFINITIONS.flatMap { it.terms }.toSet()

    /** One place for the fold, declared before the alias tables that use it at init. */
    private val NON_ALNUM = Regex("[^a-z0-9]+")

    /** Definition terms, cleaned once: matching a channel must not re-fold them. */
    private class TermEntry(val clean: String, val phrase: Boolean)

    private val DEFINITION_TERMS: List<TermEntry> = DEFINITIONS
        .flatMap { it.terms }
        .mapNotNull { raw ->
            val clean = raw.replace(NON_ALNUM, " ").trim()
            if (clean.isEmpty()) null else TermEntry(clean, ' ' in raw)
        }

    /** Terms that are one word after folding: cheap whole-token evidence. */
    private val SINGLE_DEF_TERMS: Set<String> = DEFINITION_TERMS
        .filter { !it.phrase }
        .map { it.clean }
        .toSet()

    /** Multi-word terms indexed by their first word, so a phrase scan is short. */
    private class MultiTerm(val padded: String)

    private val MULTI_DEF_BY_FIRST: Map<String, List<MultiTerm>> = DEFINITION_TERMS
        .filter { it.phrase }
        .map { MultiTerm(" ${it.clean} ") }
        .groupBy { m -> m.padded.trim().substringBefore(' ') }

    private val DEF_SINGLE_SETS: List<Set<String>> = DEFINITIONS.map { def ->
        def.terms.asSequence()
            .filter { ' ' !in it }
            .map { it.replace(NON_ALNUM, " ").trim() }
            .filter { it.isNotEmpty() }
            .toHashSet()
    }

    private val DEF_MULTI_PADDED: List<List<String>> = DEFINITIONS.map { def ->
        def.terms.asSequence()
            .filter { ' ' in it }
            .map { it.replace(NON_ALNUM, " ").trim() }
            .filter { it.isNotEmpty() }
            .map { " $it " }
            .toList()
    }

    /** Lowercase, fold punctuation to spaces, and pad for whole-phrase checks. */
    private fun padNorm(text: String): String =
        " " + text.lowercase(Locale.US).replace(NON_ALNUM, " ").trim() + " "

    private val BROADCASTERS = listOf(
        "espn", "eurosport", "dazn", "kayo", "bein", "optus sport", "sky sport",
        "fox sport", "supersport", "sportsnet", "tsn", "foxtel", "league pass",
        "matchday", "stadium", "ppv", "fight pass", "redzone", "tnt sport",
    )

    /**
     * A broadcaster name, matched word by word, so "bein" does not match
     * "Being". One trailing "s" is allowed: "sky sport" names "Sky Sports".
     */
    private fun namesBroadcaster(words: List<String>): Boolean = BROADCASTERS.any { name ->
        val parts = name.split(' ')
        if (parts.size > words.size) return@any false
        (0..words.size - parts.size).any { start ->
            parts.withIndex().all { (i, part) ->
                val word = words[start + i]
                word == part || word == part + "s"
            }
        }
    }

    /**
     * A league, cup or tournament in the hub directory. The directory is
     * fixed, so every league can be browsed even when the loaded guide holds
     * no fixture for it. [aliases] are lowercase and matched against titles.
     */
    data class League(
        val key: String,
        val name: String,
        val short: String,
        val sportKey: String,
        val region: String,
        val aliases: List<String>,
    ) {
        val sportLabel: String get() = SPORT_LABELS[sportKey] ?: sportKey.uppercase(Locale.US)
    }

    private fun league(
        key: String,
        name: String,
        short: String,
        sportKey: String,
        region: String,
        vararg aliases: String,
    ): League = League(key, name, short, sportKey, region, aliases.map { it.lowercase(Locale.US) })

    /**
     * Every league the hub lists, most specific alias first so "nrlw" wins
     * over "nrl" and "cricket world cup" wins over "world cup". Phrase
     * aliases match anywhere in the title, single words match whole tokens.
     */
    val LEAGUES: List<League> = listOf(
        // ---- football ----
        league("ucl", "UEFA Champions League", "UCL", "football", "Europe",
            "uefa champions league", "champions league", "ucl"),
        league("uel", "UEFA Europa League", "UEL", "football", "Europe",
            "uefa europa league", "europa league", "uel"),
        league("uecl", "UEFA Conference League", "UECL", "football", "Europe",
            "uefa conference league", "conference league"),
        league("uwcl", "Women's Champions League", "UWCL", "football", "Europe",
            "women's champions league", "womens champions league"),
        league("epl", "Premier League", "EPL", "football", "England",
            "premier league", "epl", "english premier league"),
        league("efl-championship", "EFL Championship", "EFL", "football", "England",
            "efl championship", "english championship", "sky bet championship"),
        league("efl-league-one", "EFL League One", "L1", "football", "England",
            "efl league one", "league one"),
        league("efl-league-two", "EFL League Two", "L2", "football", "England",
            "efl league two", "league two"),
        league("fa-cup", "FA Cup", "FA CUP", "football", "England", "fa cup"),
        league("carabao-cup", "Carabao Cup", "CARABAO", "football", "England",
            "carabao cup", "efl cup"),
        league("scottish-premiership", "Scottish Premiership", "SPFL", "football", "Scotland",
            "scottish premiership", "spfl"),
        league("la-liga", "La Liga", "LALIGA", "football", "Spain", "la liga", "laliga"),
        league("copa-del-rey", "Copa del Rey", "COPA", "football", "Spain", "copa del rey"),
        league("serie-a", "Serie A", "SERIE A", "football", "Italy", "serie a"),
        league("coppa-italia", "Coppa Italia", "COPPA", "football", "Italy", "coppa italia"),
        league("bundesliga-2", "2. Bundesliga", "BUNDES 2", "football", "Germany",
            "2. bundesliga", "bundesliga 2", "zweite bundesliga"),
        league("bundesliga", "Bundesliga", "BUNDES", "football", "Germany", "bundesliga"),
        league("dfb-pokal", "DFB Pokal", "DFB", "football", "Germany", "dfb pokal", "dfb-pokal"),
        league("ligue-1", "Ligue 1", "LIGUE 1", "football", "France", "ligue 1", "ligue1"),
        league("eredivisie", "Eredivisie", "ERED", "football", "Netherlands", "eredivisie"),
        league("primeira-liga", "Primeira Liga", "PRIMEIRA", "football", "Portugal",
            "primeira liga", "liga portugal"),
        league("super-lig", "Super Lig", "SUPER LIG", "football", "Turkey",
            "super lig", "s\u00FCper lig", "turkish super lig"),
        league("a-league", "A-League", "A-LEAGUE", "football", "Australia",
            "a-league", "a league", "isuzu ute a-league"),
        league("mls", "Major League Soccer", "MLS", "football", "USA", "mls", "major league soccer"),
        league("liga-mx", "Liga MX", "LIGA MX", "football", "Mexico", "liga mx", "liga bbva mx"),
        league("brasileirao", "Brasileirao", "BRASIL", "football", "Brazil",
            "brasileirao", "campeonato brasileiro"),
        league("libertadores", "Copa Libertadores", "LIBERTADORES", "football", "South America",
            "copa libertadores", "libertadores"),
        league("argentina-primera", "Liga Profesional", "ARGENTINA", "football", "Argentina",
            "liga profesional", "primera division argentina"),
        league("saudi-pro-league", "Saudi Pro League", "SAUDI", "football", "Saudi Arabia",
            "saudi pro league", "saudi league", "roshn saudi league"),
        league("j1-league", "J1 League", "J1", "football", "Japan",
            "j1 league", "j-league", "j league"),
        league("k-league", "K League", "K LEAGUE", "football", "South Korea",
            "k league", "k league 1"),
        league("csl", "Chinese Super League", "CSL", "football", "China",
            "chinese super league", "csl"),
        league("isl", "Indian Super League", "ISL", "football", "India",
            "indian super league", "isl"),
        league("fifa-world-cup", "FIFA World Cup", "WORLD CUP", "football", "World",
            "fifa world cup", "world cup qualifier"),
        league("euro", "UEFA Euro", "EURO", "football", "Europe",
            "uefa euro", "european championship"),
        league("copa-america", "Copa America", "COPA AMERICA", "football", "South America",
            "copa america"),
        league("afcon", "Africa Cup of Nations", "AFCON", "football", "Africa",
            "africa cup of nations", "afcon"),
        league("asian-cup", "AFC Asian Cup", "ASIAN CUP", "football", "Asia",
            "afc asian cup", "asian cup"),
        league("nations-league", "UEFA Nations League", "NATIONS", "football", "Europe",
            "uefa nations league", "nations league"),
        league("wsl", "Women's Super League", "WSL", "football", "England",
            "women's super league", "womens super league", "barclays wsl"),
        league("nwsl", "NWSL", "NWSL", "football", "USA", "nwsl"),

        // ---- basketball ----
        league("nba", "NBA", "NBA", "basketball", "USA", "nba"),
        league("nba-g", "NBA G League", "G LEAGUE", "basketball", "USA",
            "nba g league", "g league"),
        league("wnba", "WNBA", "WNBA", "basketball", "USA", "wnba"),
        league("euroleague", "EuroLeague", "EUROLEAGUE", "basketball", "Europe",
            "euroleague", "euro league"),
        league("nbl", "NBL", "NBL", "basketball", "Australia", "nbl"),
        league("ncaa-basketball", "NCAA Basketball", "NCAAB", "basketball", "USA",
            "ncaa basketball", "march madness", "final four"),
        league("fiba-world-cup", "FIBA World Cup", "FIBA", "basketball", "World",
            "fiba world cup", "basketball world cup"),
        league("eurobasket", "EuroBasket", "EUROBASKET", "basketball", "Europe",
            "eurobasket", "euro basket"),

        // ---- cricket ----
        league("ipl", "Indian Premier League", "IPL", "cricket", "India",
            "ipl", "indian premier league"),
        league("bbl", "Big Bash League", "BBL", "cricket", "Australia",
            "big bash league", "big bash", "bbl"),
        league("wbbl", "Women's Big Bash", "WBBL", "cricket", "Australia",
            "women's big bash", "womens big bash", "wbbl"),
        league("the-hundred", "The Hundred", "HUNDRED", "cricket", "England",
            "the hundred", "hundred cricket"),
        league("ashes", "The Ashes", "ASHES", "cricket", "Australia",
            "the ashes", "ashes series"),
        league("t20-world-cup", "T20 World Cup", "T20 WC", "cricket", "World",
            "t20 world cup", "icc t20", "t20 world"),
        league("cricket-world-cup", "Cricket World Cup", "CWC", "cricket", "World",
            "cricket world cup", "icc world cup", "odi world cup"),
        league("sa20", "SA20", "SA20", "cricket", "South Africa", "sa20"),
        league("ilt20", "ILT20", "ILT20", "cricket", "UAE", "ilt20"),
        league("psl", "Pakistan Super League", "PSL", "cricket", "Pakistan",
            "pakistan super league", "psl"),
        league("county-championship", "County Championship", "COUNTY", "cricket", "England",
            "county championship"),
        league("sheffield-shield", "Sheffield Shield", "SHIELD", "cricket", "Australia",
            "sheffield shield"),
        league("test-cricket", "Test Cricket", "TEST", "cricket", "World",
            "test cricket", "test match"),

        // ---- rugby union ----
        league("six-nations", "Six Nations", "6 NATIONS", "rugby", "Europe", "six nations"),
        league("super-rugby", "Super Rugby", "SUPER RUGBY", "rugby", "Oceania",
            "super rugby", "super rugby pacific"),
        league("rugby-championship", "The Rugby Championship", "RUGBY CHAMP", "rugby", "World",
            "rugby championship", "the rugby championship"),
        league("rugby-world-cup", "Rugby World Cup", "RWC", "rugby", "World",
            "rugby world cup", "rwc"),
        league("premiership-rugby", "Premiership Rugby", "PREM RUGBY", "rugby", "England",
            "premiership rugby", "gallagher premiership"),
        league("urc", "United Rugby Championship", "URC", "rugby", "Europe",
            "united rugby championship", "urc"),
        league("rugby-champions-cup", "Champions Cup", "CHAMPIONS CUP", "rugby", "Europe",
            "rugby champions cup", "investec champions cup"),
        league("autumn-nations", "Autumn Nations Series", "AUTUMN", "rugby", "Europe",
            "autumn nations", "autumn internationals"),

        // ---- rugby league ----
        league("nrlw", "NRL Women's", "NRLW", "nrl", "Australia", "nrlw", "nrl women"),
        league("nrl", "NRL", "NRL", "nrl", "Australia", "nrl"),
        league("state-of-origin", "State of Origin", "ORIGIN", "nrl", "Australia",
            "state of origin", "origin series"),
        league("super-league", "Super League", "SUPER LEAGUE", "nrl", "England",
            "betfred super league", "super league"),
        league("challenge-cup", "Challenge Cup", "CHALLENGE", "nrl", "England",
            "challenge cup"),

        // ---- AFL ----
        league("aflw", "AFL Women's", "AFLW", "afl", "Australia", "aflw", "afl women"),
        league("afl", "AFL", "AFL", "afl", "Australia",
            "afl", "australian football league"),

        // ---- baseball ----
        league("mlb", "Major League Baseball", "MLB", "baseball", "USA",
            "mlb", "major league baseball", "world series"),
        league("npb", "NPB", "NPB", "baseball", "Japan",
            "npb", "nippon professional baseball"),
        league("kbo", "KBO League", "KBO", "baseball", "South Korea", "kbo league", "kbo"),
        league("wbc", "World Baseball Classic", "WBC", "baseball", "World",
            "world baseball classic", "wbc"),

        // ---- ice hockey ----
        league("nhl", "NHL", "NHL", "hockey", "USA", "nhl", "stanley cup"),
        league("iihf", "IIHF Worlds", "IIHF", "hockey", "World",
            "iihf worlds", "iihf world championship"),

        // ---- motorsport ----
        league("f1", "Formula 1", "F1", "motorsport", "World",
            "formula 1", "formula one", "f1"),
        league("motogp", "MotoGP", "MOTOGP", "motorsport", "World", "motogp", "moto gp"),
        league("nascar", "NASCAR", "NASCAR", "motorsport", "USA",
            "nascar", "nascar cup series"),
        league("indycar", "IndyCar", "INDYCAR", "motorsport", "USA",
            "indycar", "indy 500"),
        league("supercars", "Supercars", "SUPERCARS", "motorsport", "Australia",
            "supercars", "v8 supercars"),
        league("formula-e", "Formula E", "FORMULA E", "motorsport", "World",
            "formula e", "formula-e"),
        league("wrc", "WRC", "WRC", "motorsport", "World",
            "wrc", "world rally championship"),
        league("dakar", "Dakar Rally", "DAKAR", "motorsport", "World",
            "dakar rally", "dakar"),

        // ---- boxing and MMA ----
        league("world-boxing", "World Boxing", "BOXING", "boxing", "World",
            "boxing", "title fight", "heavyweight title"),
        league("ufc", "UFC", "UFC", "mma", "World", "ufc"),
        league("pfl", "PFL", "PFL", "mma", "USA", "pfl", "professional fighters league"),
        league("bellator", "Bellator", "BELLATOR", "mma", "USA", "bellator"),
        league("one-championship", "ONE Championship", "ONE", "mma", "Asia",
            "one championship", "one fc"),

        // ---- tennis ----
        league("wimbledon", "Wimbledon", "WIMBLEDON", "tennis", "England",
            "wimbledon", "the championships"),
        league("us-open", "US Open", "US OPEN", "tennis", "USA",
            "us open", "flushing meadows"),
        league("french-open", "Roland Garros", "ROLAND GARROS", "tennis", "France",
            "french open", "roland garros"),
        league("australian-open", "Australian Open", "AUS OPEN", "tennis", "Australia",
            "australian open"),
        league("atp", "ATP Tour", "ATP", "tennis", "World", "atp", "atp finals"),
        league("wta", "WTA Tour", "WTA", "tennis", "World", "wta", "wta finals"),
        league("davis-cup", "Davis Cup", "DAVIS", "tennis", "World", "davis cup"),
        league("bjkc", "Billie Jean King Cup", "BJKC", "tennis", "World",
            "billie jean king cup", "fed cup"),
        league("laver-cup", "Laver Cup", "LAVER", "tennis", "World", "laver cup"),

        // ---- golf ----
        league("pga", "PGA Tour", "PGA", "golf", "USA", "pga tour", "pga championship", "pga"),
        league("dp-world-tour", "DP World Tour", "DP WORLD", "golf", "Europe",
            "dp world tour", "european tour"),
        league("liv-golf", "LIV Golf", "LIV", "golf", "World", "liv golf", "liv"),
        league("masters", "The Masters", "MASTERS", "golf", "USA",
            "the masters", "masters tournament"),
        league("open-championship", "The Open", "THE OPEN", "golf", "England",
            "the open championship", "open championship"),
        league("us-open-golf", "US Open Golf", "US OPEN GOLF", "golf", "USA",
            "us open golf", "u.s. open golf"),
        league("ryder-cup", "Ryder Cup", "RYDER CUP", "golf", "World", "ryder cup"),
        league("presidents-cup", "Presidents Cup", "PRESIDENTS", "golf", "World",
            "presidents cup"),
        league("lpga", "LPGA", "LPGA", "golf", "USA", "lpga"),

        // ---- horse racing ----
        league("melbourne-cup", "Melbourne Cup", "MELB CUP", "racing", "Australia",
            "melbourne cup"),
        league("kentucky-derby", "Kentucky Derby", "KENTUCKY", "racing", "USA",
            "kentucky derby"),
        league("grand-national", "Grand National", "NATIONAL", "racing", "England",
            "grand national"),
        league("royal-ascot", "Royal Ascot", "ASCOT", "racing", "England", "royal ascot"),
        league("breeders-cup", "Breeders' Cup", "BREEDERS", "racing", "USA",
            "breeders cup", "breeders' cup"),

        // ---- multi-sport events ----
        league("olympics", "Olympic Games", "OLYMPICS", "olympic", "World",
            "olympic games", "olympics", "summer olympics"),
        league("winter-olympics", "Winter Olympics", "WINTER", "olympic", "World",
            "winter olympics", "winter games"),
        league("paralympics", "Paralympics", "PARA", "olympic", "World",
            "paralympics", "paralympic games"),
        league("commonwealth-games", "Commonwealth Games", "COMM GAMES", "olympic", "World",
            "commonwealth games"),

        // ---- esports ----
        league("lol-worlds", "League of Legends Worlds", "LOL WORLDS", "esports", "World",
            "league of legends worlds", "lol worlds"),
        league("the-international", "The International", "TI", "esports", "World",
            "the international", "dota 2 international"),
        league("valorant-champions", "Valorant Champions", "VALORANT", "esports", "World",
            "valorant champions", "valorant"),
        league("cs2-major", "CS2 Major", "CS2 MAJOR", "esports", "World",
            "cs2 major", "counter strike major", "csgo major"),
        league("esl-pro-league", "ESL Pro League", "ESL", "esports", "World",
            "esl pro league"),

        // ---- other sports ----
        league("nfl", "NFL", "NFL", "americanfootball", "USA", "nfl"),
        league("ncaa-football", "NCAA Football", "NCAAF", "americanfootball", "USA",
            "ncaa football", "college football"),
        league("pdc-darts", "PDC World Championship", "DARTS", "darts", "World",
            "world darts championship", "pdc world championship", "pdc darts"),
        league("snooker-worlds", "World Snooker Championship", "SNOOKER", "snooker", "World",
            "world snooker championship", "snooker worlds"),
        league("super-netball", "Super Netball", "NETBALL", "netball", "Australia",
            "super netball", "netball"),
        league("vnl", "Volleyball Nations League", "VNL", "volleyball", "World",
            "volleyball nations league", "vnl volleyball"),
    )

    private val LEAGUE_BY_KEY: Map<String, League> = LEAGUES.associateBy { it.key }

    /** A league for its directory key, or null for an unknown key. */
    fun league(key: String?): League? = if (key == null) null else LEAGUE_BY_KEY[key]

    /** League directory grouped by sport, in the order the sports are listed. */
    fun leaguesBySport(): List<Pair<String, List<League>>> {
        val order = DEFINITIONS.map { it.label }
        return LEAGUES.groupBy { it.sportLabel }
            .toList()
            .sortedBy { (label, _) -> order.indexOf(label).let { if (it < 0) Int.MAX_VALUE else it } }
    }

    /**
     * Zero-regex ASCII normalizer: lowers A-Z, collapses non-alnum runs to single
     * spaces, and returns both the padded string (" word1 word2 ") and word list.
     */
    private fun padAndWords(text: String): Pair<String, List<String>> {
        val len = text.length
        val words = ArrayList<String>(8)
        val sb = StringBuilder(len + 2)
        sb.append(' ')
        var start = -1
        for (i in 0 until len) {
            val raw = text[i]
            val c = if (raw in 'A'..'Z') (raw.code + 32).toChar() else raw
            if ((c in 'a'..'z') || (c in '0'..'9')) {
                if (start < 0) start = sb.length
                sb.append(c)
            } else if (start >= 0) {
                words.add(sb.substring(start, sb.length))
                sb.append(' ')
                start = -1
            }
        }
        if (start >= 0) {
            words.add(sb.substring(start, sb.length))
            sb.append(' ')
        }
        return sb.toString() to words
    }

    private class SingleLeagueAlias(val league: League, val length: Int, val order: Int)
    private class MultiLeagueAlias(val league: League, val padded: String, val length: Int, val order: Int)

    private val SINGLE_LEAGUE_ALIASES: Map<String, SingleLeagueAlias>
    private val MULTI_LEAGUE_BY_FIRST: Map<String, List<MultiLeagueAlias>>

    init {
        val single = HashMap<String, SingleLeagueAlias>(256)
        val multi = HashMap<String, MutableList<MultiLeagueAlias>>(256)
        LEAGUES.forEachIndexed { order, entry ->
            for (raw in entry.aliases) {
                val clean = raw.replace(NON_ALNUM, " ").trim()
                if (clean.isEmpty()) continue
                val space = clean.indexOf(' ')
                if (space < 0) {
                    val prev = single[clean]
                    if (prev == null || raw.length > prev.length) {
                        single[clean] = SingleLeagueAlias(entry, raw.length, order)
                    }
                } else {
                    val first = clean.substring(0, space)
                    multi.getOrPut(first) { ArrayList() }
                        .add(MultiLeagueAlias(entry, " $clean ", raw.length, order))
                }
            }
        }
        SINGLE_LEAGUE_ALIASES = single
        MULTI_LEAGUE_BY_FIRST = multi.mapValues { (_, list) ->
            list.sortedWith(compareByDescending<MultiLeagueAlias> { it.length }.thenBy { it.order })
        }
    }

    /**
     * The most specific league named in a heading, or null.
     *
     * The longest alias wins, so "women's champions league" beats "champions
     * league" and "super rugby pacific" beats "super rugby". Indexed by token
     * so matching is O(words) instead of scanning all 300+ aliases.
     */
    /** Infer a league directly from a channel or programme title (e.g. "NFL RedZone", "NBA TV"). */
    fun leagueForText(text: String): League? {
        if (text.isBlank()) return null
        val lower = text.lowercase(Locale.US)
        val (padded, normWords) = padAndWords(lower)
        val tokens = (EpgMatch.tokens(EpgMatch.normalize(lower)) + SportTeams.tokens(lower)).distinct()
        return leagueFor(padded, normWords, tokens)
    }

    private fun leagueFor(padded: String, normWords: List<String>, tokens: List<String>): League? {
        var best: League? = null
        var bestLength = -1
        var bestOrder = Int.MAX_VALUE
        for (tok in tokens) {
            val hit = SINGLE_LEAGUE_ALIASES[tok] ?: continue
            if (hit.length > bestLength || (hit.length == bestLength && hit.order < bestOrder)) {
                best = hit.league
                bestLength = hit.length
                bestOrder = hit.order
            }
        }
        for (word in normWords) {
            val candidates = MULTI_LEAGUE_BY_FIRST[word] ?: continue
            for (ca in candidates) {
                if (ca.length < bestLength) break
                if (ca.padded in padded) {
                    if (ca.length > bestLength || (ca.length == bestLength && ca.order < bestOrder)) {
                        best = ca.league
                        bestLength = ca.length
                        bestOrder = ca.order
                    }
                    break
                }
            }
        }
        return best
    }

    private val NEGATIVE_MARKERS = listOf(
        "movie", "film", "documentary", "episode", "sitcom", "drama",
        "cinema", "feature film", "reality show", "talk show",
    )

    private val NEGATIVE_REGEX = Regex(
        NEGATIVE_MARKERS.joinToString("|") { "\\b" + Regex.escape(it) + "\\b" }
    )

    /**
     * Listings that name a fixture but are not the match itself. A shortened
     * replay ("South Sydney v Newcastle : NRL Mini") and a studio show
     * ("Hull KR v Wakefield : Super League Pre-Game") both carry team names,
     * so the sport keywords alone cannot reject them.
     */
    private val NOT_MATCH_MARKERS = listOf(
        // replays and shortened cuts
        "mini", "replay", "replays", "encore", "repeat", "delayed", "condensed",
        "rerun", "re-air", "reair", "as-live", "as live",
        "best of", "highlights", "hlts", "extended highlights",
        // studio shows around the match
        "pre-game", "pre game", "pregame", "post-game", "post game",
        "pre-match", "pre match", "post-match", "post match",
        "preview", "build up", "buildup", "build-up", "analysis", "review",
        "countdown", "press conference", "team news", "studio", "wrap",
        "watchalong", "watch along",
    )

    /** Real competitions carrying the word "classic" that are live events, not replays. */
    private val REAL_CLASSIC_RE = Regex(
        "\\b(?:world baseball classic|winter classic|stadium classic|heritage classic|mlb classic|classic boxing)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val CLASSIC_REPLAY_RE = Regex("\\bclassic\\b", RegexOption.IGNORE_CASE)

    /** XMLTV categories that explicitly reject replays and studio/talk shows (precedence over "Sports event"). */
    private val REJECT_CATEGORIES = setOf("classic sport event", "sports non-event", "sports talk")

    /** Women's and youth/reserve markers (m3u-editor SportsAedResolver): prevents cross-division mismatches. */
    private val WOMENS_WORD_RE = Regex(
        "\\b(?:women|womens|woman|ladies|girls|wsl|wnba|nwsl|uwcl|wbbl|aflw|nrlw|ncaaw|wbb|wcbb|femenil|femenino|femenina|feminin|feminine|frauen|vrouwen)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val WOMENS_BOTH_W_RE = Regex(
        "\\bw\\s+(?:vs\\.?|v\\.?|@|at)\\s+.+\\bw\\b",
        RegexOption.IGNORE_CASE,
    )
    private val YOUTH_WORD_RE = Regex(
        "\\b(?:u1[7-9]|u2[0-3]|under\\s*(?:1[7-9]|2[0-3])|youth|junior|juniors|academy|reserves)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val WOMENS_LEAGUE_KEYS = setOf("wnba", "nwsl", "wsl", "uwcl", "wbbl", "aflw", "nrlw", "wta", "lpga", "ncaaw")

    fun isWomensText(text: String): Boolean =
        WOMENS_WORD_RE.containsMatchIn(text) || WOMENS_BOTH_W_RE.containsMatchIn(text)

    fun isYouthText(text: String): Boolean = YOUTH_WORD_RE.containsMatchIn(text)

    fun isWomensLeague(leagueKey: String?): Boolean =
        leagueKey != null && (leagueKey in WOMENS_LEAGUE_KEYS || leagueKey.contains("women", true))

    fun isYouthLeague(leagueKey: String?): Boolean =
        leagueKey != null && YOUTH_WORD_RE.containsMatchIn(leagueKey)

    private fun isReplayOrNonEvent(heading: String, categories: List<String>): Boolean {
        if (categories.any { it.trim().lowercase(Locale.US) in REJECT_CATEGORIES }) return true
        if (NOT_MATCH_REGEX.containsMatchIn(heading)) return true
        if (CLASSIC_REPLAY_RE.containsMatchIn(heading) && !REAL_CLASSIC_RE.containsMatchIn(heading)) return true
        return false
    }

    private val NOT_MATCH_REGEX = Regex(
        NOT_MATCH_MARKERS.joinToString("|") { "\\b" + Regex.escape(it) + "\\b" }
    )

    /**
     * Shows that are known by name and carry a league or sport word:
     * "AFL 360", "SportsCenter", "Match of the Day".
     */
    private val SHOW_MARKERS = listOf(
        "sportscenter", "sports centre", "sportsnation", "sports nation",
        "first take", "undisputed", "the jump", "redzone", "red zone",
        "get up", "around the horn", "pardon the interruption", "the herd",
        "baseball tonight", "afl 360", "nrl 360", "360", "match of the day",
        "footy show", "the roast", "sunday ticket", "sports news", "sport news",
        "talksport", "talk sport", "extra time", "sports wrap", "the blitz",
    )

    private val SHOW_REGEX = Regex(
        SHOW_MARKERS.joinToString("|") { "\\b" + Regex.escape(it) + "\\b" }
    )

    /** Quality tags a filler title carries: "NFL Live HD". */
    private val QUALITY_TAG = Regex("\\b(?:fhd|uhd|hd|sd|4k|8k|hdr|1080p|720p|2160p)\\b")

    /** The time word a filler title hangs off: "NBA Today" -> "NBA". */
    private val TIME_TAIL = Regex("\\s+(?:live|today|tonight)\\s*$")

    /** The same word in front: "Live: NFL" -> "NFL". */
    private val TIME_HEAD = Regex("^(?:live|today|tonight)\\b\\s*[:\\-|]?\\s*")

    private val LEAGUE_WORDS: Set<String> =
        LEAGUES.flatMap { it.aliases }.filter { ' ' !in it }.toSet()

    private val SPORT_WORDS: Set<String> = STRONG_TERMS.filter { ' ' !in it }.toSet()

    private val WHITESPACE = Regex("\\s+")

    /**
     * A studio show, not an event: a known show name, or one league or sport
     * word with a time word: "NFL Live", "NFL Live HD", "Live: NFL".
     *
     * Two words or more after the time word is removed describe an event, so
     * "Test Match Live", "Test Match Live HD" and "Live: The Hundred" stay.
     */
    private fun isShowTitle(heading: String): Boolean {
        if (SHOW_REGEX.containsMatchIn(heading)) return true
        val text = QUALITY_TAG.replace(heading, " ")
            .replace(WHITESPACE, " ")
            .trim(' ', ':', '-', '|', '.', ',')
        val tail = TIME_TAIL.find(text)
        if (tail != null) {
            return isFillerName(text.substring(0, tail.range.first).trim(' ', ':', '-', '|', '.', ','))
        }
        val head = TIME_HEAD.find(text) ?: return false
        return isFillerName(text.substring(head.range.last + 1).trim(' ', ':', '-', '|', '.', ','))
    }

    /** One word that names a league or a sport, with nothing else. */
    private fun isFillerName(name: String): Boolean =
        name.isNotEmpty() && name.none { it.isWhitespace() } &&
            (name in LEAGUE_WORDS || name in SPORT_WORDS)

    /** Sides of a "A - B" title that are a competition, not a team. */
    private val NOT_A_TEAM = setOf(
        "live", "highlights", "news", "preview", "replay", "final", "finals",
        "grand final", "semi", "semis", "semi final", "playoff", "playoffs",
        "round", "match", "game", "race", "qualifying", "practice", "session",
        "main card", "full", "extra", "today", "tonight", "epl", "nba", "nfl",
        "nrl", "afl", "ufc", "f1", "motogp", "cup", "shield", "series",
    )

    /** Tiny on-device multinomial Naive Bayes, built once from the term tables. */
    private class LocalClassifier(definitions: List<Definition>) {
        private val vocabulary: Set<String> = definitions
            .flatMap { def -> def.terms.flatMap { it.split(' ') } }
            .filter { it.isNotEmpty() }
            .toSet()
        private val counts: Map<String, Map<String, Int>>
        private val totals: Map<String, Int>

        init {
            val mutable = HashMap<String, MutableMap<String, Int>>()
            definitions.forEach { def ->
                val row = HashMap<String, Int>()
                def.terms.forEach { term ->
                    term.split(' ').filter { it.isNotEmpty() }.forEach { word ->
                        row[word] = (row[word] ?: 0) + 1
                    }
                }
                mutable[def.key] = row
            }
            counts = mutable
            totals = mutable.mapValues { (_, row) -> row.values.sum() }
        }

        fun score(key: String, tokens: List<String>): Double {
            val row = counts[key] ?: return 0.0
            val total = totals[key] ?: 0
            var value = ln(1.0 / counts.size)
            for (token in tokens) {
                if (token !in vocabulary) continue
                val seen = row[token] ?: 0
                value += ln((seen + 1).toDouble() / (total + vocabulary.size))
            }
            return value
        }
    }

    private val classifier = LocalClassifier(DEFINITIONS)

    // ------------------------------------------------------------ analysis

    /**
     * A guide sub-title usually carries the fixture ("Team A v Team B"), and
     * categories carry the sport ("Sports", "Football"). Both count as strong
     * title-level evidence, unlike the free-text description.
     */
    fun analyze(
        title: String,
        description: String,
        subTitle: String = "",
        categories: List<String> = emptyList(),
    ): Info {
        val titleLower = SportTeams.repairMojibake(title).lowercase(Locale.US)
        val subLower = SportTeams.repairMojibake(subTitle).lowercase(Locale.US)
        val heading = if (subLower.isBlank()) titleLower else "$titleLower $subLower"
        // A replay or a studio show is never a live match, whatever teams it names (categories checked first).
        if (isReplayOrNonEvent(heading, categories)) {
            return Info(null, "", 0, null, false)
        }
        // Whole words with no stop-word or provider filtering: a feed prefix
        // that EpgMatch drops ("NBA", "Sky") is still a league name here.
        val headingTokens = SportTeams.tokens(heading)
        val (phraseHeading, headingNormWords) = padAndWords(heading)
        // A named league is the strongest signal there is, so it counts even
        // when the title holds no other sports word ("NBA: Lakers v Celtics").
        val namedLeague = leagueFor(phraseHeading, headingNormWords, headingTokens)

        // Two clubs of one league in the title is the strongest signal there
        // is: it needs no sports word and it carries the fixture itself.
        // A named competition takes only its own clubs, so "Super League:
        // Wigan Warriors v Hull KR" never becomes Wigan Athletic v Hull City.
        val fixture = if (namedLeague != null) {
            SportTeams.fixture(headingTokens, namedLeague.key)
        } else {
            SportTeams.fixture(headingTokens)
        }

        if (fixture == null && isShowTitle(heading)) return Info(null, "", 0, null, false)

        if (fixture != null) {
            val league = league(fixture.leagueKey)
            if (league != null) {
                return Info(
                    sport = league.sportKey,
                    label = league.sportLabel,
                    confidence = 90,
                    teams = "${fixture.home} vs ${fixture.away}",
                    live = false,
                    competition = league.name,
                    sportKey = league.sportKey,
                    leagueKey = league.key,
                )
            }
        }

        val categoryText = if (categories.isEmpty()) "" else categories.joinToString(" ").lowercase(Locale.US)
        val descLower = if (description.isEmpty()) "" else description.lowercase(Locale.US)
        val text = if (descLower.isEmpty() && categoryText.isEmpty()) heading else "$heading $descLower $categoryText"
        val titleTokens = EpgMatch.tokens(EpgMatch.normalize(heading))
        val descTokens = if (descLower.isEmpty()) emptyList() else EpgMatch.tokens(EpgMatch.normalize(descLower))
        val categoryTokens = if (categories.isEmpty()) emptyList() else categories.flatMap { EpgMatch.tokens(EpgMatch.normalize(it)) }
        val allTokens = titleTokens + descTokens + categoryTokens
        val categoryIsSport = categoryTokens.any { it == "sport" || it == "sports" }

        val (phraseText, textNormWords) = if (text === heading) phraseHeading to headingNormWords else padAndWords(text)
        val hasStrong = namedLeague != null ||
            allTokens.any { it in SINGLE_DEF_TERMS } ||
            categoryIsSport ||
            textNormWords.any { w -> MULTI_DEF_BY_FIRST[w]?.any { it.padded in phraseText } == true }
        if (!hasStrong) return Info(null, "", 0, null, false)
        if (!categoryIsSport &&
            NEGATIVE_REGEX.containsMatchIn(text) &&
            titleTokens.none { it in SINGLE_DEF_TERMS } && headingTokens.none { it in SINGLE_DEF_TERMS }
        ) return Info(null, "", 0, null, false)

        val scores = classifierScores(allTokens)
        val low = scores.values.minOrNull() ?: 0.0
        val high = scores.values.maxOrNull() ?: 0.0
        val spread = high - low

        val titleTokenSet = titleTokens.toHashSet()
        val descTokenSet = if (descTokens.isEmpty()) emptySet<String>() else descTokens.toHashSet()

        var bestKey: String? = null
        var bestLabel = ""
        var bestScore = 0
        for (idx in DEFINITIONS.indices) {
            val def = DEFINITIONS[idx]
            var value = 0
            for (term in DEF_SINGLE_SETS[idx]) {
                if (term in titleTokenSet) value += 24
                else if (term in descTokenSet) value += 7
            }
            for (padded in DEF_MULTI_PADDED[idx]) {
                // A competition named in the title is strong on its own
                // ("FIFA U-17 World Cup Qatar 2025"), so it clears the bar.
                if (padded in phraseHeading) value += 30
                else if (padded in phraseText) value += 7
            }
            if (spread > 0.001) {
                val relative = ((scores[def.key] ?: low) - low) / spread
                value += (relative * 15).toInt()
            }
            // The league fixes the sport: AFL is not rugby, NBA is not "finals".
            if (namedLeague != null && def.key == namedLeague.sportKey) value += 50
            if (value > bestScore) {
                bestScore = value
                bestKey = def.key
                bestLabel = def.label
            }
        }

        if (namedLeague != null) {
            bestKey = namedLeague.sportKey
            bestLabel = SPORT_LABELS[namedLeague.sportKey] ?: bestLabel
            bestScore = maxOf(bestScore, 60)
        }
        if (bestKey == null || bestScore < 30) return Info(null, "", 0, null, false)
        val categoryBoost = if (categoryIsSport || categoryTokens.any { it in STRONG_TERMS }) 10 else 0
        val teams = (if (subTitle.isNotBlank()) extractTeams(subTitle) else null) ?: extractTeams(title)
        return Info(
            sport = bestKey,
            label = bestLabel,
            confidence = (bestScore + categoryBoost).coerceAtMost(100),
            teams = teams,
            live = false,
            competition = namedLeague?.name,
            sportKey = bestKey,
            leagueKey = namedLeague?.key,
        )
    }

    fun analyze(program: Program, now: Long = System.currentTimeMillis()): Info {
        val info = analyze(program.title, program.description, program.subTitle, program.categories)
        return info.copy(live = now in program.start until program.stop)
    }


    private fun classifierScores(tokens: List<String>): Map<String, Double> =
        DEFINITIONS.associate { it.key to classifier.score(it.key, tokens) }

    private fun extractTeams(title: String): String? {
        val trimmed = title.trim()
        val clean = stripFeedPrefix(trimmed)
        return matchTeams(clean) ?: if (clean != trimmed) matchTeams(trimmed) else null
    }

    /** "AFL: Richmond v Carlton" -> "Richmond v Carlton", so the fixture parses. */
    private val FEED_PREFIX = Regex("^[A-Za-z0-9 &'/.+-]{2,24}:\\s+")

    private fun stripFeedPrefix(title: String): String {
        val stripped = FEED_PREFIX.replace(title, "")
        return if (stripped.isNotBlank()) stripped else title
    }

    /**
     * A fixture out of "A vs B", "A v B" or "A @ B".
     *
     * A bare dash is not a separator: guides use it to join a show name to its
     * topic ("LaLiga Legends - Diego Pablo Simeone", "Bundesliga Weekly -
     * Episode Number 16"), so a dash never makes a fixture.
     */
    private val MATCH_TEAMS_RE = Regex(
        "^(.{2,40}?)\\s+(?:vs\\.?|v\\.?|x|@|at)\\s+(.{2,40}?)(?:(?:\\s+[\\-\u2013\u2014]|\\s*[\u2013\u2014(]).*)?$",
        RegexOption.IGNORE_CASE,
    )

    private fun matchTeams(title: String): String? {
        val match = MATCH_TEAMS_RE.find(title.trim()) ?: return null
        val first = match.groupValues[1].trim(' ', '-', '\u2013', '\u2014', ':')
        val second = match.groupValues[2].trim(' ', '-', '\u2013', '\u2014', ':')
        if (first.length !in 2..28 || second.length !in 2..28) return null
        // "NBA - Finals" names a round, not a fixture.
        if (first.lowercase(Locale.US) in NOT_A_TEAM ||
            second.lowercase(Locale.US) in NOT_A_TEAM
        ) return null
        if (first.count { it.isLetter() } < 2 || second.count { it.isLetter() } < 2) return null
        // "Golf vs Swimming" names sports, not two clubs.
        if (namesSportOrLeague(first) || namesSportOrLeague(second)) return null
        return "$first vs $second"
    }

    /** A side that is a sport or a league word, not a club. */
    private fun namesSportOrLeague(side: String): Boolean {
        val words = SportTeams.tokens(side)
        return words.any { it in LEAGUE_WORDS || it in SPORT_WORDS }
    }

    /** Is this channel plausibly a sports channel? Used by the Sports tab. */
    fun isSportsChannel(channel: Channel): Boolean {
        val text = "${channel.name} ${channel.group}".lowercase(Locale.US)
        val (padded, normWords) = padAndWords(text)
        val tokens = (EpgMatch.tokens(EpgMatch.normalize(text)) + SportTeams.tokens(text)).distinct()
        if (leagueFor(padded, normWords, tokens) != null) return true
        // "TNT Sports 1" carries no league and no sport name of its own.
        if (tokens.any { it in SINGLE_DEF_TERMS || it == "sport" || it == "sports" }) return true
        if (normWords.any { w -> MULTI_DEF_BY_FIRST[w]?.any { it.padded in padded } == true }) return true
        return namesBroadcaster(normWords)
    }

    /** A repeat feed can start up to two hours later than the main feed. */
    private const val MERGE_WINDOW_MS = 2 * 3_600_000L

    /** Feed decoration that must not split one match into two cards. */
    private val DECORATION_WORDS = setOf(
        "live", "replay", "delayed", "encore", "presented", "repeat", "full",
        "hd", "uhd", "fhd", "sd", "4k", "hdr", "ppv",
    )

    /**
     * Live and upcoming sports programmes across the whole loaded guide.
     *
     * The same match is often listed on several channels. Copies are merged
     * into one [Event] that carries every channel showing it.
     */
    fun events(
        guides: List<ChannelGuide>,
        now: Long = System.currentTimeMillis(),
        days: Int = 1,
    ): List<Event> {
        // The guide window is a few hours wide, so one day covers every
        // programme the loader can hand over.
        val horizon = now + days.coerceIn(1, 14) * 24 * 3_600_000L
        val candidates = guides.asSequence()
            .flatMap { guide ->
                guide.programs.asSequence()
                    .filter { it.stop > now && it.start < horizon }
                    .mapNotNull { program ->
                        val info = analyze(program, now)
                        if (info.sport != null && info.confidence >= 45) {
                            Event(guide.channel, program, info)
                        } else null
                    }
            }
            .sortedBy { it.program.start }
            .toList()

        // One bucket per fixture key keeps a week of listings cheap to merge.
        val byKey = HashMap<String, MutableList<MutableList<Event>>>()
        for (candidate in candidates) {
            val key = mergeKey(candidate)
            val buckets = byKey.getOrPut(key) { ArrayList() }
            val bucket = buckets.firstOrNull { group ->
                abs(group.first().program.start - candidate.program.start) <= MERGE_WINDOW_MS
            }
            if (bucket != null) bucket.add(candidate) else buckets.add(mutableListOf(candidate))
        }

        return byKey.values.flatten().map { mergeGroup(it) }
            .sortedWith(compareByDescending<Event> { it.info.live }.thenBy { it.program.start })
            .take(400)
    }

    /** A listing may start this long before kick-off, or this long after it. */
    /** A listing may start this long before kick-off, or this long after it (Teamarr 90m pregame anchor). */
    private const val FEED_EARLY_MS = 90 * 60_000L
    private const val FEED_LATE_MS = 30 * 60_000L
    private const val MAX_SLOT_CONTAINMENT_MS = 6 * 3_600_000L

    /** Words a listing leaves off a club name: "Leicester" for Leicester City. */
    private val CLUB_SUFFIXES = setOf(
        "city", "united", "town", "rovers", "wanderers", "albion", "athletic",
        "county", "hotspur", "sporting", "football", "club",
    )

    /** Cities that name more than one club, so the bare city names nothing. */
    private val SHARED_CITIES = setOf(
        "manchester", "sheffield", "bristol", "madrid", "milan", "munich", "rome",
        "lisbon", "porto", "belgrade", "zagreb", "bucharest", "istanbul", "moscow",
        "sydney", "melbourne", "brisbane", "london", "glasgow", "dublin",
        "new", "los", "san", "chicago", "toronto", "washington", "boston", "detroit", "tampa",
    )

    /** The two sides of a listing, split at "v", "vs", "@" or "at". */
    private val SIDES = Regex("\\s+(?:vs\\.?|v\\.?|@|at)\\s+", RegexOption.IGNORE_CASE)

    /** Short forms and nicknames a guide uses for a club, as the full words a feed sends. */
    private val CLUB_ALIASES = mapOf(
        "man" to "manchester",
        "utd" to "united",
        "nottm" to "nottingham",
        "nott" to "nottingham",
        "wba" to "west bromwich albion",
        "wolves" to "wolverhampton",
        "spurs" to "tottenham",
        "juve" to "juventus",
        "barca" to "barcelona",
        "atleti" to "atletico",
        "psg" to "paris saint germain",
        "bvb" to "borussia dortmund",
        "gladbach" to "borussia monchengladbach",
        "ny" to "new york",
        "st" to "saint",
        "okc" to "oklahoma city",
        "gsw" to "golden state",
        "phx" to "phoenix",
        "nycfc" to "new york city",
        "lafc" to "los angeles fc",
        "dbacks" to "diamondbacks",
        "niners" to "49ers",
        "bucs" to "buccaneers",
        "pats" to "patriots",
        "jags" to "jaguars",
        "phils" to "phillies",
        "caps" to "capitals",
        "pens" to "penguins",
        "habs" to "canadiens",
        "leafs" to "maple leafs",
        "sens" to "senators",
        "avs" to "avalanche",
        "cavs" to "cavaliers",
        "mavs" to "mavericks",
        "twolves" to "timberwolves",
        "sixers" to "76ers",
        "blazers" to "trail blazers",
        "pies" to "magpies",
        "roos" to "kangaroos",
        "dons" to "bombers",
        "chooks" to "roosters",
        "bunnies" to "rabbitohs",
    )

    /** Club-type words and articles carry no identity on their own. */
    private val CLUB_STOPWORDS = setOf(
        "fc", "afc", "cf", "sc", "ac", "as", "ss", "ssc", "cd", "ud", "rc",
        "rcd", "ca", "club", "the", "de", "do", "da",
    )

    /** Words of a club name, with mojibake repair, city translations, short forms expanded and noise dropped. */
    internal fun clubTokens(raw: String): List<String> =
        SportTeams.tokens(raw)
            .flatMap { token -> (CLUB_ALIASES[token] ?: token).split(' ') }
            .filter { it.length > 1 && it !in CLUB_STOPWORDS }

    /**
     * Checks whether [kickOff] aligns with [program]: either starting within
     * [-90m, +30m] of kickoff, or kickoff falls inside the programme slot (up to 6h).
     */
    internal fun timeFitsBroadcast(kickOff: Long, program: Program): Boolean {
        if (kickOff <= 0L) return true
        val startDelta = program.start - kickOff
        if (startDelta in -FEED_EARLY_MS..FEED_LATE_MS) return true
        val slotLen = program.stop - program.start
        return slotLen in 1L..MAX_SLOT_CONTAINMENT_MS && kickOff in program.start until program.stop
    }

    /**
     * Does this guide programme carry the fixture, so it can lend it a channel?
     *
     * Both clubs must be named in the listing, division (women's/youth) and
     * cross-league identity must not contradict, and the listing must sit near
     * kick-off. Short club forms ("Man Utd", "Nott'm Forest", "Cubs at Cardinals")
     * read the same as the full name.
     */
    fun sameBroadcast(
        home: String,
        away: String,
        kickOff: Long,
        event: Event,
        leagueKey: String? = null,
    ): Boolean {
        if (!timeFitsBroadcast(kickOff, event.program)) return false
        // The same text can come from the headline and the title; keep it once.
        val text = listOf(event.headline, event.program.title, event.program.subTitle)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" ")
        // Women's / youth division guard: never bind a women's or youth broadcast to a senior men's fixture.
        if (leagueKey != null) {
            val wantWomen = isWomensLeague(leagueKey) || isWomensText(home) || isWomensText(away)
            val hasWomen = isWomensText(text) || isWomensLeague(event.info.leagueKey)
            if (wantWomen != hasWomen) return false
            val wantYouth = isYouthLeague(leagueKey) || isYouthText(home) || isYouthText(away)
            val hasYouth = isYouthText(text) || isYouthLeague(event.info.leagueKey)
            if (wantYouth != hasYouth) return false
            // Veto-only cross-sport identity check (e.g. NHL Tampa Bay Lightning vs MLB Tampa Bay Rays).
            if (!SportTeams.couldPlayInLeague(text, leagueKey)) return false
        }
        return matchSidesInText(home, away, text, leagueKey)
    }

    /**
     * Sky-style `<desc>` fallback (Teamarr `epg_matcher.py`): when a guide title only
     * names the competition ("Scottish Premiership Football", "Live: College Football")
     * and buries the matchup in `<desc>`, checks if both teams appear in `<desc>`.
     * Callers MUST only bind when **exactly one** fixture in the league matches this slot.
     */
    internal fun matchesDescription(
        home: String,
        away: String,
        kickOff: Long,
        event: Event,
        leagueKey: String?,
        preTokenizedDesc: Set<String>? = null,
    ): Boolean {
        val desc = event.program.description.trim()
        if (desc.length < 6) return false
        if (!timeFitsBroadcast(kickOff, event.program)) return false
        val headingAndDesc = "${event.program.title} ${event.program.subTitle} $desc"
        if (leagueKey != null) {
            val wantWomen = isWomensLeague(leagueKey) || isWomensText(home) || isWomensText(away)
            if (wantWomen != (isWomensText(headingAndDesc) || isWomensLeague(event.info.leagueKey))) return false
            val wantYouth = isYouthLeague(leagueKey) || isYouthText(home) || isYouthText(away)
            if (wantYouth != (isYouthText(headingAndDesc) || isYouthLeague(event.info.leagueKey))) return false
            if (!SportTeams.couldPlayInLeague(desc, leagueKey)) return false
        }
        val descTokens = preTokenizedDesc ?: clubTokens(desc).toHashSet()
        return teamInTokenSet(home, descTokens, leagueKey) && teamInTokenSet(away, descTokens, leagueKey)
    }

    /**
     * Tennis match broadcast check (Teamarr `tennis_matcher.py`): matches multi-word
     * surnames ("Davidovich Fokina vs Cerundolo") while vetoing singles-vs-doubles shape
     * mismatches ("Sinner" must never match "Sinner/Sonego").
     */
    fun sameTennisBroadcast(playerA: String, playerB: String, kickOff: Long, event: Event): Boolean {
        if (!timeFitsBroadcast(kickOff, event.program)) return false
        val text = listOf(event.headline, event.program.title, event.program.subTitle)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" ")
        val cut = SIDES.find(text) ?: return false
        val leftRaw = text.substring(0, cut.range.first).substringAfterLast(':').trim()
        val rightRaw = text.substring(cut.range.last + 1).substringBefore(" - ").trim()
        val matchIsDoubles = '/' in playerA || '/' in playerB
        val listingIsDoubles = '/' in leftRaw || '/' in rightRaw
        if (matchIsDoubles != listingIsDoubles) return false
        fun surnameTokens(name: String): List<String> {
            val toks = SportTeams.tokens(name).filter { it.length >= 2 }
            return when {
                toks.isEmpty() -> emptyList()
                toks.size == 1 -> toks
                else -> toks.drop(1) // Drop first name; keeps compound surnames like "davidovich fokina".
            }
        }
        fun sideHits(player: String, sideRaw: String): Boolean {
            val sideSet = SportTeams.tokens(sideRaw).toHashSet()
            if (sideSet.isEmpty()) return false
            val surname = surnameTokens(player)
            if (surname.isNotEmpty() && surname.all { it in sideSet }) return true
            val full = SportTeams.tokens(player).filter { it.length >= 2 }
            return full.isNotEmpty() && full.all { it in sideSet }
        }
        return (sideHits(playerA, leftRaw) && sideHits(playerB, rightRaw)) ||
            (sideHits(playerA, rightRaw) && sideHits(playerB, leftRaw))
    }

    internal fun teamInTokenSet(teamName: String, haystack: Set<String>, leagueKey: String? = null): Boolean {
        val full = clubTokens(teamName)
        if (full.isEmpty()) return false
        if (full.all { it in haystack }) return true
        // Try curated aliases from SportTeams (e.g. "Broncos" for "Brisbane Broncos", "Kennesaw St").
        for (aliasTokens in SportTeams.aliasTokenSets(teamName, leagueKey)) {
            val clean = aliasTokens.filter { it.length > 1 && it !in CLUB_STOPWORDS }
            if (clean.isEmpty()) continue
            if (clean.size == 1 && clean[0] in SHARED_CITIES) continue
            if (clean.all { it in haystack }) return true
        }
        // Suffix-stripped core (e.g. "Leicester" for "Leicester City") unless bare shared city.
        val core = full.filter { it !in CLUB_SUFFIXES }
        if (core.isNotEmpty() && !(core.size == 1 && core[0] in SHARED_CITIES) && core.all { it in haystack }) {
            return true
        }
        return false
    }

    private fun matchSidesInText(home: String, away: String, text: String, leagueKey: String?): Boolean {
        val whole = clubTokens(text).toSet()
        val cut = SIDES.find(text)
        val left = cut?.let { clubTokens(text.substring(0, it.range.first)) }
        val right = cut?.let { clubTokens(text.substring(it.range.last + 1)) }

        // Full name anywhere in the listing, curated club alias, or the listing's own short side.
        // Left side can carry prefixes -> check tail; right side can carry suffixes/subtitles -> check head.
        fun named(side: String, own: List<String>?, fromTail: Boolean): Boolean {
            val tokens = clubTokens(side)
            if (tokens.isEmpty()) return false
            if (tokens.all { it in whole }) return true
            if (own.isNullOrEmpty()) return false
            val ownSet = own.toHashSet()
            // Check curated club aliases inside this side's own tokens (e.g. "Broncos", "Lakers", "Hull KR").
            for (aliasTokens in SportTeams.aliasTokenSets(side, leagueKey)) {
                val clean = aliasTokens.filter { it.length > 1 && it !in CLUB_STOPWORDS }
                if (clean.isEmpty()) continue
                if (clean.size == 1 && clean[0] in SHARED_CITIES) continue
                if (clean.all { it in ownSet }) return true
            }
            for (size in 1..minOf(4, own.size)) {
                val slice = if (fromTail) own.takeLast(size) else own.take(size)
                // "Manchester" alone is City or United, so it names neither.
                if (slice.size == 1 && slice[0] in SHARED_CITIES) continue
                if (slice.all { it in tokens } && (tokens - slice.toSet()).all { it in CLUB_SUFFIXES }) return true
            }
            return false
        }
        if (left != null && right != null) {
            // Home first, then the same pair the other way round.
            if (named(home, left, fromTail = true) && named(away, right, fromTail = false)) return true
            if (named(home, right, fromTail = false) && named(away, left, fromTail = true)) return true
            return false
        }
        return named(home, null, fromTail = true) && named(away, null, fromTail = false)
    }

    /** Stable word key so the same fixture on two channels groups together without mixing sports/leagues. */
    private fun mergeKey(event: Event): String {
        val scope = event.info.leagueKey ?: event.info.sportKey ?: ""
        val source = event.info.teams ?: event.program.title
        val tokens = EpgMatch.tokens(EpgMatch.normalize(source))
            .filter { it !in DECORATION_WORDS }
        val base = if (tokens.isEmpty()) source.lowercase(Locale.US) else tokens.sorted().joinToString(" ")
        return "$scope|$base"
    }

    private fun mergeGroup(group: List<Event>): Event {
        val best = group.maxWithOrNull(
            compareBy<Event> { if (it.info.live) 1 else 0 }.thenBy { it.info.confidence },
        ) ?: group.first()
        return best.copy(
            info = best.info.copy(live = group.any { it.info.live }),
            channels = group.map { it.channel }.distinctBy { it.id },
        )
    }
}
