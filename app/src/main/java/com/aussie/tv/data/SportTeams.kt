package com.aussie.tv.data

import java.util.Locale

/**
 * Club names for the leagues in [SportsEngine], used to read a fixture out of
 * a guide title.
 *
 * The table is generated from the public ESPN team pages of the leagues the
 * app reads scores from, so the spellings are the real ones ("Brisbane
 * Broncos", "Manchester City", "Los Angeles Lakers") and each club carries the
 * short forms a guide prints ("Broncos", "Man City", "Lakers").
 *
 * Refresh it with `scripts\clubs.ps1`, which lists the sources: the ESPN team
 * pages for each league, plus the NRL, AFL, rugby union and cricket names that
 * those pages do not give.
 *
 * Two rules keep the reading precise:
 *
 *  - a title needs two different clubs of the same league, so a talk show that
 *    names one club never becomes a fixture
 *  - an alias that names more than one club in the same league is dropped, so
 *    "Tigers" never picks a club at random
 */
object SportTeams {

    data class Team(val leagueKey: String, val name: String)

    private class Alias(val team: Team, val tokens: List<String>)

    /** Every club one token span can name, with that span. */
    private class Span(val start: Int, val end: Int, val teams: List<Team>)

    /** Two clubs of one league, in the order the guide prints them. */
    data class Fixture(val leagueKey: String, val home: String, val away: String)

    private val NON_ALNUM = Regex("[^a-z0-9]+")
    private val MARKS = Regex("\\p{M}+")

    private val CUP_LEAGUES = setOf(
        "fa-cup", "carabao-cup", "copa-del-rey", "coppa-italia", "dfb-pokal", "wbc", "challenge-cup",
    )

    private val CONTINENTAL_LEAGUES = setOf(
        "ucl", "uel", "uecl", "uwcl", "libertadores", "fifa-world-cup", "euro",
        "copa-america", "afcon", "asian-cup", "nations-league", "euroleague",
    )

    private val PLACEHOLDER_ALIASES = setOf("tbd", "tbd home", "tbd away", "null")

    /** Native European city spellings -> English so stream/EPG and ESPN names always agree (Teamarr #797). */
    private val CITY_TRANSLATIONS: Map<String, String> = mapOf(
        "munchen" to "munich",
        "koln" to "cologne",
        "nurnberg" to "nuremberg",
        "kobenhavn" to "copenhagen",
        "goteborg" to "gothenburg",
        "praha" to "prague",
        "wien" to "vienna",
        "milano" to "milan",
        "torino" to "turin",
        "roma" to "rome",
        "napoli" to "naples",
        "firenze" to "florence",
        "genova" to "genoa",
        "sevilla" to "seville",
        "moskva" to "moscow",
        "warszawa" to "warsaw",
        "lisboa" to "lisbon",
        "athina" to "athens",
        "bruxelles" to "brussels",
        "antwerpen" to "antwerp",
    )

    /**
     * Conservative repair for double-encoded UTF-8 mojibake (e.g. "MÃ¼nchen" -> "München").
     * Only applies when the text looks mojibake-damaged (`Ã`/`Â` followed by Latin-1 high byte)
     * and the Latin-1 -> UTF-8 round-trip produces valid text with no U+FFFD replacement chars.
     */
    internal fun repairMojibake(text: String): String {
        if (text.isEmpty() || ('Ã' !in text && 'Â' !in text)) return text
        // Every char must fit in ISO-8859-1 for a lossless round-trip.
        for (i in 0 until text.length) {
            if (text[i].code > 0xFF) return text
        }
        val repaired = String(text.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
        return if ('\uFFFD' in repaired || repaired.length >= text.length) text else repaired
    }

    /**
     * Lower is better. A national league beats a cup, and a cup beats a
     * continental competition, so "Arsenal v Chelsea" resolves to the league
     * both clubs play in rather than to the Champions League list that also
     * holds them. Every other league, including new ones, ranks the same.
     */
    private fun rankOf(leagueKey: String): Int = when {
        leagueKey in CONTINENTAL_LEAGUES -> 2
        leagueKey in CUP_LEAGUES -> 1
        else -> 0
    }

    /** Lowercase ASCII-folded words with mojibake repair, apostrophe collapse, and city translations. */
    fun tokens(text: String): List<String> {
        val repaired = repairMojibake(text)
        val len = repaired.length
        var asciiOnly = true
        for (i in 0 until len) {
            if (repaired[i].code >= 128) {
                asciiOnly = false
                break
            }
        }
        val source = if (asciiOnly) {
            repaired
        } else {
            java.text.Normalizer.normalize(
                repaired.lowercase(Locale.US)
                    .replace("ß", "ss")
                    .replace("ø", "o")
                    .replace("æ", "ae")
                    .replace("ł", "l")
                    .replace("đ", "d"),
                java.text.Normalizer.Form.NFD,
            ).replace(MARKS, "")
        }
        val out = ArrayList<String>(8)
        val sb = StringBuilder(16)
        fun flush() {
            if (sb.isEmpty()) return
            val w = sb.toString()
            sb.setLength(0)
            out.add(CITY_TRANSLATIONS[w] ?: w)
        }
        for (i in 0 until source.length) {
            val raw = source[i]
            // Collapse apostrophes without splitting ("O'Reilly" -> "oreilly", "Nott'm" -> "nottm").
            if (raw == '\'' || raw == '\u2019' || raw == '`') continue
            val c = if (raw in 'A'..'Z') (raw.code + 32).toChar() else raw
            if ((c in 'a'..'z') || (c in '0'..'9')) {
                sb.append(c)
            } else {
                flush()
            }
        }
        flush()
        return out
    }

    private class TeamDirectory(
        val byFirst: Map<String, List<Alias>>,
        /** Normalized full club name -> all league keys that club plays in (for veto-only cross-sport checks). */
        val leaguesByFullName: Map<String, Set<String>>,
        /** "leagueKey|normalizedFullName" -> all known alias token lists for that club. */
        val aliasesByLeagueTeam: Map<String, List<List<String>>>,
        /** Normalized full name -> all known alias token lists across leagues. */
        val aliasesByFullName: Map<String, List<List<String>>>,
    )

    private val DIRECTORY: TeamDirectory by lazy {
        val teams = HashMap<String, MutableList<String>>()
        val rows = ArrayList<Triple<String, String, List<String>>>()
        val leaguesByName = HashMap<String, MutableSet<String>>()
        val byLeagueTeam = HashMap<String, MutableList<List<String>>>()
        val byFull = HashMap<String, MutableList<List<String>>>()
        for (chunk in RAW) {
            for (line in chunk.lines()) {
                if (line.isBlank()) continue
                val parts = line.split('|')
                if (parts.size != 3) continue
                val leagueKey = parts[0]
                val name = parts[1]
                if (name.lowercase(Locale.US) in PLACEHOLDER_ALIASES) continue
                val aliases = parts[2].split(';')
                    .filter { it.isNotBlank() && it.lowercase(Locale.US) !in PLACEHOLDER_ALIASES }
                if (aliases.isEmpty()) continue
                rows += Triple(leagueKey, name, aliases)
                val fullKey = tokens(name).joinToString(" ")
                if (fullKey.isNotEmpty()) {
                    leaguesByName.getOrPut(fullKey) { HashSet() }.add(leagueKey)
                    val ltList = byLeagueTeam.getOrPut("$leagueKey|$fullKey") { ArrayList() }
                    val fList = byFull.getOrPut(fullKey) { ArrayList() }
                    for (alias in aliases) {
                        val toks = tokens(alias)
                        if (toks.isNotEmpty()) {
                            if (toks !in ltList) ltList.add(toks)
                            if (toks !in fList) fList.add(toks)
                        }
                    }
                }
                for (alias in aliases) teams.getOrPut("$leagueKey|$alias") { ArrayList() }.add(name)
            }
        }
        val index = HashMap<String, MutableList<Alias>>()
        for ((leagueKey, name, aliases) in rows) {
            val team = Team(leagueKey, name)
            for (alias in aliases) {
                // A name shared by two clubs of one league cannot pick a club.
                if (teams["$leagueKey|$alias"]?.size != 1) continue
                val words = tokens(alias)
                if (words.isEmpty()) continue
                index.getOrPut(words.first()) { ArrayList() }.add(Alias(team, words))
            }
        }
        TeamDirectory(
            byFirst = index.mapValues { (_, list) -> list.sortedByDescending { it.tokens.size } },
            leaguesByFullName = leaguesByName,
            aliasesByLeagueTeam = byLeagueTeam,
            aliasesByFullName = byFull,
        )
    }

    private val BY_FIRST: Map<String, List<Alias>> get() = DIRECTORY.byFirst

    /**
     * Veto-only cross-league identity gate (Teamarr `identity.py`).
     *
     * Resolves unambiguous multi-word club names in [text] against every known league.
     * Returns `false` ONLY when a real full club name is found in [text] that belongs to
     * another sport/league and CANNOT play in [leagueKey] (e.g., "Tampa Bay Lightning"
     * in an MLB match, or "Detroit Red Wings" against "Detroit Tigers"). Unknown or
     * ambiguous names always defer (`true`), so this never drops valid unfamiliar clubs.
     */
    fun couldPlayInLeague(text: String, leagueKey: String?): Boolean {
        if (leagueKey.isNullOrBlank()) return true
        val toks = tokens(text)
        if (toks.size < 2) return true
        val expectedSport = SportsEngine.league(leagueKey)?.sportKey
        val spans = spans(toks, league = null)
        for (span in spans) {
            // Only veto on multi-word unambiguous full names (e.g. "tampa bay lightning", "florida panthers"),
            // never bare one-word nicknames ("panthers", "rangers", "tigers") which span leagues.
            if (span.end - span.start < 2) continue
            val surface = toks.subList(span.start, span.end).joinToString(" ")
            val knownLeagues = DIRECTORY.leaguesByFullName[surface] ?: continue
            if (leagueKey in knownLeagues) continue
            // Allow if the club plays in another competition of the SAME sport (e.g. EPL club in FA Cup/UCL).
            if (expectedSport != null && knownLeagues.any { SportsEngine.league(it)?.sportKey == expectedSport }) {
                continue
            }
            return false
        }
        return true
    }

    /** Known short/alias token lists for a club name (used for event-channel and `<desc>` matching). */
    fun aliasTokenSets(teamName: String, leagueKey: String? = null): List<List<String>> {
        val fullKey = tokens(teamName).joinToString(" ")
        if (fullKey.isEmpty()) return emptyList()
        if (leagueKey != null) {
            DIRECTORY.aliasesByLeagueTeam["$leagueKey|$fullKey"]?.let { return it }
        }
        return DIRECTORY.aliasesByFullName[fullKey].orEmpty()
    }

    /**
     * Spans of club names, longest alias first, no overlaps. When [league] is
     * given, only candidates from that league participate so another league's
     * longer alias never shadows a shorter club name in the named league.
     */
    private fun spans(tokens: List<String>, league: String? = null): List<Span> {
        val spans = ArrayList<Span>()
        var i = 0
        while (i < tokens.size) {
            var length = 0
            val teams = ArrayList<Team>()
            for (candidate in BY_FIRST[tokens[i]].orEmpty()) {
                if (league != null && candidate.team.leagueKey != league) continue
                // The list is longest first, so a shorter alias never wins.
                if (length > 0 && candidate.tokens.size < length) break
                if (i + candidate.tokens.size > tokens.size) continue
                if (!matchesAt(tokens, i, candidate.tokens)) continue
                length = candidate.tokens.size
                if (teams.none { it == candidate.team }) teams += candidate.team
            }
            if (length > 0) {
                spans += Span(i, i + length, teams)
                i += length
            } else {
                i++
            }
        }
        return spans
    }

    private fun matchesAt(tokens: List<String>, at: Int, words: List<String>): Boolean {
        for (index in words.indices) {
            if (tokens[at + index] != words[index]) return false
        }
        return true
    }

    /**
     * The fixture a title names, or null. Both clubs must belong to one league
     * and must be different clubs; the pair from the highest-ranked league with
     * the closest names wins. When [league] is given, only that league counts,
     * so a title that names the competition keeps it.
     */
    fun fixture(tokens: List<String>, league: String? = null): Fixture? {
        val found = spans(tokens, league)
        if (found.size < 2) return null
        var best: Fixture? = null
        var bestRank = Int.MAX_VALUE
        var bestGap = Int.MAX_VALUE
        for (a in 0 until found.size - 1) {
            for (b in a + 1 until found.size) {
                val gap = found[b].start - found[a].end
                for (first in found[a].teams) {
                    for (second in found[b].teams) {
                        if (first.leagueKey != second.leagueKey) continue
                        if (league != null && first.leagueKey != league) continue
                        if (first.name == second.name) continue
                        val rank = rankOf(first.leagueKey)
                        if (rank > bestRank || (rank == bestRank && gap >= bestGap)) continue
                        bestRank = rank
                        bestGap = gap
                        best = Fixture(first.leagueKey, first.name, second.name)
                    }
                }
            }
        }
        return best
    }

    // Generated club table: league|club|alias;alias
    private val RAW: List<String> = listOf(
        """
            a-league|Adelaide United FC|adelaide united fc;adelaide utd
            a-league|Auckland FC|auckland fc;auckland
            a-league|Brisbane Roar FC|brisbane roar fc;brisbane
            a-league|Central Coast Mariners FC|central coast mariners fc;cc mariners
            a-league|Macarthur FC|macarthur fc;macarthur
            a-league|Melbourne City FC|melbourne city fc;melbourne c
            a-league|Melbourne Victory|melbourne victory
            a-league|Newcastle Jets|newcastle jets
            a-league|Perth Glory FC|perth glory fc;perth glory
            a-league|Sydney FC|sydney fc
            a-league|Wellington Phoenix|wellington phoenix;wellington
            a-league|Western Sydney Wanderers FC|western sydney wanderers fc;western sydney
        """.trimIndent(),
        """
            afcon|Algeria|algeria
            afcon|Angola|angola
            afcon|Benin|benin
            afcon|Botswana|botswana
            afcon|Burkina Faso|burkina faso
            afcon|Cameroon|cameroon
            afcon|Comoros|comoros
            afcon|Congo DR|congo dr
            afcon|Egypt|egypt
            afcon|Equatorial Guinea|equatorial guinea;eq guinea
            afcon|Gabon|gabon
            afcon|Ivory Coast|ivory coast
            afcon|Mali|mali
            afcon|Morocco|morocco
            afcon|Mozambique|mozambique
            afcon|Nigeria|nigeria
            afcon|Senegal|senegal
            afcon|South Africa|south africa
            afcon|Sudan|sudan
            afcon|Tanzania|tanzania
            afcon|Tunisia|tunisia
            afcon|Uganda|uganda
            afcon|Zambia|zambia
            afcon|Zimbabwe|zimbabwe
        """.trimIndent(),
        """
            afl|Adelaide Crows|adelaide crows;crows
            afl|Brisbane Lions|brisbane lions;lions
            afl|Carlton|carlton;blues
            afl|Collingwood|collingwood;magpies
            afl|Essendon|essendon;bombers
            afl|Fremantle|fremantle;dockers
            afl|GWS GIANTS|gws giants;giants
            afl|Geelong Cats|geelong cats;cats;geelong
            afl|Gold Coast SUNS|gold coast suns;suns;gold coast
            afl|Hawthorn|hawthorn;hawks
            afl|Melbourne|melbourne;demons
            afl|North Melbourne|north melbourne;kangaroos
            afl|Port Adelaide|port adelaide;power
            afl|Richmond|richmond;tigers
            afl|St Kilda|st kilda;saints
            afl|Sydney Swans|sydney swans;swans
            afl|West Coast Eagles|west coast eagles;eagles;west coast
            afl|Western Bulldogs|western bulldogs;bulldogs
        """.trimIndent(),
        """
            aflw|Adelaide Crows|adelaide crows;crows
            aflw|Brisbane Lions|brisbane lions;lions
            aflw|Carlton|carlton;blues
            aflw|Collingwood|collingwood;magpies
            aflw|Essendon|essendon;bombers
            aflw|Fremantle|fremantle;dockers
            aflw|GWS GIANTS|gws giants;giants
            aflw|Geelong Cats|geelong cats;cats;geelong
            aflw|Gold Coast SUNS|gold coast suns;suns;gold coast
            aflw|Hawthorn|hawthorn;hawks
            aflw|Melbourne|melbourne;demons
            aflw|North Melbourne|north melbourne;kangaroos
            aflw|Port Adelaide|port adelaide;power
            aflw|Richmond|richmond;tigers
            aflw|St Kilda|st kilda;saints
            aflw|Sydney Swans|sydney swans;swans
            aflw|West Coast Eagles|west coast eagles;eagles;west coast
            aflw|Western Bulldogs|western bulldogs;bulldogs
        """.trimIndent(),
        """
            argentina-primera|Aldosivi|aldosivi
            argentina-primera|Argentinos Juniors|argentinos juniors;argentinos
            argentina-primera|Atlético Tucumán|atletico tucuman;atl tucuman
            argentina-primera|Banfield|banfield
            argentina-primera|Barracas Central|barracas central;barracas
            argentina-primera|Belgrano (Córdoba)|belgrano cordoba;belgrano
            argentina-primera|Boca Juniors|boca juniors;boca
            argentina-primera|Central Córdoba (Santiago del Estero)|central cordoba santiago del estero;c cordoba se
            argentina-primera|Defensa y Justicia|defensa y justicia;def y jus
            argentina-primera|Deportivo Riestra|deportivo riestra;riestra
            argentina-primera|Estudiantes de La Plata|estudiantes de la plata;estudiantes
            argentina-primera|Estudiantes de Río Cuarto|estudiantes de rio cuarto;estudiantes rc
            argentina-primera|Gimnasia (Mendoza)|gimnasia mendoza;gimnasia m
            argentina-primera|Gimnasia La Plata|gimnasia la plata;gimnasia lp
            argentina-primera|Huracán|huracan
            argentina-primera|Independiente Rivadavia|independiente rivadavia;ind rivadavia
            argentina-primera|Independiente|independiente
            argentina-primera|Instituto (Córdoba)|instituto cordoba;instituto
            argentina-primera|Lanús|lanus
            argentina-primera|Newell's Old Boys|newell s old boys;newell s
            argentina-primera|Platense|platense
            argentina-primera|Racing Club|racing club;racing
            argentina-primera|River Plate|river plate
            argentina-primera|Rosario Central|rosario central
            argentina-primera|San Lorenzo|san lorenzo
            argentina-primera|Sarmiento (Junín)|sarmiento junin;sarmiento j
            argentina-primera|Talleres (Córdoba)|talleres cordoba;talleres
            argentina-primera|Tigre|tigre
            argentina-primera|Unión (Santa Fe)|union santa fe;union sf
            argentina-primera|Vélez Sarsfield|velez sarsfield;velez
        """.trimIndent(),
        """
            ashes|Australia|australia
            ashes|England|england
        """.trimIndent(),
        """
            asian-cup|Australia|australia
            asian-cup|Bahrain|bahrain
            asian-cup|China|china
            asian-cup|Indonesia|indonesia
            asian-cup|Iran|iran
            asian-cup|Iraq|iraq
            asian-cup|Japan|japan
            asian-cup|Jordan|jordan
            asian-cup|Kuwait|kuwait
            asian-cup|Kyrgyz Republic|kyrgyz republic;kyrgyz rep
            asian-cup|North Korea|north korea
            asian-cup|Oman|oman
            asian-cup|Palestine|palestine
            asian-cup|Qatar|qatar
            asian-cup|Saudi Arabia|saudi arabia
            asian-cup|Singapore|singapore
            asian-cup|South Korea|south korea
            asian-cup|Syria|syria
            asian-cup|Tajikistan|tajikistan
            asian-cup|Thailand|thailand
            asian-cup|United Arab Emirates|united arab emirates
            asian-cup|Uzbekistan|uzbekistan
            asian-cup|Vietnam|vietnam
            asian-cup|Yemen|yemen
        """.trimIndent(),
        """
            autumn-nations|Argentina|argentina;pumas
            autumn-nations|Australia|australia;wallabies
            autumn-nations|England|england
            autumn-nations|Fiji|fiji
            autumn-nations|France|france
            autumn-nations|Georgia|georgia
            autumn-nations|Ireland|ireland
            autumn-nations|Italy|italy
            autumn-nations|Japan|japan
            autumn-nations|New Zealand|new zealand;all blacks
            autumn-nations|Samoa|samoa
            autumn-nations|Scotland|scotland
            autumn-nations|South Africa|south africa;springboks
            autumn-nations|Tonga|tonga
            autumn-nations|Wales|wales
        """.trimIndent(),
        """
            bbl|Adelaide Strikers|adelaide strikers;strikers
            bbl|Brisbane Heat|brisbane heat;heat
            bbl|Hobart Hurricanes|hobart hurricanes;hurricanes
            bbl|Melbourne Renegades|melbourne renegades;renegades
            bbl|Melbourne Stars|melbourne stars;stars
            bbl|Perth Scorchers|perth scorchers;scorchers
            bbl|Sydney Sixers|sydney sixers;sixers
            bbl|Sydney Thunder|sydney thunder;thunder
        """.trimIndent(),
        """
            brasileirao|Athletico-PR|athletico pr;athletico paranaense
            brasileirao|Atlético-MG|atletico mg
            brasileirao|Bahia|bahia
            brasileirao|Botafogo|botafogo
            brasileirao|Chapecoense|chapecoense
            brasileirao|Corinthians|corinthians
            brasileirao|Coritiba|coritiba
            brasileirao|Cruzeiro|cruzeiro
            brasileirao|Flamengo|flamengo
            brasileirao|Fluminense|fluminense
            brasileirao|Grêmio|gremio
            brasileirao|Internacional|internacional
            brasileirao|Mirassol|mirassol
            brasileirao|Palmeiras|palmeiras
            brasileirao|Red Bull Bragantino|red bull bragantino;bragantino
            brasileirao|Remo|remo
            brasileirao|Santos|santos
            brasileirao|São Paulo|sao paulo
            brasileirao|Vasco da Gama|vasco da gama;vasco
            brasileirao|Vitória|vitoria
        """.trimIndent(),
        """
            bundesliga|1. FC Union Berlin|1 fc union berlin;union berlin
            bundesliga|Bayer Leverkusen|bayer leverkusen;leverkusen
            bundesliga|Bayern Munich|bayern munich;bayern
            bundesliga|Borussia Dortmund|borussia dortmund;dortmund
            bundesliga|Borussia Mönchengladbach|borussia monchengladbach;gladbach
            bundesliga|Eintracht Frankfurt|eintracht frankfurt;frankfurt
            bundesliga|FC Augsburg|fc augsburg;augsburg
            bundesliga|FC Cologne|fc cologne;cologne
            bundesliga|Hamburg SV|hamburg sv;hamburg
            bundesliga|Mainz|mainz
            bundesliga|RB Leipzig|rb leipzig
            bundesliga|SC Freiburg|sc freiburg;freiburg
            bundesliga|SC Paderborn 07|sc paderborn 07;paderborn
            bundesliga|SV Elversberg|sv elversberg;elversberg
            bundesliga|Schalke 04|schalke 04;schalke
            bundesliga|TSG Hoffenheim|tsg hoffenheim;hoffenheim
            bundesliga|VfB Stuttgart|vfb stuttgart;stuttgart
            bundesliga|Werder Bremen|werder bremen;bremen
        """.trimIndent(),
        """
            bundesliga-2|1. FC Heidenheim 1846|1 fc heidenheim 1846;heidenheim
            bundesliga-2|1. FC Magdeburg|1 fc magdeburg;magdeburg
            bundesliga-2|1. FC Nürnberg|1 fc nurnberg
            bundesliga-2|Arminia Bielefeld|arminia bielefeld;bielefeld
            bundesliga-2|Dynamo Dresden|dynamo dresden;d dresden
            bundesliga-2|Energie Cottbus|energie cottbus;cottbus
            bundesliga-2|Hannover 96|hannover 96;hannover
            bundesliga-2|Hertha Berlin|hertha berlin;hertha
            bundesliga-2|Holstein Kiel|holstein kiel
            bundesliga-2|Kaiserslautern|kaiserslautern
            bundesliga-2|Karlsruher SC|karlsruher sc;karlsruher
            bundesliga-2|SV Darmstadt 98|sv darmstadt 98;darmstadt
            bundesliga-2|SpVgg Greuther Fürth|spvgg greuther furth;greuther furth
            bundesliga-2|St. Pauli|st pauli
            bundesliga-2|TSV Eintracht Braunschweig|tsv eintracht braunschweig;e braunschweig
            bundesliga-2|VfL Bochum|vfl bochum;bochum
            bundesliga-2|VfL Osnabruck|vfl osnabruck;osnabruck
            bundesliga-2|VfL Wolfsburg|vfl wolfsburg;wolfsburg
        """.trimIndent(),
        """
            carabao-cup|AFC Bournemouth|afc bournemouth;bournemouth
            carabao-cup|AFC Wimbledon|afc wimbledon;wimbledon
            carabao-cup|Accrington Stanley|accrington stanley;accrington
            carabao-cup|Arsenal|arsenal
            carabao-cup|Aston Villa|aston villa
            carabao-cup|Barnet|barnet
            carabao-cup|Barnsley|barnsley
            carabao-cup|Birmingham City|birmingham city;birmingham
            carabao-cup|Blackburn Rovers|blackburn rovers;blackburn
            carabao-cup|Blackpool|blackpool
            carabao-cup|Bolton Wanderers|bolton wanderers;bolton
            carabao-cup|Bradford City|bradford city;bradford
            carabao-cup|Brentford|brentford
            carabao-cup|Brighton & Hove Albion|brighton and hove albion;brighton
            carabao-cup|Bristol City|bristol city
            carabao-cup|Bristol Rovers|bristol rovers
            carabao-cup|Bromley|bromley
            carabao-cup|Burnley|burnley
            carabao-cup|Burton Albion|burton albion
            carabao-cup|Cambridge United|cambridge united;cambridge
            carabao-cup|Cardiff City|cardiff city;cardiff
            carabao-cup|Charlton Athletic|charlton athletic;charlton
            carabao-cup|Chelsea|chelsea
            carabao-cup|Cheltenham Town|cheltenham town;cheltenham
            carabao-cup|Chesterfield|chesterfield
            carabao-cup|Colchester United|colchester united;colchester
            carabao-cup|Coventry City|coventry city;coventry
            carabao-cup|Crawley Town|crawley town;crawley
            carabao-cup|Crewe Alexandra|crewe alexandra;crewe
            carabao-cup|Crystal Palace|crystal palace;c palace
            carabao-cup|Derby County|derby county;derby
            carabao-cup|Doncaster Rovers|doncaster rovers;doncaster
            carabao-cup|Everton|everton
            carabao-cup|Exeter City|exeter city;exeter
            carabao-cup|Fleetwood Town|fleetwood town
            carabao-cup|Fulham|fulham
            carabao-cup|Gillingham|gillingham
            carabao-cup|Grimsby Town|grimsby town;grimsby
            carabao-cup|Huddersfield Town|huddersfield town;huddersfield
            carabao-cup|Hull City|hull city;hull
            carabao-cup|Ipswich Town|ipswich town;ipswich
            carabao-cup|Leeds United|leeds united;leeds
            carabao-cup|Leicester City|leicester city;leicester
            carabao-cup|Leyton Orient|leyton orient
            carabao-cup|Lincoln City|lincoln city
            carabao-cup|Liverpool|liverpool
            carabao-cup|Luton Town|luton town;luton
            carabao-cup|Manchester City|manchester city;man city
            carabao-cup|Manchester United|manchester united;man utd
            carabao-cup|Mansfield Town|mansfield town;mansfield
            carabao-cup|Middlesbrough|middlesbrough;boro
            carabao-cup|Millwall|millwall
            carabao-cup|Milton Keynes Dons|milton keynes dons;mk dons
            carabao-cup|Newcastle United|newcastle united;newcastle
            carabao-cup|Newport County|newport county;newport
            carabao-cup|Northampton Town|northampton town;northampton
            carabao-cup|Norwich City|norwich city
            carabao-cup|Nottingham Forest|nottingham forest;nottm forest
            carabao-cup|Notts County|notts county
            carabao-cup|Oldham Athletic|oldham athletic;oldham
            carabao-cup|Oxford United|oxford united;oxford utd
            carabao-cup|Peterborough United|peterborough united;peterborough
            carabao-cup|Plymouth Argyle|plymouth argyle;plymouth
            carabao-cup|Port Vale|port vale
            carabao-cup|Portsmouth|portsmouth
            carabao-cup|Preston North End|preston north end;preston
            carabao-cup|Queens Park Rangers|queens park rangers
            carabao-cup|Reading|reading
            carabao-cup|Rochdale|rochdale
            carabao-cup|Rotherham United|rotherham united;rotherham
            carabao-cup|Salford City|salford city
            carabao-cup|Sheffield United|sheffield united;sheffield utd
            carabao-cup|Sheffield Wednesday|sheffield wednesday;sheffield wed
            carabao-cup|Shrewsbury Town|shrewsbury town;shrewsbury
            carabao-cup|Southampton|southampton
            carabao-cup|Stevenage|stevenage
            carabao-cup|Stockport County|stockport county;stockport
            carabao-cup|Stoke City|stoke city;stoke
            carabao-cup|Sunderland|sunderland
            carabao-cup|Swansea City|swansea city;swansea
            carabao-cup|Swindon Town|swindon town;swindon
            carabao-cup|Tottenham Hotspur|tottenham hotspur;spurs
            carabao-cup|Tranmere Rovers|tranmere rovers;tranmere
            carabao-cup|Walsall|walsall
            carabao-cup|Watford|watford
            carabao-cup|West Bromwich Albion|west bromwich albion;west brom
            carabao-cup|West Ham United|west ham united;west ham
            carabao-cup|Wigan Athletic|wigan athletic;wigan
            carabao-cup|Wolverhampton Wanderers|wolverhampton wanderers;wolves
            carabao-cup|Wrexham|wrexham
            carabao-cup|Wycombe Wanderers|wycombe wanderers;wycombe
            carabao-cup|York City|york city
        """.trimIndent(),
        """
            challenge-cup|Castleford Tigers|castleford tigers;castleford
            challenge-cup|Catalans Dragons|catalans dragons;catalans
            challenge-cup|Huddersfield Giants|huddersfield giants;huddersfield
            challenge-cup|Hull FC|hull fc
            challenge-cup|Hull Kingston Rovers|hull kingston rovers;hull kr
            challenge-cup|Leeds Rhinos|leeds rhinos;leeds
            challenge-cup|Leigh Leopards|leigh leopards;leigh
            challenge-cup|Salford Red Devils|salford red devils;salford
            challenge-cup|St Helens|st helens;saints
            challenge-cup|Wakefield Trinity|wakefield trinity;wakefield
            challenge-cup|Warrington Wolves|warrington wolves;warrington
            challenge-cup|Wigan Warriors|wigan warriors;wigan
        """.trimIndent(),
        """
            copa-america|Argentina|argentina
            copa-america|Bolivia|bolivia
            copa-america|Brazil|brazil
            copa-america|Canada|canada
            copa-america|Chile|chile
            copa-america|Colombia|colombia
            copa-america|Costa Rica|costa rica
            copa-america|Ecuador|ecuador
            copa-america|Jamaica|jamaica
            copa-america|Mexico|mexico
            copa-america|Panama|panama
            copa-america|Paraguay|paraguay
            copa-america|Peru|peru
            copa-america|United States|united states
            copa-america|Uruguay|uruguay
            copa-america|Venezuela|venezuela
        """.trimIndent(),
        """
            copa-del-rey|AE Prat|ae prat
            copa-del-rey|Aguilas|aguilas
            copa-del-rey|Alavés|alaves
            copa-del-rey|Albacete|albacete
            copa-del-rey|Alcalá|alcala
            copa-del-rey|Alcoyano|alcoyano
            copa-del-rey|Almería|almeria
            copa-del-rey|Amorebieta|amorebieta
            copa-del-rey|Anaitasuna|anaitasuna
            copa-del-rey|Antequera CF|antequera cf
            copa-del-rey|Arosa|arosa
            copa-del-rey|Athletic Club|athletic club
            copa-del-rey|Atlético Baleares|atletico baleares;baleares
            copa-del-rey|Atlético Calatayud|atletico calatayud;calatayud
            copa-del-rey|Atlético Madrid|atletico madrid;atletico
            copa-del-rey|Atlético Melilla|atletico melilla
            copa-del-rey|Atlético Paso|atletico paso;atl paso
            copa-del-rey|Atlético Pinatarense|atletico pinatarense;pinatarens
            copa-del-rey|Atlético Tordesillas|atletico tordesillas;tordesillas
            copa-del-rey|Atlético Unión Güímar|atletico union guimar;guimar
            copa-del-rey|Auriense Cented Academy|auriense cented academy;auriense ca
            copa-del-rey|Badajoz|badajoz
            copa-del-rey|Barakaldo|barakaldo
            copa-del-rey|Barcelona|barcelona
            copa-del-rey|Burgos|burgos
            copa-del-rey|CD Artistico Navalcarnero|cd artistico navalcarnero;cda navalcarnero
            copa-del-rey|CD Baztán|cd baztan;baztan
            copa-del-rey|CD Cuarte|cd cuarte;cuarte
            copa-del-rey|CD Extremadura|cd extremadura;extremadura
            copa-del-rey|CD Laredo|cd laredo;laredo
            copa-del-rey|CD Minera|cd minera;minera
            copa-del-rey|CD Pamplona|cd pamplona
            copa-del-rey|CD Sabadell|cd sabadell
            copa-del-rey|CD San José|cd san jose;san jose
            copa-del-rey|CD Tarancon|cd tarancon
            copa-del-rey|CD Tedeón|cd tedeon;tedeon
            copa-del-rey|CD Tudelano|cd tudelano
            copa-del-rey|CD Varea|cd varea
            copa-del-rey|CE Europa|ce europa;europa
            copa-del-rey|CF Calamocha|cf calamocha
            copa-del-rey|CF San Rafael|cf san rafael;san rafael
            copa-del-rey|CP Talayuela|cp talayuela;talayuela
            copa-del-rey|CS Puertollano|cs puertollano;cs puerto
            copa-del-rey|Castellón|castellon
            copa-del-rey|Celta Vigo|celta vigo
            copa-del-rey|Ceuta 6 de Junio|ceuta 6 de junio;ceuta 6
            copa-del-rey|Ceuta|ceuta
            copa-del-rey|Cieza|cieza
            copa-del-rey|Ciudad De Lucena|ciudad de lucena;lucena
            copa-del-rey|Conquense|conquense
            copa-del-rey|Coria|coria
            copa-del-rey|Coruxo|coruxo
            copa-del-rey|Covadonga|covadonga
            copa-del-rey|Cultural Leonesa|cultural leonesa;leonesa
            copa-del-rey|Cádiz|cadiz
            copa-del-rey|Córdoba|cordoba
            copa-del-rey|Deportivo|deportivo
            copa-del-rey|Don Benito|don benito
            copa-del-rey|Eibar|eibar
            copa-del-rey|Elche|elche
            copa-del-rey|Eldense|eldense
            copa-del-rey|Espanyol|espanyol
            copa-del-rey|FC Andorra|fc andorra
            copa-del-rey|FC Cartagena|fc cartagena
            copa-del-rey|Getafe|getafe
            copa-del-rey|Gimnastica Segoviana|gimnastica segoviana;segoviana
            copa-del-rey|Gimnástica Torrelavega|gimnastica torrelavega;gim torrelavega
            copa-del-rey|Girona|girona
            copa-del-rey|Granada|granada
            copa-del-rey|Guijuelo|guijuelo
            copa-del-rey|Huesca|huesca
            copa-del-rey|Las Palmas|las palmas
            copa-del-rey|Leganés|leganes
            copa-del-rey|Levante|levante
            copa-del-rey|Llanera|llanera
            copa-del-rey|Mallorca|mallorca
            copa-del-rey|Manacor|manacor
            copa-del-rey|Manresa|manresa
            copa-del-rey|Maracena|maracena
            copa-del-rey|Mijas Las Lagunas|mijas las lagunas;ml lagunas
            copa-del-rey|Mirandés|mirandes
            copa-del-rey|Málaga|malaga
            copa-del-rey|Numancia|numancia
            copa-del-rey|Osasuna|osasuna
            copa-del-rey|Peña Sport|pena sport
            copa-del-rey|Poblense|poblense
            copa-del-rey|Ponferradina|ponferradina
            copa-del-rey|Pontevedra|pontevedra
            copa-del-rey|Portugalete|portugalete
            copa-del-rey|Racing Santander|racing santander;racing
            copa-del-rey|Rayo Majadahonda|rayo majadahonda
            copa-del-rey|Rayo Vallecano|rayo vallecano;rayo
            copa-del-rey|Real Betis|real betis;betis
            copa-del-rey|Real Jaen CF|real jaen cf
            copa-del-rey|Real Madrid|real madrid
            copa-del-rey|Real Oviedo|real oviedo
            copa-del-rey|Real Sociedad|real sociedad
            copa-del-rey|Real Unión Irun|real union irun;real union
            copa-del-rey|Real Valladolid|real valladolid;valladolid
            copa-del-rey|Real Zaragoza|real zaragoza
            copa-del-rey|Real Ávila|real avila
            copa-del-rey|Recreativo Huelva|recreativo huelva;r huelva
            copa-del-rey|Reus FC Reddis|reus fc reddis;reus fcr
            copa-del-rey|Ribadesella|ribadesella
            copa-del-rey|SD Noja|sd noja;noja
            copa-del-rey|Salamanca UDS|salamanca uds
            copa-del-rey|San Sebastián de los Reyes|san sebastian de los reyes;san sebastia
            copa-del-rey|Sant Andreu|sant andreu
            copa-del-rey|Sestao|sestao
            copa-del-rey|Sevilla|sevilla
            copa-del-rey|Sporting Gijón|sporting gijon;gijon
            copa-del-rey|Sporting Hortaleza|sporting hortaleza;hortaleza
            copa-del-rey|Sporting de Alcázar|sporting de alcazar;alcazar
            copa-del-rey|Tavernes de la Valldigna|tavernes de la valldigna;ue tavernes
            copa-del-rey|Tenerife|tenerife
            copa-del-rey|Trival Valderas|trival valderas;trival valde
            copa-del-rey|UB Lebrijana|ub lebrijana;lebrijana
            copa-del-rey|UD Castellonense|ud castellonense
            copa-del-rey|UD Logroñés|ud logrones
            copa-del-rey|UD Ourense|ud ourense
            copa-del-rey|Unionistas de Salamanca|unionistas de salamanca;salamanca
            copa-del-rey|Utebo|utebo
            copa-del-rey|Valencia|valencia
            copa-del-rey|Villarreal|villarreal
            copa-del-rey|Xerez|xerez
            copa-del-rey|Zamora CF|zamora cf
        """.trimIndent(),
        """
            coppa-italia|AC Milan|ac milan;milan
            coppa-italia|AS Roma|as roma
            coppa-italia|Arezzo|arezzo
            coppa-italia|Ascoli|ascoli
            coppa-italia|Atalanta|atalanta
            coppa-italia|Benevento|benevento
            coppa-italia|Bologna|bologna
            coppa-italia|Cagliari|cagliari
            coppa-italia|Carrarese|carrarese
            coppa-italia|Catania|catania
            coppa-italia|Catanzaro|catanzaro
            coppa-italia|Cesena|cesena
            coppa-italia|Como|como
            coppa-italia|Cremonese|cremonese
            coppa-italia|Empoli|empoli
            coppa-italia|Fiorentina|fiorentina
            coppa-italia|Frosinone|frosinone
            coppa-italia|Genoa|genoa
            coppa-italia|Hellas Verona|hellas verona;verona
            coppa-italia|Internazionale|internazionale;inter milan
            coppa-italia|Juve Stabia|juve stabia
            coppa-italia|Juventus|juventus
            coppa-italia|Lazio|lazio
            coppa-italia|Lecce|lecce
            coppa-italia|Mantova|mantova
            coppa-italia|Modena|modena
            coppa-italia|Monza|monza
            coppa-italia|Napoli|napoli
            coppa-italia|Padova|padova
            coppa-italia|Palermo|palermo
            coppa-italia|Parma|parma
            coppa-italia|Pisa|pisa
            coppa-italia|Potenza|potenza
            coppa-italia|Ravenna|ravenna
            coppa-italia|Sampdoria|sampdoria
            coppa-italia|Sassuolo|sassuolo
            coppa-italia|Sudtirol|sudtirol
            coppa-italia|TBD Away|tbd away
            coppa-italia|TBD Home|tbd home
            coppa-italia|Torino|torino
            coppa-italia|US Avellino|us avellino;avellino
            coppa-italia|Udinese|udinese
            coppa-italia|Union Brescia|union brescia
            coppa-italia|Venezia|venezia
            coppa-italia|Vicenza|vicenza
            coppa-italia|Virtus Entella|virtus entella
        """.trimIndent(),
        """
            county-championship|Derbyshire|derbyshire
            county-championship|Durham|durham
            county-championship|Essex|essex
            county-championship|Glamorgan|glamorgan
            county-championship|Gloucestershire|gloucestershire
            county-championship|Hampshire|hampshire
            county-championship|Kent|kent
            county-championship|Lancashire|lancashire
            county-championship|Leicestershire|leicestershire
            county-championship|Middlesex|middlesex
            county-championship|Northamptonshire|northamptonshire;northants
            county-championship|Nottinghamshire|nottinghamshire;notts
            county-championship|Somerset|somerset
            county-championship|Surrey|surrey
            county-championship|Sussex|sussex
            county-championship|Warwickshire|warwickshire
            county-championship|Worcestershire|worcestershire
            county-championship|Yorkshire|yorkshire
        """.trimIndent(),
        """
            cricket-world-cup|Afghanistan|afghanistan
            cricket-world-cup|Australia|australia
            cricket-world-cup|Bangladesh|bangladesh
            cricket-world-cup|England|england
            cricket-world-cup|India|india
            cricket-world-cup|Ireland|ireland
            cricket-world-cup|Namibia|namibia
            cricket-world-cup|Netherlands|netherlands
            cricket-world-cup|New Zealand|new zealand
            cricket-world-cup|Pakistan|pakistan
            cricket-world-cup|Scotland|scotland
            cricket-world-cup|South Africa|south africa
            cricket-world-cup|Sri Lanka|sri lanka
            cricket-world-cup|West Indies|west indies
            cricket-world-cup|Zimbabwe|zimbabwe
        """.trimIndent(),
        """
            csl|Beijing Guoan|beijing guoan;beijing
            csl|Chengdu Rongcheng|chengdu rongcheng;chengdu
            csl|Chongqing Tonglianglong|chongqing tonglianglong;chongqing
            csl|Dalian Yingbo|dalian yingbo;yingbo
            csl|Henan|henan
            csl|Liaoning Tieren|liaoning tieren;liaoning
            csl|Qingdao Hainiu|qingdao hainiu
            csl|Qingdao West Coast|qingdao west coast;qingdao wc
            csl|Shandong Taishan|shandong taishan;shandong
            csl|Shanghai Port FC|shanghai port fc;shanghai port
            csl|Shanghai Shenhua FC|shanghai shenhua fc;shanghai shenhua
            csl|Shenzhen Xinpengcheng|shenzhen xinpengcheng;shenzhen
            csl|Tianjin Jinmen Tiger|tianjin jinmen tiger;tianjin
            csl|Wuhan Three Towns|wuhan three towns;wuhan tt
            csl|Yunnan Yukun|yunnan yukun;yunnan
            csl|Zhejiang Professional FC|zhejiang professional fc;zhejiang
        """.trimIndent(),
        """
            dfb-pokal|1. FC Heidenheim 1846|1 fc heidenheim 1846;heidenheim
            dfb-pokal|1. FC Magdeburg|1 fc magdeburg;magdeburg
            dfb-pokal|1. FC Nürnberg|1 fc nurnberg
            dfb-pokal|1. FC Phönix Lübeck|1 fc phonix lubeck;phonix lubeck
            dfb-pokal|1. FC Union Berlin|1 fc union berlin;union berlin
            dfb-pokal|Arminia Bielefeld|arminia bielefeld;bielefeld
            dfb-pokal|Bahlinger SC 1929|bahlinger sc 1929;bahlinger sc
            dfb-pokal|Bayer Leverkusen|bayer leverkusen;leverkusen
            dfb-pokal|Bayern Munich|bayern munich;bayern
            dfb-pokal|Borussia Dortmund|borussia dortmund;dortmund
            dfb-pokal|Borussia Mönchengladbach|borussia monchengladbach;gladbach
            dfb-pokal|Dynamo Dresden|dynamo dresden;d dresden
            dfb-pokal|Eintracht Frankfurt|eintracht frankfurt;frankfurt
            dfb-pokal|Eintracht Trier|eintracht trier
            dfb-pokal|Energie Cottbus|energie cottbus;cottbus
            dfb-pokal|FC Augsburg|fc augsburg;augsburg
            dfb-pokal|FC Carl Zeiss Jena|fc carl zeiss jena;carl zeiss jena
            dfb-pokal|FC Cologne|fc cologne;cologne
            dfb-pokal|FC Erzgebirge Aue|fc erzgebirge aue;erzgebirge
            dfb-pokal|Fortuna Düsseldorf|fortuna dusseldorf;dusseldorf
            dfb-pokal|HEBC Hamburg|hebc hamburg;hebc
            dfb-pokal|Hallescher FC|hallescher fc;hallescher
            dfb-pokal|Hamburg SV|hamburg sv;hamburg
            dfb-pokal|Hannover 96|hannover 96;hannover
            dfb-pokal|Hansa Rostock|hansa rostock
            dfb-pokal|Hemelingen|hemelingen
            dfb-pokal|Hertha Berlin|hertha berlin;hertha
            dfb-pokal|Holstein Kiel|holstein kiel
            dfb-pokal|Kaiserslautern|kaiserslautern
            dfb-pokal|Karlsruher SC|karlsruher sc;karlsruher
            dfb-pokal|Lüneburger SK Hansa|luneburger sk hansa;luneburger
            dfb-pokal|MSV Duisburg|msv duisburg
            dfb-pokal|Mainz|mainz
            dfb-pokal|Preußen Münster|preussen munster
            dfb-pokal|RB Leipzig|rb leipzig
            dfb-pokal|Rot-Weiss Essen|rot weiss essen
            dfb-pokal|SC Freiburg|sc freiburg;freiburg
            dfb-pokal|SC Paderborn 07|sc paderborn 07;paderborn
            dfb-pokal|SC St. Tönis|sc st tonis;st tonis
            dfb-pokal|SC Verl 1924|sc verl 1924
            dfb-pokal|SG Sonnenhof Großaspch|sg sonnenhof grossaspch;sg sonnenhof grossaspach;sg sonnenhof
            dfb-pokal|SSV Jeddeloh II|ssv jeddeloh ii;jeddeloh
            dfb-pokal|SV Darmstadt 98|sv darmstadt 98;darmstadt
            dfb-pokal|SV Elversberg|sv elversberg;elversberg
            dfb-pokal|SV Waldhof Mannheim|sv waldhof mannheim;sv waldhof
            dfb-pokal|SV Wehen Wiesbaden|sv wehen wiesbaden;wiesbaden
            dfb-pokal|Saarbrücken|saarbrucken
            dfb-pokal|Schalke 04|schalke 04;schalke
            dfb-pokal|Schott|schott
            dfb-pokal|SpVgg Greuther Fürth|spvgg greuther furth;greuther furth
            dfb-pokal|St. Pauli|st pauli
            dfb-pokal|TSG Hoffenheim|tsg hoffenheim;hoffenheim
            dfb-pokal|TSV 1860 Munich|tsv 1860 munich;1860 munich
            dfb-pokal|TSV Eintracht Braunschweig|tsv eintracht braunschweig;e braunschweig
            dfb-pokal|VFB Krieschow|vfb krieschow;krieschow
            dfb-pokal|VSG Altglienicke|vsg altglienicke;altglienicke
            dfb-pokal|VfB Stuttgart|vfb stuttgart;stuttgart
            dfb-pokal|VfL Bochum|vfl bochum;bochum
            dfb-pokal|VfL Osnabruck|vfl osnabruck;osnabruck
            dfb-pokal|VfL Wolfsburg|vfl wolfsburg;wolfsburg
            dfb-pokal|Viktoria Köln|viktoria koln
            dfb-pokal|Werder Bremen|werder bremen;bremen
            dfb-pokal|Westfalia Rhynern|westfalia rhynern;w rhynern
            dfb-pokal|Würzburger Kickers|wurzburger kickers;wurzburger k
        """.trimIndent(),
        """
            efl-championship|Birmingham City|birmingham city;birmingham
            efl-championship|Blackburn Rovers|blackburn rovers;blackburn
            efl-championship|Bolton Wanderers|bolton wanderers;bolton
            efl-championship|Bristol City|bristol city
            efl-championship|Burnley|burnley
            efl-championship|Cardiff City|cardiff city;cardiff
            efl-championship|Charlton Athletic|charlton athletic;charlton
            efl-championship|Derby County|derby county;derby
            efl-championship|Lincoln City|lincoln city
            efl-championship|Middlesbrough|middlesbrough;boro
            efl-championship|Millwall|millwall
            efl-championship|Norwich City|norwich city
            efl-championship|Portsmouth|portsmouth
            efl-championship|Preston North End|preston north end;preston
            efl-championship|Queens Park Rangers|queens park rangers
            efl-championship|Sheffield United|sheffield united;sheffield utd
            efl-championship|Southampton|southampton
            efl-championship|Stoke City|stoke city;stoke
            efl-championship|Swansea City|swansea city;swansea
            efl-championship|Watford|watford
            efl-championship|West Bromwich Albion|west bromwich albion;west brom
            efl-championship|West Ham United|west ham united;west ham
            efl-championship|Wolverhampton Wanderers|wolverhampton wanderers;wolves
            efl-championship|Wrexham|wrexham
        """.trimIndent(),
        """
            efl-league-one|AFC Wimbledon|afc wimbledon;wimbledon
            efl-league-one|Barnsley|barnsley
            efl-league-one|Blackpool|blackpool
            efl-league-one|Bradford City|bradford city;bradford
            efl-league-one|Bromley|bromley
            efl-league-one|Burton Albion|burton albion
            efl-league-one|Cambridge United|cambridge united;cambridge
            efl-league-one|Doncaster Rovers|doncaster rovers;doncaster
            efl-league-one|Huddersfield Town|huddersfield town;huddersfield
            efl-league-one|Leicester City|leicester city;leicester
            efl-league-one|Leyton Orient|leyton orient
            efl-league-one|Luton Town|luton town;luton
            efl-league-one|Mansfield Town|mansfield town;mansfield
            efl-league-one|Milton Keynes Dons|milton keynes dons;mk dons
            efl-league-one|Notts County|notts county
            efl-league-one|Oxford United|oxford united;oxford utd
            efl-league-one|Peterborough United|peterborough united;peterborough
            efl-league-one|Plymouth Argyle|plymouth argyle;plymouth
            efl-league-one|Reading|reading
            efl-league-one|Sheffield Wednesday|sheffield wednesday;sheffield wed
            efl-league-one|Stevenage|stevenage
            efl-league-one|Stockport County|stockport county;stockport
            efl-league-one|Wigan Athletic|wigan athletic;wigan
            efl-league-one|Wycombe Wanderers|wycombe wanderers;wycombe
        """.trimIndent(),
        """
            efl-league-two|Accrington Stanley|accrington stanley;accrington
            efl-league-two|Barnet|barnet
            efl-league-two|Bristol Rovers|bristol rovers
            efl-league-two|Cheltenham Town|cheltenham town;cheltenham
            efl-league-two|Chesterfield|chesterfield
            efl-league-two|Colchester United|colchester united;colchester
            efl-league-two|Crawley Town|crawley town;crawley
            efl-league-two|Crewe Alexandra|crewe alexandra;crewe
            efl-league-two|Exeter City|exeter city;exeter
            efl-league-two|Fleetwood Town|fleetwood town
            efl-league-two|Gillingham|gillingham
            efl-league-two|Grimsby Town|grimsby town;grimsby
            efl-league-two|Newport County|newport county;newport
            efl-league-two|Northampton Town|northampton town;northampton
            efl-league-two|Oldham Athletic|oldham athletic;oldham
            efl-league-two|Port Vale|port vale
            efl-league-two|Rochdale|rochdale
            efl-league-two|Rotherham United|rotherham united;rotherham
            efl-league-two|Salford City|salford city
            efl-league-two|Shrewsbury Town|shrewsbury town;shrewsbury
            efl-league-two|Swindon Town|swindon town;swindon
            efl-league-two|Tranmere Rovers|tranmere rovers;tranmere
            efl-league-two|Walsall|walsall
            efl-league-two|York City|york city
        """.trimIndent(),
        """
            epl|AFC Bournemouth|afc bournemouth;bournemouth
            epl|Arsenal|arsenal
            epl|Aston Villa|aston villa
            epl|Brentford|brentford
            epl|Brighton & Hove Albion|brighton and hove albion;brighton
            epl|Chelsea|chelsea
            epl|Coventry City|coventry city;coventry
            epl|Crystal Palace|crystal palace;c palace
            epl|Everton|everton
            epl|Fulham|fulham
            epl|Hull City|hull city;hull
            epl|Ipswich Town|ipswich town;ipswich
            epl|Leeds United|leeds united;leeds
            epl|Liverpool|liverpool
            epl|Manchester City|manchester city;man city
            epl|Manchester United|manchester united;man utd
            epl|Newcastle United|newcastle united;newcastle
            epl|Nottingham Forest|nottingham forest;nottm forest
            epl|Sunderland|sunderland
            epl|Tottenham Hotspur|tottenham hotspur;spurs
        """.trimIndent(),
        """
            eredivisie|ADO Den Haag|ado den haag
            eredivisie|AZ Alkmaar|az alkmaar
            eredivisie|Ajax Amsterdam|ajax amsterdam;ajax
            eredivisie|Excelsior|excelsior
            eredivisie|FC Groningen|fc groningen
            eredivisie|FC Twente|fc twente
            eredivisie|FC Utrecht|fc utrecht
            eredivisie|Feyenoord Rotterdam|feyenoord rotterdam;feyenoord
            eredivisie|Fortuna Sittard|fortuna sittard;fortuna
            eredivisie|Go Ahead Eagles|go ahead eagles
            eredivisie|Heerenveen|heerenveen
            eredivisie|NEC Nijmegen|nec nijmegen
            eredivisie|PEC Zwolle|pec zwolle
            eredivisie|PSV Eindhoven|psv eindhoven
            eredivisie|SC Cambuur|sc cambuur;cambuur
            eredivisie|Sparta Rotterdam|sparta rotterdam;sparta
            eredivisie|Telstar|telstar
            eredivisie|Willem II|willem ii
        """.trimIndent(),
        """
            euro|Albania|albania
            euro|Austria|austria
            euro|Belgium|belgium
            euro|Croatia|croatia
            euro|Czechia|czechia
            euro|Denmark|denmark
            euro|England|england
            euro|France|france
            euro|Georgia|georgia
            euro|Germany|germany
            euro|Hungary|hungary
            euro|Italy|italy
            euro|Netherlands|netherlands
            euro|Poland|poland
            euro|Portugal|portugal
            euro|Romania|romania
            euro|Scotland|scotland
            euro|Serbia|serbia
            euro|Slovakia|slovakia
            euro|Slovenia|slovenia
            euro|Spain|spain
            euro|Switzerland|switzerland
            euro|Türkiye|turkiye
            euro|Ukraine|ukraine
        """.trimIndent(),
        """
            eurobasket|Belgium|belgium
            eurobasket|Bosnia and Herzegovina|bosnia and herzegovina;bosnia
            eurobasket|Croatia|croatia
            eurobasket|Czechia|czechia;czech republic
            eurobasket|Estonia|estonia
            eurobasket|Finland|finland
            eurobasket|France|france
            eurobasket|Georgia|georgia
            eurobasket|Germany|germany
            eurobasket|Great Britain|great britain
            eurobasket|Greece|greece
            eurobasket|Iceland|iceland
            eurobasket|Israel|israel
            eurobasket|Italy|italy
            eurobasket|Latvia|latvia
            eurobasket|Lithuania|lithuania
            eurobasket|Montenegro|montenegro
            eurobasket|Poland|poland
            eurobasket|Portugal|portugal
            eurobasket|Serbia|serbia
            eurobasket|Slovenia|slovenia
            eurobasket|Spain|spain
            eurobasket|Sweden|sweden
            eurobasket|Turkey|turkey;turkiye
        """.trimIndent(),
        """
            euroleague|AX Armani Exchange Milan|ax armani exchange milan
            euroleague|Anadolu Efes Istanbul|anadolu efes istanbul
            euroleague|Baskonia Vitoria-Gasteiz|baskonia vitoria gasteiz
            euroleague|Besiktas Istanbul|besiktas istanbul
            euroleague|Crvena Zvezda Mts Belgrade|crvena zvezda mts belgrade
            euroleague|Dubai|dubai
            euroleague|FC Barcelona|fc barcelona
            euroleague|FC Bayern Munich|fc bayern munich
            euroleague|Fenerbahce Ulker Istanbul|fenerbahce ulker istanbul
            euroleague|Hapoel Tel-Aviv|hapoel tel aviv
            euroleague|LDLC Asvel Villeurbanne|ldlc asvel villeurbanne
            euroleague|Maccabi Tel Aviv|maccabi tel aviv
            euroleague|Olympiacos Piraeus|olympiacos piraeus
            euroleague|Panathinaikos Athens|panathinaikos athens
            euroleague|Paris Basketball|paris basketball
            euroleague|Partizan Belgrade|partizan belgrade
            euroleague|Real Madrid|real madrid
            euroleague|VIRTUS BOL|virtus bol
            euroleague|Valencia BC|valencia bc
            euroleague|Zalgiris Kaunas|zalgiris kaunas
        """.trimIndent(),
        """
            f1|Alpine|alpine
            f1|Aston Martin|aston martin;astm
            f1|Audi|audi
            f1|Cadillac|cadillac
            f1|Ferrari|ferrari
            f1|Haas|haas
            f1|McLaren|mclaren
            f1|Mercedes|mercedes
            f1|Racing Bulls|racing bulls
            f1|Red Bull|red bull
            f1|Williams|williams
        """.trimIndent(),
        """
            fa-cup|AFC Bournemouth|afc bournemouth;bournemouth
            fa-cup|AFC Fylde|afc fylde
            fa-cup|AFC Hornchurch|afc hornchurch;hornchurh
            fa-cup|AFC Rushden & Diamonds|afc rushden and diamonds;afc rushden
            fa-cup|AFC Wimbledon|afc wimbledon;wimbledon
            fa-cup|Accrington Stanley|accrington stanley;accrington
            fa-cup|Aldershot Town|aldershot town;aldershot
            fa-cup|Altrincham|altrincham
            fa-cup|Alvechurch|alvechurch
            fa-cup|Arsenal|arsenal
            fa-cup|Aston Villa|aston villa
            fa-cup|Barnet|barnet
            fa-cup|Barnsley|barnsley
            fa-cup|Barrow|barrow
            fa-cup|Berkhamsted|berkhamsted
            fa-cup|Birmingham City|birmingham city;birmingham
            fa-cup|Blackburn Rovers|blackburn rovers;blackburn
            fa-cup|Blackpool|blackpool
            fa-cup|Bolton Wanderers|bolton wanderers;bolton
            fa-cup|Boreham Wood|boreham wood
            fa-cup|Bradford City|bradford city;bradford
            fa-cup|Brentford|brentford
            fa-cup|Brighton & Hove Albion|brighton and hove albion;brighton
            fa-cup|Bristol City|bristol city
            fa-cup|Bristol Rovers|bristol rovers
            fa-cup|Bromley|bromley
            fa-cup|Burnley|burnley
            fa-cup|Burton Albion|burton albion
            fa-cup|Cambridge United|cambridge united;cambridge
            fa-cup|Cardiff City|cardiff city;cardiff
            fa-cup|Carlisle United|carlisle united;carlisle
            fa-cup|Charlton Athletic|charlton athletic;charlton
            fa-cup|Chelsea|chelsea
            fa-cup|Cheltenham Town|cheltenham town;cheltenham
            fa-cup|Chesterfield|chesterfield
            fa-cup|Colchester United|colchester united;colchester
            fa-cup|Coventry City|coventry city;coventry
            fa-cup|Crawley Town|crawley town;crawley
            fa-cup|Cray Wanderers|cray wanderers;cray
            fa-cup|Crewe Alexandra|crewe alexandra;crewe
            fa-cup|Crystal Palace|crystal palace;c palace
            fa-cup|Derby County|derby county;derby
            fa-cup|Doncaster Rovers|doncaster rovers;doncaster
            fa-cup|Dover Athletic|dover athletic;dover
            fa-cup|Eastleigh|eastleigh
            fa-cup|Everton|everton
            fa-cup|Exeter City|exeter city;exeter
            fa-cup|FC Halifax Town|fc halifax town;halifax
            fa-cup|Fleetwood Town|fleetwood town
            fa-cup|Forest Green Rovers|forest green rovers;forest green
            fa-cup|Fulham|fulham
            fa-cup|Gillingham|gillingham
            fa-cup|Grimsby Town|grimsby town;grimsby
            fa-cup|Guiseley|guiseley
            fa-cup|Harborough Town|harborough town;harborough
            fa-cup|Harrogate Town|harrogate town;harrogate
            fa-cup|Huddersfield Town|huddersfield town;huddersfield
            fa-cup|Hull City|hull city;hull
            fa-cup|Ipswich Town|ipswich town;ipswich
            fa-cup|Kidderminster Harriers|kidderminster harriers;kid minster
            fa-cup|Leeds United|leeds united;leeds
            fa-cup|Leicester City|leicester city;leicester
            fa-cup|Leyton Orient|leyton orient
            fa-cup|Lincoln City|lincoln city
            fa-cup|Liverpool|liverpool
            fa-cup|Luton Town|luton town;luton
            fa-cup|Macclesfield FC|macclesfield fc;macclesfield
            fa-cup|Manchester City|manchester city;man city
            fa-cup|Manchester United|manchester united;man utd
            fa-cup|Mansfield Town|mansfield town;mansfield
            fa-cup|Marine|marine
            fa-cup|Middlesbrough|middlesbrough;boro
            fa-cup|Millwall|millwall
            fa-cup|Milton Keynes Dons|milton keynes dons;mk dons
            fa-cup|Newcastle United|newcastle united;newcastle
            fa-cup|Newport County|newport county;newport
            fa-cup|Northampton Town|northampton town;northampton
            fa-cup|Norwich City|norwich city
            fa-cup|Nottingham Forest|nottingham forest;nottm forest
            fa-cup|Notts County|notts county
            fa-cup|Oldham Athletic|oldham athletic;oldham
            fa-cup|Oxford City|oxford city
            fa-cup|Oxford United|oxford united;oxford utd
            fa-cup|Peterborough United|peterborough united;peterborough
            fa-cup|Plymouth Argyle|plymouth argyle;plymouth
            fa-cup|Plymouth Parkway|plymouth parkway;plymouth
            fa-cup|Port Vale|port vale
            fa-cup|Portsmouth|portsmouth
            fa-cup|Preston North End|preston north end;preston
            fa-cup|Queens Park Rangers|queens park rangers
            fa-cup|Reading|reading
            fa-cup|Rochdale|rochdale
            fa-cup|Rotherham United|rotherham united;rotherham
            fa-cup|Salford City|salford city
            fa-cup|Salisbury FC|salisbury fc;salisbury
            fa-cup|Scunthorpe United|scunthorpe united;scunthorpe
            fa-cup|Sheffield United|sheffield united;sheffield utd
            fa-cup|Sheffield Wednesday|sheffield wednesday;sheffield wed
            fa-cup|Sholing|sholing
            fa-cup|Shrewsbury Town|shrewsbury town;shrewsbury
            fa-cup|Southampton|southampton
            fa-cup|Stafford Rangers|stafford rangers;stafford
            fa-cup|Stevenage|stevenage
            fa-cup|Stockport County|stockport county;stockport
            fa-cup|Stoke City|stoke city;stoke
            fa-cup|Sunderland|sunderland
            fa-cup|Sutton United|sutton united;sutton utd
            fa-cup|Swansea City|swansea city;swansea
            fa-cup|Swindon Town|swindon town;swindon
            fa-cup|Tottenham Hotspur|tottenham hotspur;spurs
            fa-cup|Tranmere Rovers|tranmere rovers;tranmere
            fa-cup|Walsall|walsall
            fa-cup|Watford|watford
            fa-cup|Wealdstone|wealdstone
            fa-cup|West Bromwich Albion|west bromwich albion;west brom
            fa-cup|West Ham United|west ham united;west ham
            fa-cup|Wigan Athletic|wigan athletic;wigan
            fa-cup|Wimborne Town|wimborne town;wimborne
            fa-cup|Wolverhampton Wanderers|wolverhampton wanderers;wolves
            fa-cup|Worcester City|worcester city;worcester ci
            fa-cup|Wrexham|wrexham
            fa-cup|Wycombe Wanderers|wycombe wanderers;wycombe
            fa-cup|Yeovil Town|yeovil town;yeovil
            fa-cup|York City|york city
        """.trimIndent(),
        """
            fiba-world-cup|Australia|australia
            fiba-world-cup|Belgium|belgium
            fiba-world-cup|China|china
            fiba-world-cup|Czechia|czechia
            fiba-world-cup|France|france
            fiba-world-cup|Germany|germany
            fiba-world-cup|Hungary|hungary
            fiba-world-cup|Italy|italy
            fiba-world-cup|Japan|japan
            fiba-world-cup|Mali|mali
            fiba-world-cup|Nigeria|nigeria
            fiba-world-cup|Puerto Rico|puerto rico
            fiba-world-cup|South Korea|south korea
            fiba-world-cup|Spain|spain
            fiba-world-cup|Türkiye|turkiye
            fiba-world-cup|United States|united states
        """.trimIndent(),
        """
            fifa-world-cup|Algeria|algeria
            fifa-world-cup|Argentina|argentina
            fifa-world-cup|Australia|australia
            fifa-world-cup|Austria|austria
            fifa-world-cup|Belgium|belgium
            fifa-world-cup|Bosnia-Herzegovina|bosnia herzegovina;bosnia herz
            fifa-world-cup|Brazil|brazil
            fifa-world-cup|Canada|canada
            fifa-world-cup|Cape Verde|cape verde
            fifa-world-cup|Colombia|colombia
            fifa-world-cup|Congo DR|congo dr
            fifa-world-cup|Croatia|croatia
            fifa-world-cup|Curaçao|curacao
            fifa-world-cup|Czechia|czechia
            fifa-world-cup|Ecuador|ecuador
            fifa-world-cup|Egypt|egypt
            fifa-world-cup|England|england
            fifa-world-cup|France|france
            fifa-world-cup|Germany|germany
            fifa-world-cup|Ghana|ghana
            fifa-world-cup|Haiti|haiti
            fifa-world-cup|Iran|iran
            fifa-world-cup|Iraq|iraq
            fifa-world-cup|Ivory Coast|ivory coast
            fifa-world-cup|Japan|japan
            fifa-world-cup|Jordan|jordan
            fifa-world-cup|Mexico|mexico
            fifa-world-cup|Morocco|morocco
            fifa-world-cup|Netherlands|netherlands
            fifa-world-cup|New Zealand|new zealand
            fifa-world-cup|Norway|norway
            fifa-world-cup|Panama|panama
            fifa-world-cup|Paraguay|paraguay
            fifa-world-cup|Portugal|portugal
            fifa-world-cup|Qatar|qatar
            fifa-world-cup|Saudi Arabia|saudi arabia
            fifa-world-cup|Scotland|scotland
            fifa-world-cup|Senegal|senegal
            fifa-world-cup|South Africa|south africa
            fifa-world-cup|South Korea|south korea
            fifa-world-cup|Spain|spain
            fifa-world-cup|Sweden|sweden
            fifa-world-cup|Switzerland|switzerland
            fifa-world-cup|Tunisia|tunisia
            fifa-world-cup|Türkiye|turkiye
            fifa-world-cup|United States|united states
            fifa-world-cup|Uruguay|uruguay
            fifa-world-cup|Uzbekistan|uzbekistan
        """.trimIndent(),
        """
            iihf|Austria|austria
            iihf|Canada|canada
            iihf|Czechia|czechia;czech republic
            iihf|Denmark|denmark
            iihf|Finland|finland
            iihf|France|france
            iihf|Germany|germany
            iihf|Great Britain|great britain
            iihf|Kazakhstan|kazakhstan
            iihf|Latvia|latvia
            iihf|Norway|norway
            iihf|Slovakia|slovakia
            iihf|Slovenia|slovenia
            iihf|Sweden|sweden
            iihf|Switzerland|switzerland
            iihf|United States|united states
        """.trimIndent(),
        """
            ilt20|Abu Dhabi Knight Riders|abu dhabi knight riders;knight riders
            ilt20|Desert Vipers|desert vipers;vipers
            ilt20|Dubai Capitals|dubai capitals;capitals
            ilt20|Gulf Giants|gulf giants;giants
            ilt20|MI Emirates|mi emirates;emirates
            ilt20|Sharjah Warriorz|sharjah warriorz;warriorz;sharjah
        """.trimIndent(),
        """
            ipl|Chennai Super Kings|chennai super kings;super kings
            ipl|Delhi Capitals|delhi capitals;capitals
            ipl|Gujarat Titans|gujarat titans
            ipl|Kolkata Knight Riders|kolkata knight riders;knight riders
            ipl|Lucknow Super Giants|lucknow super giants;super giants
            ipl|Mumbai Indians|mumbai indians;indians
            ipl|Punjab Kings|punjab kings;kings
            ipl|Rajasthan Royals|rajasthan royals;royals
            ipl|Royal Challengers Bengaluru|royal challengers bengaluru;royal challengers bangalore;bangalore
            ipl|Sunrisers Hyderabad|sunrisers hyderabad;sunrisers
        """.trimIndent(),
        """
            j1-league|Avispa Fukuoka|avispa fukuoka;a fukuoka
            j1-league|Cerezo Osaka|cerezo osaka
            j1-league|FC Tokyo|fc tokyo;tokyo
            j1-league|Fagiano Okayama|fagiano okayama;okayama
            j1-league|Gamba Osaka|gamba osaka
            j1-league|JEF United Ichihara-Chiba|jef united ichihara chiba;jef utd chiba
            j1-league|Kashima Antlers|kashima antlers;kashima
            j1-league|Kashiwa Reysol|kashiwa reysol;kashiwa
            j1-league|Kawasaki Frontale|kawasaki frontale;kawasaki
            j1-league|Kyoto Sanga|kyoto sanga
            j1-league|Machida Zelvia|machida zelvia
            j1-league|Mito Hollyhock|mito hollyhock
            j1-league|Nagoya Grampus|nagoya grampus;nagoya
            j1-league|Sanfrecce Hiroshima|sanfrecce hiroshima;sanfreece
            j1-league|Shimizu S-Pulse|shimizu s pulse;shimizu
            j1-league|Tokyo Verdy 1969|tokyo verdy 1969;tokyo verdy
            j1-league|Urawa Red Diamonds|urawa red diamonds;urawa reds
            j1-league|V-Varen Nagasaki|v varen nagasaki;v varen
            j1-league|Vissel Kobe|vissel kobe
            j1-league|Yokohama F. Marinos|yokohama f marinos;yokohama fm
        """.trimIndent(),
        """
            k-league|Daegu FC|daegu fc;daegu
            k-league|Daejeon Hana Citizen|daejeon hana citizen;daejeon;daejeon hana
            k-league|FC Anyang|fc anyang;anyang
            k-league|FC Seoul|fc seoul;seoul
            k-league|Gangwon FC|gangwon fc;gangwon
            k-league|Gimcheon Sangmu FC|gimcheon sangmu fc;gimcheon;gimcheon sangmu
            k-league|Gwangju FC|gwangju fc;gwangju
            k-league|Jeju SK FC|jeju sk fc;jeju;jeju united
            k-league|Jeonbuk Hyundai Motors|jeonbuk hyundai motors;jeonbuk;jeonbuk motors
            k-league|Pohang Steelers|pohang steelers;pohang
            k-league|Suwon FC|suwon fc
            k-league|Ulsan HD FC|ulsan hd fc;ulsan;ulsan hd;ulsan hyundai
        """.trimIndent(),
        """
            kbo|Doosan Bears|doosan bears;bears;doosan
            kbo|Hanwha Eagles|hanwha eagles;eagles;hanwha
            kbo|KT Wiz|kt wiz
            kbo|Kia Tigers|kia tigers;tigers
            kbo|Kiwoom Heroes|kiwoom heroes;heroes;kiwoom
            kbo|LG Twins|lg twins;twins
            kbo|Lotte Giants|lotte giants;giants;lotte
            kbo|NC Dinos|nc dinos;dinos
            kbo|SSG Landers|ssg landers;landers
            kbo|Samsung Lions|samsung lions;lions;samsung
        """.trimIndent(),
        """
            la-liga|Alavés|alaves
            la-liga|Athletic Club|athletic club
            la-liga|Atlético Madrid|atletico madrid;atletico
            la-liga|Barcelona|barcelona
            la-liga|Celta Vigo|celta vigo
            la-liga|Deportivo|deportivo
            la-liga|Elche|elche
            la-liga|Espanyol|espanyol
            la-liga|Getafe|getafe
            la-liga|Levante|levante
            la-liga|Málaga|malaga
            la-liga|Osasuna|osasuna
            la-liga|Racing Santander|racing santander;racing
            la-liga|Rayo Vallecano|rayo vallecano;rayo
            la-liga|Real Betis|real betis;betis
            la-liga|Real Madrid|real madrid
            la-liga|Real Sociedad|real sociedad
            la-liga|Sevilla|sevilla
            la-liga|Valencia|valencia
            la-liga|Villarreal|villarreal
        """.trimIndent(),
        """
            libertadores|2 de Mayo|2 de mayo
            libertadores|Always Ready|always ready
            libertadores|Argentinos Juniors|argentinos juniors;argentinos
            libertadores|Atlético Junior|atletico junior;atl junior
            libertadores|Bahia|bahia
            libertadores|Barcelona SC|barcelona sc;barcelona
            libertadores|Boca Juniors|boca juniors;boca
            libertadores|Bolívar|bolivar
            libertadores|Botafogo|botafogo
            libertadores|Carabobo|carabobo
            libertadores|Cerro Porteño|cerro porteno
            libertadores|Coquimbo Unido|coquimbo unido;coquimbo
            libertadores|Corinthians|corinthians
            libertadores|Cruzeiro|cruzeiro
            libertadores|Cusco FC|cusco fc;cusco
            libertadores|Deportes Tolima|deportes tolima;tolima
            libertadores|Deportivo La Guaira|deportivo la guaira;la guaira
            libertadores|Deportivo Táchira|deportivo tachira;tachira
            libertadores|Estudiantes de La Plata|estudiantes de la plata;estudiantes
            libertadores|Flamengo|flamengo
            libertadores|Fluminense|fluminense
            libertadores|Guaraní|guarani
            libertadores|Huachipato|huachipato
            libertadores|Independiente Medellín|independiente medellin;ind medellin
            libertadores|Independiente Rivadavia|independiente rivadavia;ind rivadavia
            libertadores|Independiente Santa Fe|independiente santa fe;santa fe
            libertadores|Independiente del Valle|independiente del valle;ind del valle
            libertadores|Juventud|juventud
            libertadores|Lanús|lanus
            libertadores|Libertad|libertad
            libertadores|Liga de Quito|liga de quito
            libertadores|Liverpool|liverpool
            libertadores|Mirassol|mirassol
            libertadores|Nacional Potosí|nacional potosi;n potosi
            libertadores|Nacional|nacional
            libertadores|O'Higgins|o higgins
            libertadores|Palmeiras|palmeiras
            libertadores|Peñarol|penarol
            libertadores|Platense|platense
            libertadores|Rosario Central|rosario central
            libertadores|Sporting Cristal|sporting cristal
            libertadores|UCV FC|ucv fc
            libertadores|Universidad Católica|universidad catolica;u catolica
            libertadores|Universitario|universitario
        """.trimIndent(),
        """
            liga-mx|América|america
            liga-mx|Atlante|atlante
            liga-mx|Atlas|atlas
            liga-mx|Atlético de San Luis|atletico de san luis;atl san luis
            liga-mx|Cruz Azul|cruz azul
            liga-mx|FC Juárez|fc juarez;juarez
            liga-mx|Guadalajara|guadalajara
            liga-mx|León|leon
            liga-mx|Monterrey|monterrey
            liga-mx|Necaxa|necaxa
            liga-mx|Pachuca|pachuca
            liga-mx|Puebla|puebla
            liga-mx|Pumas UNAM|pumas unam;unam
            liga-mx|Querétaro|queretaro
            liga-mx|Santos|santos
            liga-mx|Tigres UANL|tigres uanl;tigres
            liga-mx|Tijuana|tijuana
            liga-mx|Toluca|toluca
        """.trimIndent(),
        """
            ligue-1|AJ Auxerre|aj auxerre;auxerre
            ligue-1|AS Monaco|as monaco;monaco
            ligue-1|Angers|angers
            ligue-1|Brest|brest
            ligue-1|Le Havre AC|le havre ac
            ligue-1|Le Mans|le mans
            ligue-1|Lens|lens
            ligue-1|Lille|lille
            ligue-1|Lorient|lorient
            ligue-1|Lyon|lyon
            ligue-1|Marseille|marseille
            ligue-1|Nice|nice
            ligue-1|Paris FC|paris fc
            ligue-1|Paris Saint-Germain|paris saint germain
            ligue-1|Stade Rennais|stade rennais;rennes
            ligue-1|Strasbourg|strasbourg
            ligue-1|Toulouse|toulouse
            ligue-1|Troyes|troyes
        """.trimIndent(),
        """
            mlb|Arizona Diamondbacks|arizona diamondbacks;diamondbacks;arizona
            mlb|Athletics|athletics
            mlb|Atlanta Braves|atlanta braves;braves;atlanta
            mlb|Baltimore Orioles|baltimore orioles;orioles;baltimore
            mlb|Boston Red Sox|boston red sox;red sox;boston
            mlb|Chicago Cubs|chicago cubs;cubs;chicago
            mlb|Chicago White Sox|chicago white sox;white sox;chicago
            mlb|Cincinnati Reds|cincinnati reds;reds;cincinnati
            mlb|Cleveland Guardians|cleveland guardians;guardians;cleveland
            mlb|Colorado Rockies|colorado rockies;rockies;colorado
            mlb|Detroit Tigers|detroit tigers;tigers;detroit
            mlb|Houston Astros|houston astros;astros;houston
            mlb|Kansas City Royals|kansas city royals;royals;kansas city
            mlb|Los Angeles Angels|los angeles angels;angels;los angeles
            mlb|Los Angeles Dodgers|los angeles dodgers;dodgers;los angeles
            mlb|Miami Marlins|miami marlins;marlins;miami
            mlb|Milwaukee Brewers|milwaukee brewers;brewers;milwaukee
            mlb|Minnesota Twins|minnesota twins;twins;minnesota
            mlb|New York Mets|new york mets;mets;new york
            mlb|New York Yankees|new york yankees;yankees;new york
            mlb|Philadelphia Phillies|philadelphia phillies;phillies;philadelphia
            mlb|Pittsburgh Pirates|pittsburgh pirates;pirates;pittsburgh
            mlb|San Diego Padres|san diego padres;padres;san diego
            mlb|San Francisco Giants|san francisco giants;giants;san francisco
            mlb|Seattle Mariners|seattle mariners;mariners;seattle
            mlb|St. Louis Cardinals|st louis cardinals;cardinals;st louis
            mlb|Tampa Bay Rays|tampa bay rays;rays;tampa bay
            mlb|Texas Rangers|texas rangers;rangers;texas
            mlb|Toronto Blue Jays|toronto blue jays;blue jays;toronto
            mlb|Washington Nationals|washington nationals;nationals;washington
        """.trimIndent(),
        """
            mls|Atlanta United FC|atlanta united fc;atlanta
            mls|Austin FC|austin fc;austin
            mls|CF Montréal|cf montreal
            mls|Charlotte FC|charlotte fc;charlotte
            mls|Chicago Fire FC|chicago fire fc;chicago
            mls|Colorado Rapids|colorado rapids;colorado
            mls|Columbus Crew|columbus crew;columbus
            mls|D.C. United|d c united
            mls|FC Cincinnati|fc cincinnati;cincinnati
            mls|FC Dallas|fc dallas;dallas
            mls|Houston Dynamo FC|houston dynamo fc;houston
            mls|Inter Miami CF|inter miami cf;miami
            mls|LA Galaxy|la galaxy
            mls|LAFC|lafc
            mls|Minnesota United FC|minnesota united fc;minnesota
            mls|Nashville SC|nashville sc;nashville
            mls|New England Revolution|new england revolution;new england
            mls|New York City FC|new york city fc;nycfc
            mls|Orlando City SC|orlando city sc;orlando
            mls|Philadelphia Union|philadelphia union;philadelphia
            mls|Portland Timbers|portland timbers;portland
            mls|Real Salt Lake|real salt lake;salt lake
            mls|Red Bull New York|red bull new york;red bull ny
            mls|San Diego FC|san diego fc;san diego
            mls|San Jose Earthquakes|san jose earthquakes;san jose
            mls|Seattle Sounders FC|seattle sounders fc;seattle
            mls|Sporting Kansas City|sporting kansas city;kansas city
            mls|St. Louis CITY SC|st louis city sc;st louis
            mls|TBD Away|tbd away
            mls|TBD Home|tbd home
            mls|Toronto FC|toronto fc;toronto
            mls|Vancouver Whitecaps|vancouver whitecaps;vancouver
        """.trimIndent(),
        """
            nations-league|Albania|albania
            nations-league|Andorra|andorra
            nations-league|Armenia|armenia
            nations-league|Austria|austria
            nations-league|Azerbaijan|azerbaijan
            nations-league|Belarus|belarus
            nations-league|Belgium|belgium
            nations-league|Bosnia-Herzegovina|bosnia herzegovina;bosnia herz
            nations-league|Bulgaria|bulgaria
            nations-league|Croatia|croatia
            nations-league|Cyprus|cyprus
            nations-league|Czechia|czechia
            nations-league|Denmark|denmark
            nations-league|England|england
            nations-league|Estonia|estonia
            nations-league|Faroe Islands|faroe islands
            nations-league|Finland|finland
            nations-league|France|france
            nations-league|Georgia|georgia
            nations-league|Germany|germany
            nations-league|Gibraltar|gibraltar
            nations-league|Greece|greece
            nations-league|Hungary|hungary
            nations-league|Iceland|iceland
            nations-league|Israel|israel
            nations-league|Italy|italy
            nations-league|Kazakhstan|kazakhstan
            nations-league|Kosovo|kosovo
            nations-league|Latvia|latvia
            nations-league|Liechtenstein|liechtenstein
            nations-league|Lithuania|lithuania
            nations-league|Luxembourg|luxembourg
            nations-league|Malta|malta
            nations-league|Moldova|moldova
            nations-league|Montenegro|montenegro
            nations-league|Netherlands|netherlands
            nations-league|North Macedonia|north macedonia
            nations-league|Northern Ireland|northern ireland;n ireland
            nations-league|Norway|norway
            nations-league|Poland|poland
            nations-league|Portugal|portugal
            nations-league|Republic of Ireland|republic of ireland;rep ireland
            nations-league|Romania|romania
            nations-league|San Marino|san marino
            nations-league|Scotland|scotland
            nations-league|Serbia|serbia
            nations-league|Slovakia|slovakia
            nations-league|Slovenia|slovenia
            nations-league|Spain|spain
            nations-league|Sweden|sweden
            nations-league|Switzerland|switzerland
            nations-league|Türkiye|turkiye
            nations-league|Ukraine|ukraine
            nations-league|Wales|wales
        """.trimIndent(),
        """
            nba|Atlanta Hawks|atlanta hawks;hawks;atlanta
            nba|Boston Celtics|boston celtics;celtics;boston
            nba|Brooklyn Nets|brooklyn nets;nets;brooklyn
            nba|Charlotte Hornets|charlotte hornets;hornets;charlotte
            nba|Chicago Bulls|chicago bulls;bulls;chicago
            nba|Cleveland Cavaliers|cleveland cavaliers;cavaliers;cleveland
            nba|Dallas Mavericks|dallas mavericks;mavericks;dallas
            nba|Denver Nuggets|denver nuggets;nuggets;denver
            nba|Detroit Pistons|detroit pistons;pistons;detroit
            nba|Golden State Warriors|golden state warriors;warriors;golden state
            nba|Houston Rockets|houston rockets;rockets;houston
            nba|Indiana Pacers|indiana pacers;pacers;indiana
            nba|LA Clippers|la clippers;clippers
            nba|Los Angeles Lakers|los angeles lakers;lakers;los angeles
            nba|Memphis Grizzlies|memphis grizzlies;grizzlies;memphis
            nba|Miami Heat|miami heat;heat;miami
            nba|Milwaukee Bucks|milwaukee bucks;bucks;milwaukee
            nba|Minnesota Timberwolves|minnesota timberwolves;timberwolves;minnesota
            nba|New Orleans Pelicans|new orleans pelicans;pelicans;new orleans
            nba|New York Knicks|new york knicks;knicks;new york
            nba|Oklahoma City Thunder|oklahoma city thunder;thunder;oklahoma city
            nba|Orlando Magic|orlando magic;magic;orlando
            nba|Philadelphia 76ers|philadelphia 76ers;76ers;philadelphia
            nba|Phoenix Suns|phoenix suns;suns;phoenix
            nba|Portland Trail Blazers|portland trail blazers;trail blazers;portland
            nba|Sacramento Kings|sacramento kings;kings;sacramento
            nba|San Antonio Spurs|san antonio spurs;spurs;san antonio
            nba|Toronto Raptors|toronto raptors;raptors;toronto
            nba|Utah Jazz|utah jazz;jazz;utah
            nba|Washington Wizards|washington wizards;wizards;washington
        """.trimIndent(),
        """
            nba-g|Austin Spurs|austin spurs;spurs;austin
            nba-g|Capital City Go-Go|capital city go go;go go;capital city
            nba-g|Cleveland Charge|cleveland charge;charge;cleveland
            nba-g|Coachella Valley Lakers|coachella valley lakers;lakers;coachella valley
            nba-g|College Park Skyhawks|college park skyhawks;skyhawks;college park
            nba-g|Delaware Blue Coats|delaware blue coats;blue coats;delaware
            nba-g|G League Ignite|g league ignite;ignite;g league
            nba-g|G League United|g league united;g league
            nba-g|Grand Rapids Gold|grand rapids gold;gold;grand rapids
            nba-g|Greensboro Swarm|greensboro swarm;swarm;greensboro
            nba-g|Iowa Wolves|iowa wolves;wolves;iowa
            nba-g|Laketown Squadron|laketown squadron;squadron;laketown
            nba-g|Long Island Nets|long island nets;nets;long island
            nba-g|MEGA MIS|mega mis;mega
            nba-g|Maine Celtics|maine celtics;celtics;maine
            nba-g|Memphis Hustle|memphis hustle;hustle;memphis
            nba-g|Mexico City Capitanes|mexico city capitanes;capitanes;mexico city
            nba-g|Motor City Cruise|motor city cruise;cruise;motor city
            nba-g|Noblesville Boom|noblesville boom;boom;noblesville
            nba-g|Oklahoma City Blue|oklahoma city blue;blue;oklahoma city
            nba-g|Osceola Magic|osceola magic;magic;osceola
            nba-g|Raptors 905|raptors 905;raptors
            nba-g|Rio Grande Valley Vipers|rio grande valley vipers;vipers;rio grande valley
            nba-g|Rip City Remix|rip city remix;remix;rip city
            nba-g|Salt Lake City Stars|salt lake city stars;stars;salt lake city
            nba-g|San Diego Clippers|san diego clippers;clippers;san diego
            nba-g|Santa Cruz Warriors|santa cruz warriors;warriors;santa cruz
            nba-g|Sioux Falls Skyforce|sioux falls skyforce;skyforce;sioux falls
            nba-g|Stockton Kings|stockton kings;kings;stockton
            nba-g|Texas Legends|texas legends;legends;texas
            nba-g|Valley Suns|valley suns;suns;valley
            nba-g|Westchester Knicks|westchester knicks;knicks;westchester
            nba-g|Windy City Bulls|windy city bulls;bulls;windy city
            nba-g|Wisconsin Herd|wisconsin herd;herd;wisconsin
        """.trimIndent(),
        """
            nbl|Adelaide 36ers|adelaide 36ers;36ers;adelaide
            nbl|Brisbane Bullets|brisbane bullets;bullets;brisbane
            nbl|Cairns Taipans|cairns taipans;taipans;cairns
            nbl|Illawarra Hawks|illawarra hawks;hawks;illawarra
            nbl|Melbourne United|melbourne united;melbourne
            nbl|New Zealand Breakers|new zealand breakers;breakers;new zealand
            nbl|Perth Wildcats|perth wildcats;wildcats;perth
            nbl|South East Melbourne Phoenix|south east melbourne phoenix;phoenix;south east melbourne
            nbl|Sydney Kings|sydney kings;kings;sydney
            nbl|Tasmania JackJumpers|tasmania jackjumpers;jackjumpers;tasmania
        """.trimIndent(),
        """
            ncaa-basketball|American University Eagles|american university eagles;american;american university
            ncaa-basketball|Arizona State Sun Devils|arizona state sun devils;arizona st;arizona state
            ncaa-basketball|Arizona Wildcats|arizona wildcats;arizona
            ncaa-basketball|Arkansas Razorbacks|arkansas razorbacks;arkansas
            ncaa-basketball|Auburn Tigers|auburn tigers;auburn
            ncaa-basketball|Bellarmine Knights|bellarmine knights;bellarmine
            ncaa-basketball|Boise State Broncos|boise state broncos;boise st;boise state
            ncaa-basketball|Bradley Braves|bradley braves;bradley
            ncaa-basketball|Cal Poly Mustangs|cal poly mustangs;cal poly
            ncaa-basketball|California Golden Bears|california golden bears;california
            ncaa-basketball|Colorado Buffaloes|colorado buffaloes;colorado
            ncaa-basketball|Colorado State Rams|colorado state rams;colorado st;colorado state
            ncaa-basketball|Delaware Blue Hens|delaware blue hens;delaware
            ncaa-basketball|Florida A&M Rattlers|florida a and m rattlers;florida a and m
            ncaa-basketball|Florida Gators|florida gators;florida
            ncaa-basketball|Florida State Seminoles|florida state seminoles;florida st;florida state
            ncaa-basketball|George Washington Revolutionaries|george washington revolutionaries;g washington;george washington
            ncaa-basketball|Georgetown Hoyas|georgetown hoyas;georgetown
            ncaa-basketball|Georgia Bulldogs|georgia bulldogs;georgia
            ncaa-basketball|Georgia Tech Yellow Jackets|georgia tech yellow jackets;georgia tech
            ncaa-basketball|Hawai'i Rainbow Warriors|hawai i rainbow warriors;hawai i
            ncaa-basketball|Howard Bison|howard bison;howard
            ncaa-basketball|IU Indianapolis Jaguars|iu indianapolis jaguars;iu indy;iu indianapolis
            ncaa-basketball|Idaho Vandals|idaho vandals;idaho
            ncaa-basketball|Indiana Hoosiers|indiana hoosiers;indiana
            ncaa-basketball|Iowa State Cyclones|iowa state cyclones;iowa state
            ncaa-basketball|Jacksonville State Gamecocks|jacksonville state gamecocks;jax state;jacksonville state
            ncaa-basketball|Kentucky Wildcats|kentucky wildcats;kentucky
            ncaa-basketball|Louisville Cardinals|louisville cardinals;louisville
            ncaa-basketball|Murray State Racers|murray state racers;murray st;murray state
            ncaa-basketball|Northern Kentucky Norse|northern kentucky norse;n kentucky;northern kentucky
            ncaa-basketball|Northwestern Wildcats|northwestern wildcats;northwestern
            ncaa-basketball|Notre Dame Fighting Irish|notre dame fighting irish;notre dame
            ncaa-basketball|Sacramento State Hornets|sacramento state hornets;sacramento st;sacramento state
            ncaa-basketball|San Diego State Aztecs|san diego state aztecs;san diego st;san diego state
            ncaa-basketball|San José State Spartans|san jose state spartans;san jose st;san jose state
            ncaa-basketball|South Alabama Jaguars|south alabama jaguars;south alabama
            ncaa-basketball|South Florida Bulls|south florida bulls;south florida
            ncaa-basketball|Southern Illinois Salukis|southern illinois salukis;s illinois;southern illinois
            ncaa-basketball|Southern Indiana Screaming Eagles|southern indiana screaming eagles;s indiana;southern indiana
            ncaa-basketball|Stanford Cardinal|stanford cardinal;stanford
            ncaa-basketball|Stetson Hatters|stetson hatters;stetson
            ncaa-basketball|UAB Blazers|uab blazers
            ncaa-basketball|UC Riverside Highlanders|uc riverside highlanders;uc riverside
            ncaa-basketball|UC San Diego Tritons|uc san diego tritons;uc san diego
            ncaa-basketball|UCLA Bruins|ucla bruins;ucla
            ncaa-basketball|UConn Huskies|uconn huskies;uconn
            ncaa-basketball|UIC Flames|uic flames
            ncaa-basketball|USC Trojans|usc trojans
            ncaa-basketball|Yale Bulldogs|yale bulldogs;yale
        """.trimIndent(),
        """
            ncaa-football|Amherst Mammoths|amherst mammoths;amherst
            ncaa-football|Arizona State Sun Devils|arizona state sun devils;arizona st;arizona state
            ncaa-football|Arizona Wildcats|arizona wildcats;arizona
            ncaa-football|Arkansas Razorbacks|arkansas razorbacks;arkansas
            ncaa-football|Auburn Tigers|auburn tigers;auburn
            ncaa-football|Boise State Broncos|boise state broncos;boise st;boise state
            ncaa-football|Bridgewater State Bears|bridgewater state bears;bridgewater st;bridgewater state
            ncaa-football|Buena Vista Beavers|buena vista beavers;buena vista
            ncaa-football|Cal Poly Mustangs|cal poly mustangs;cal poly
            ncaa-football|California Golden Bears|california golden bears;california
            ncaa-football|Carroll (WI) Pioneers|carroll wi pioneers;carroll wi
            ncaa-football|Claremont Mudd Scripps Stags|claremont mudd scripps stags;claremont m s;claremont mudd scripps
            ncaa-football|Colby White Mules|colby white mules;colby
            ncaa-football|Colorado Buffaloes|colorado buffaloes;colorado
            ncaa-football|Colorado Mesa Mavericks|colorado mesa mavericks;colorado mesa
            ncaa-football|Colorado State Rams|colorado state rams;colorado st;colorado state
            ncaa-football|Curry Colonels|curry colonels;curry
            ncaa-football|Delaware Blue Hens|delaware blue hens;delaware
            ncaa-football|Dubuque Spartans|dubuque spartans;dubuque
            ncaa-football|Elmhurst Bluejays|elmhurst bluejays;elmhurst
            ncaa-football|Florida A&M Rattlers|florida a and m rattlers;florida a and m
            ncaa-football|Florida Gators|florida gators;florida
            ncaa-football|Florida State Seminoles|florida state seminoles;florida st;florida state
            ncaa-football|Georgetown Hoyas|georgetown hoyas;georgetown
            ncaa-football|Georgia Bulldogs|georgia bulldogs;georgia
            ncaa-football|Georgia Tech Yellow Jackets|georgia tech yellow jackets;georgia tech
            ncaa-football|Grinnell Pioneers|grinnell pioneers;grinnell
            ncaa-football|Hawai'i Rainbow Warriors|hawai i rainbow warriors;hawai i
            ncaa-football|Howard Bison|howard bison;howard
            ncaa-football|Idaho Vandals|idaho vandals;idaho
            ncaa-football|Iowa State Cyclones|iowa state cyclones;iowa state
            ncaa-football|Jacksonville State Gamecocks|jacksonville state gamecocks;jax state;jacksonville state
            ncaa-football|Luther Norse|luther norse;luther
            ncaa-football|Millikin Big Blue|millikin big blue;millikin
            ncaa-football|Morehouse Maroon Tigers|morehouse maroon tigers;morehouse
            ncaa-football|North Park Vikings|north park vikings;north park
            ncaa-football|Northwestern Wildcats|northwestern wildcats;northwestern
            ncaa-football|Redlands Bulldogs|redlands bulldogs;redlands
            ncaa-football|Sacramento State Hornets|sacramento state hornets;sacramento st;sacramento state
            ncaa-football|San Diego State Aztecs|san diego state aztecs;san diego st;san diego state
            ncaa-football|San José State Spartans|san jose state spartans;san jose st;san jose state
            ncaa-football|South Alabama Jaguars|south alabama jaguars;south alabama
            ncaa-football|South Florida Bulls|south florida bulls;south florida
            ncaa-football|Stanford Cardinal|stanford cardinal;stanford
            ncaa-football|Stetson Hatters|stetson hatters;stetson
            ncaa-football|UAB Blazers|uab blazers
            ncaa-football|UCLA Bruins|ucla bruins;ucla
            ncaa-football|UConn Huskies|uconn huskies;uconn
            ncaa-football|USC Trojans|usc trojans
            ncaa-football|Yale Bulldogs|yale bulldogs;yale
        """.trimIndent(),
        """
            nfl|Arizona Cardinals|arizona cardinals;cardinals;arizona
            nfl|Atlanta Falcons|atlanta falcons;falcons;atlanta
            nfl|Baltimore Ravens|baltimore ravens;ravens;baltimore
            nfl|Buffalo Bills|buffalo bills;bills;buffalo
            nfl|Carolina Panthers|carolina panthers;panthers;carolina
            nfl|Chicago Bears|chicago bears;bears;chicago
            nfl|Cincinnati Bengals|cincinnati bengals;bengals;cincinnati
            nfl|Cleveland Browns|cleveland browns;browns;cleveland
            nfl|Dallas Cowboys|dallas cowboys;cowboys;dallas
            nfl|Denver Broncos|denver broncos;broncos;denver
            nfl|Detroit Lions|detroit lions;lions;detroit
            nfl|Green Bay Packers|green bay packers;packers;green bay
            nfl|Houston Texans|houston texans;texans;houston
            nfl|Indianapolis Colts|indianapolis colts;colts;indianapolis
            nfl|Jacksonville Jaguars|jacksonville jaguars;jaguars;jacksonville
            nfl|Kansas City Chiefs|kansas city chiefs;chiefs;kansas city
            nfl|Las Vegas Raiders|las vegas raiders;raiders;las vegas
            nfl|Los Angeles Chargers|los angeles chargers;chargers;los angeles
            nfl|Los Angeles Rams|los angeles rams;rams;los angeles
            nfl|Miami Dolphins|miami dolphins;dolphins;miami
            nfl|Minnesota Vikings|minnesota vikings;vikings;minnesota
            nfl|New England Patriots|new england patriots;patriots;new england
            nfl|New Orleans Saints|new orleans saints;saints;new orleans
            nfl|New York Giants|new york giants;giants;new york
            nfl|New York Jets|new york jets;jets;new york
            nfl|Philadelphia Eagles|philadelphia eagles;eagles;philadelphia
            nfl|Pittsburgh Steelers|pittsburgh steelers;steelers;pittsburgh
            nfl|San Francisco 49ers|san francisco 49ers;49ers;san francisco
            nfl|Seattle Seahawks|seattle seahawks;seahawks;seattle
            nfl|Tampa Bay Buccaneers|tampa bay buccaneers;buccaneers;tampa bay
            nfl|Tennessee Titans|tennessee titans;titans;tennessee
            nfl|Washington Commanders|washington commanders;commanders;washington
        """.trimIndent(),
        """
            nhl|Anaheim Ducks|anaheim ducks;ducks;anaheim
            nhl|Boston Bruins|boston bruins;bruins;boston
            nhl|Buffalo Sabres|buffalo sabres;sabres;buffalo
            nhl|Calgary Flames|calgary flames;flames;calgary
            nhl|Carolina Hurricanes|carolina hurricanes;hurricanes;carolina
            nhl|Chicago Blackhawks|chicago blackhawks;blackhawks;chicago
            nhl|Colorado Avalanche|colorado avalanche;avalanche;colorado
            nhl|Columbus Blue Jackets|columbus blue jackets;blue jackets;columbus
            nhl|Dallas Stars|dallas stars;stars;dallas
            nhl|Detroit Red Wings|detroit red wings;red wings;detroit
            nhl|Edmonton Oilers|edmonton oilers;oilers;edmonton
            nhl|Florida Panthers|florida panthers;panthers;florida
            nhl|Los Angeles Kings|los angeles kings;kings;los angeles
            nhl|Minnesota Wild|minnesota wild;wild;minnesota
            nhl|Montreal Canadiens|montreal canadiens;canadiens;montreal
            nhl|Nashville Predators|nashville predators;predators;nashville
            nhl|New Jersey Devils|new jersey devils;devils;new jersey
            nhl|New York Islanders|new york islanders;islanders;new york
            nhl|New York Rangers|new york rangers;rangers;new york
            nhl|Ottawa Senators|ottawa senators;senators;ottawa
            nhl|Philadelphia Flyers|philadelphia flyers;flyers;philadelphia
            nhl|Pittsburgh Penguins|pittsburgh penguins;penguins;pittsburgh
            nhl|San Jose Sharks|san jose sharks;sharks;san jose
            nhl|Seattle Kraken|seattle kraken;kraken;seattle
            nhl|St. Louis Blues|st louis blues;blues;st louis
            nhl|Tampa Bay Lightning|tampa bay lightning;lightning;tampa bay
            nhl|Toronto Maple Leafs|toronto maple leafs;maple leafs;toronto
            nhl|Utah Mammoth|utah mammoth;mammoth;utah
            nhl|Vancouver Canucks|vancouver canucks;canucks;vancouver
            nhl|Vegas Golden Knights|vegas golden knights;golden knights;vegas
            nhl|Washington Capitals|washington capitals;capitals;washington
            nhl|Winnipeg Jets|winnipeg jets;jets;winnipeg
        """.trimIndent(),
        """
            npb|Chiba Lotte Marines|chiba lotte marines;lotte marines;marines
            npb|Chunichi Dragons|chunichi dragons;dragons;chunichi
            npb|Fukuoka SoftBank Hawks|fukuoka softbank hawks;softbank hawks;hawks
            npb|Hanshin Tigers|hanshin tigers;tigers;hanshin
            npb|Hiroshima Toyo Carp|hiroshima toyo carp;toyo carp;carp
            npb|Hokkaido Nippon-Ham Fighters|hokkaido nippon ham fighters;nippon ham fighters;fighters
            npb|Orix Buffaloes|orix buffaloes;buffaloes;orix
            npb|Saitama Seibu Lions|saitama seibu lions;seibu lions;lions
            npb|Tohoku Rakuten Golden Eagles|tohoku rakuten golden eagles;rakuten golden eagles;eagles
            npb|Tokyo Yakult Swallows|tokyo yakult swallows;yakult swallows;swallows
            npb|Yokohama DeNA BayStars|yokohama dena baystars;dena baystars;baystars
            npb|Yomiuri Giants|yomiuri giants;giants;yomiuri
        """.trimIndent(),
        """
            nrl|Brisbane Broncos|brisbane broncos;broncos;brisbane
            nrl|Canberra Raiders|canberra raiders;raiders;canberra
            nrl|Canterbury-Bankstown Bulldogs|canterbury bankstown bulldogs;bulldogs
            nrl|Cronulla-Sutherland Sharks|cronulla sutherland sharks;sharks
            nrl|Dolphins|dolphins
            nrl|Gold Coast Titans|gold coast titans;titans
            nrl|Manly Warringah Sea Eagles|manly warringah sea eagles;sea eagles;manly
            nrl|Melbourne Storm|melbourne storm;storm;melbourne
            nrl|New Zealand Warriors|new zealand warriors;warriors
            nrl|Newcastle Knights|newcastle knights;knights;newcastle
            nrl|North Queensland Cowboys|north queensland cowboys;cowboys
            nrl|Parramatta Eels|parramatta eels;eels;parramatta
            nrl|Penrith Panthers|penrith panthers;panthers;penrith
            nrl|South Sydney Rabbitohs|south sydney rabbitohs;rabbitohs;sydney
            nrl|St George Illawarra Dragons|st george illawarra dragons;dragons
            nrl|Sydney Roosters|sydney roosters;roosters;sydney
            nrl|Wests Tigers|wests tigers
        """.trimIndent(),
        """
            nrlw|Brisbane Broncos|brisbane broncos;broncos;brisbane
            nrlw|Canberra Raiders|canberra raiders;raiders;canberra
            nrlw|Canterbury-Bankstown Bulldogs|canterbury bankstown bulldogs;bulldogs
            nrlw|Cronulla-Sutherland Sharks|cronulla sutherland sharks;sharks
            nrlw|Gold Coast Titans|gold coast titans;titans
            nrlw|New Zealand Warriors|new zealand warriors;warriors
            nrlw|Newcastle Knights|newcastle knights;knights;newcastle
            nrlw|North Queensland Cowboys|north queensland cowboys;cowboys
            nrlw|Parramatta Eels|parramatta eels;eels;parramatta
            nrlw|St George Illawarra Dragons|st george illawarra dragons;dragons
            nrlw|Sydney Roosters|sydney roosters;roosters
            nrlw|Wests Tigers|wests tigers;tigers
        """.trimIndent(),
        """
            nwsl|Angel City FC|angel city fc;angel city
            nwsl|Bay FC|bay fc
            nwsl|Boston Legacy FC|boston legacy fc;boston
            nwsl|Chicago Stars FC|chicago stars fc;chicago
            nwsl|Denver Summit FC|denver summit fc;denver
            nwsl|Gotham FC|gotham fc;gotham
            nwsl|Houston Dash|houston dash;houston
            nwsl|Kansas City Current|kansas city current;kansas city
            nwsl|North Carolina Courage|north carolina courage;north carolina
            nwsl|Orlando Pride|orlando pride;orlando
            nwsl|Portland Thorns FC|portland thorns fc;portland
            nwsl|Racing Louisville FC|racing louisville fc;louisville
            nwsl|San Diego Wave FC|san diego wave fc;san diego
            nwsl|Seattle Reign FC|seattle reign fc;seattle
            nwsl|Utah Royals|utah royals;utah
            nwsl|Washington Spirit|washington spirit;washington
        """.trimIndent(),
        """
            premiership-rugby|Bath Rugby|bath rugby;bath
            premiership-rugby|Bristol Rugby|bristol rugby;bristol;bristol bears
            premiership-rugby|Exeter Chiefs|exeter chiefs;exeter
            premiership-rugby|Gloucester Rugby|gloucester rugby;gloucester
            premiership-rugby|Harlequins|harlequins;quins
            premiership-rugby|Leicester Tigers|leicester tigers;leicester
            premiership-rugby|Newcastle Falcons|newcastle falcons;newcastle
            premiership-rugby|Northampton Saints|northampton saints;northampton;saints
            premiership-rugby|Sale Sharks|sale sharks;sale
            premiership-rugby|Saracens|saracens;sarries
        """.trimIndent(),
        """
            primeira-liga|Académico de Viseu|academico de viseu;academico
            primeira-liga|Alverca|alverca
            primeira-liga|Arouca|arouca
            primeira-liga|Benfica|benfica
            primeira-liga|Braga|braga
            primeira-liga|C.D. Nacional|c d nacional;nacional
            primeira-liga|Casa Pia|casa pia
            primeira-liga|Estoril|estoril
            primeira-liga|Estrela|estrela
            primeira-liga|FC Famalicao|fc famalicao
            primeira-liga|FC Porto|fc porto
            primeira-liga|Gil Vicente|gil vicente
            primeira-liga|Maritimo|maritimo
            primeira-liga|Moreirense|moreirense
            primeira-liga|Rio Ave|rio ave
            primeira-liga|Santa Clara|santa clara
            primeira-liga|Sporting CP|sporting cp
            primeira-liga|Vitória de Guimaraes|vitoria de guimaraes;vitoria
        """.trimIndent(),
        """
            psl|Islamabad United|islamabad united;islamabad
            psl|Karachi Kings|karachi kings;karachi
            psl|Lahore Qalandars|lahore qalandars;lahore
            psl|Multan Sultans|multan sultans;multan
            psl|Peshawar Zalmi|peshawar zalmi;peshawar
            psl|Quetta Gladiators|quetta gladiators;quetta
        """.trimIndent(),
        """
            rugby-champions-cup|Bath Rugby|bath rugby
            rugby-champions-cup|Bayonne|bayonne
            rugby-champions-cup|Bordeaux Begles|bordeaux begles
            rugby-champions-cup|Bristol Rugby|bristol rugby
            rugby-champions-cup|Bulls|bulls
            rugby-champions-cup|Cardiff Blues|cardiff blues
            rugby-champions-cup|Connacht|connacht
            rugby-champions-cup|Exeter Chiefs|exeter chiefs
            rugby-champions-cup|Glasgow Warriors|glasgow warriors
            rugby-champions-cup|Harlequins|harlequins
            rugby-champions-cup|La Rochelle|la rochelle
            rugby-champions-cup|Leicester Tigers|leicester tigers
            rugby-champions-cup|Leinster|leinster
            rugby-champions-cup|Lyon|lyon
            rugby-champions-cup|Munster|munster
            rugby-champions-cup|Northampton Saints|northampton saints
            rugby-champions-cup|Racing 92|racing 92
            rugby-champions-cup|Sale Sharks|sale sharks
            rugby-champions-cup|Saracens|saracens
            rugby-champions-cup|Stade Francais Paris|stade francais paris
            rugby-champions-cup|Stade Toulousain|stade toulousain
            rugby-champions-cup|Stormers|stormers
            rugby-champions-cup|Toulon|toulon
            rugby-champions-cup|Ulster|ulster
        """.trimIndent(),
        """
            rugby-championship|Argentina|argentina
            rugby-championship|Australia|australia
            rugby-championship|New Zealand|new zealand
            rugby-championship|South Africa|south africa
        """.trimIndent(),
        """
            rugby-world-cup|Argentina|argentina
            rugby-world-cup|Australia|australia
            rugby-world-cup|Chile|chile
            rugby-world-cup|England|england
            rugby-world-cup|Fiji|fiji
            rugby-world-cup|France|france
            rugby-world-cup|Georgia|georgia
            rugby-world-cup|Ireland|ireland
            rugby-world-cup|Italy|italy
            rugby-world-cup|Japan|japan
            rugby-world-cup|Namibia|namibia
            rugby-world-cup|New Zealand|new zealand
            rugby-world-cup|Portugal|portugal
            rugby-world-cup|Romania|romania
            rugby-world-cup|Samoa|samoa
            rugby-world-cup|Scotland|scotland
            rugby-world-cup|South Africa|south africa
            rugby-world-cup|Tonga|tonga
            rugby-world-cup|Uruguay|uruguay
            rugby-world-cup|Wales|wales
        """.trimIndent(),
        """
            sa20|Durban's Super Giants|durban s super giants;super giants;durban
            sa20|Joburg Super Kings|joburg super kings;super kings;joburg;johannesburg
            sa20|MI Cape Town|mi cape town;cape town
            sa20|Paarl Royals|paarl royals;paarl
            sa20|Pretoria Capitals|pretoria capitals;pretoria
            sa20|Sunrisers Eastern Cape|sunrisers eastern cape;sunrisers;eastern cape
        """.trimIndent(),
        """
            saudi-pro-league|Abha|abha
            saudi-pro-league|Al Ahli|al ahli
            saudi-pro-league|Al Diriyah|al diriyah
            saudi-pro-league|Al Ettifaq|al ettifaq
            saudi-pro-league|Al Faisaly|al faisaly
            saudi-pro-league|Al Fateh|al fateh
            saudi-pro-league|Al Fayha|al fayha
            saudi-pro-league|Al Hazem|al hazem
            saudi-pro-league|Al Hilal|al hilal
            saudi-pro-league|Al Ittihad|al ittihad
            saudi-pro-league|Al Khaleej|al khaleej
            saudi-pro-league|Al Kholood|al kholood
            saudi-pro-league|Al Nassr|al nassr
            saudi-pro-league|Al Qadsiah|al qadsiah
            saudi-pro-league|Al Riyadh|al riyadh
            saudi-pro-league|Al Shabab|al shabab
            saudi-pro-league|Al Taawoun|al taawoun
            saudi-pro-league|Neom SC|neom sc
        """.trimIndent(),
        """
            scottish-premiership|Aberdeen|aberdeen
            scottish-premiership|Celtic|celtic
            scottish-premiership|Dundee United|dundee united;dundee utd
            scottish-premiership|Dundee|dundee
            scottish-premiership|Falkirk|falkirk
            scottish-premiership|Heart of Midlothian|heart of midlothian;hearts
            scottish-premiership|Hibernian|hibernian
            scottish-premiership|Kilmarnock|kilmarnock
            scottish-premiership|Motherwell|motherwell
            scottish-premiership|Rangers|rangers
            scottish-premiership|St Johnstone|st johnstone
            scottish-premiership|St Mirren|st mirren
        """.trimIndent(),
        """
            serie-a|AC Milan|ac milan;milan
            serie-a|AS Roma|as roma
            serie-a|Atalanta|atalanta
            serie-a|Bologna|bologna
            serie-a|Cagliari|cagliari
            serie-a|Como|como
            serie-a|Fiorentina|fiorentina
            serie-a|Frosinone|frosinone
            serie-a|Genoa|genoa
            serie-a|Internazionale|internazionale;inter milan
            serie-a|Juventus|juventus
            serie-a|Lazio|lazio
            serie-a|Lecce|lecce
            serie-a|Monza|monza
            serie-a|Napoli|napoli
            serie-a|Parma|parma
            serie-a|Sassuolo|sassuolo
            serie-a|Torino|torino
            serie-a|Udinese|udinese
            serie-a|Venezia|venezia
        """.trimIndent(),
        """
            sheffield-shield|New South Wales|new south wales;nsw blues
            sheffield-shield|Queensland|queensland;queensland bulls
            sheffield-shield|South Australia|south australia;south australian redbacks
            sheffield-shield|Tasmania|tasmania;tasmanian tigers
            sheffield-shield|Victoria|victoria;victorian bushrangers
            sheffield-shield|Western Australia|western australia;western warriors
        """.trimIndent(),
        """
            six-nations|England|england
            six-nations|France|france
            six-nations|Ireland|ireland
            six-nations|Italy|italy
            six-nations|Scotland|scotland
            six-nations|Wales|wales
        """.trimIndent(),
        """
            state-of-origin|New South Wales Blues|new south wales blues;new south wales
            state-of-origin|Queensland Maroons|queensland maroons;queensland
        """.trimIndent(),
        """
            super-league|Castleford Tigers|castleford tigers;castleford
            super-league|Catalans Dragons|catalans dragons;catalans
            super-league|Huddersfield Giants|huddersfield giants;huddersfield
            super-league|Hull FC|hull fc
            super-league|Hull Kingston Rovers|hull kingston rovers;hull kr
            super-league|Leeds Rhinos|leeds rhinos;leeds
            super-league|Leigh Leopards|leigh leopards;leigh
            super-league|Salford Red Devils|salford red devils;salford
            super-league|St Helens|st helens;saints
            super-league|Wakefield Trinity|wakefield trinity;wakefield
            super-league|Warrington Wolves|warrington wolves;warrington
            super-league|Wigan Warriors|wigan warriors;wigan
        """.trimIndent(),
        """
            super-lig|Alanyaspor|alanyaspor
            super-lig|Amed SFK|amed sfk
            super-lig|Besiktas|besiktas
            super-lig|Caykur Rizespor|caykur rizespor
            super-lig|Erzurum BB|erzurum bb;erzurum
            super-lig|Eyupspor|eyupspor
            super-lig|Fenerbahce|fenerbahce
            super-lig|Galatasaray|galatasaray
            super-lig|Gaziantep FK|gaziantep fk;gaziantep
            super-lig|Genclerbirligi|genclerbirligi;genclerbirli
            super-lig|Goztepe|goztepe
            super-lig|Istanbul Basaksehir|istanbul basaksehir;istanbul bb
            super-lig|Kasimpasa|kasimpasa
            super-lig|Kocaelispor|kocaelispor
            super-lig|Konyaspor|konyaspor
            super-lig|Samsunspor|samsunspor
            super-lig|Trabzonspor|trabzonspor
            super-lig|Çorum FK|corum fk
        """.trimIndent(),
        """
            super-netball|Adelaide Thunderbirds|adelaide thunderbirds;thunderbirds
            super-netball|Giants Netball|giants netball;giants
            super-netball|Melbourne Mavericks|melbourne mavericks;mavericks
            super-netball|Melbourne Vixens|melbourne vixens;vixens
            super-netball|NSW Swifts|nsw swifts;swifts
            super-netball|Queensland Firebirds|queensland firebirds;firebirds
            super-netball|Sunshine Coast Lightning|sunshine coast lightning;lightning
            super-netball|West Coast Fever|west coast fever;fever
        """.trimIndent(),
        """
            super-rugby|Blues|blues;auckland blues
            super-rugby|Brumbies|brumbies;act brumbies
            super-rugby|Chiefs|chiefs;waikato chiefs
            super-rugby|Crusaders|crusaders;canterbury crusaders
            super-rugby|Fijian Drua|fijian drua;drua
            super-rugby|Highlanders|highlanders;otago highlanders
            super-rugby|Hurricanes|hurricanes;wellington hurricanes
            super-rugby|Melbourne Rebels|melbourne rebels;rebels
            super-rugby|Moana Pasifika|moana pasifika
            super-rugby|New South Wales Waratahs|new south wales waratahs;waratahs;nsw waratahs
            super-rugby|Queensland Reds|queensland reds;reds
            super-rugby|Western Force|western force;force
        """.trimIndent(),
        """
            t20-world-cup|Afghanistan|afghanistan
            t20-world-cup|Australia|australia
            t20-world-cup|Bangladesh|bangladesh
            t20-world-cup|Canada|canada
            t20-world-cup|England|england
            t20-world-cup|India|india
            t20-world-cup|Ireland|ireland
            t20-world-cup|Namibia|namibia
            t20-world-cup|Nepal|nepal
            t20-world-cup|Netherlands|netherlands
            t20-world-cup|New Zealand|new zealand
            t20-world-cup|Oman|oman
            t20-world-cup|Pakistan|pakistan
            t20-world-cup|Papua New Guinea|papua new guinea
            t20-world-cup|Scotland|scotland
            t20-world-cup|South Africa|south africa
            t20-world-cup|Sri Lanka|sri lanka
            t20-world-cup|USA|usa;united states
            t20-world-cup|Uganda|uganda
            t20-world-cup|West Indies|west indies
            t20-world-cup|Zimbabwe|zimbabwe
        """.trimIndent(),
        """
            test-cricket|Afghanistan|afghanistan
            test-cricket|Australia|australia
            test-cricket|Bangladesh|bangladesh
            test-cricket|England|england
            test-cricket|India|india
            test-cricket|Ireland|ireland
            test-cricket|New Zealand|new zealand
            test-cricket|Pakistan|pakistan
            test-cricket|South Africa|south africa
            test-cricket|Sri Lanka|sri lanka
            test-cricket|West Indies|west indies
            test-cricket|Zimbabwe|zimbabwe
        """.trimIndent(),
        """
            the-hundred|Birmingham Phoenix|birmingham phoenix;phoenix
            the-hundred|London Spirit|london spirit;spirit
            the-hundred|Manchester Originals|manchester originals;originals
            the-hundred|Northern Superchargers|northern superchargers;superchargers
            the-hundred|Oval Invincibles|oval invincibles;invincibles
            the-hundred|Southern Brave|southern brave;brave
            the-hundred|Trent Rockets|trent rockets;rockets
            the-hundred|Welsh Fire|welsh fire;fire
        """.trimIndent(),
        """
            ucl|AEK Athens|aek athens
            ucl|AS Roma|as roma
            ucl|Arsenal|arsenal
            ucl|Aston Villa|aston villa
            ucl|Atlético Madrid|atletico madrid;atletico
            ucl|Barcelona|barcelona
            ucl|Bayern Munich|bayern munich;bayern
            ucl|Bodo/Glimt|bodo glimt
            ucl|Borussia Dortmund|borussia dortmund;dortmund
            ucl|Club Brugge|club brugge
            ucl|Como|como
            ucl|FC Porto|fc porto
            ucl|Fenerbahce|fenerbahce
            ucl|Feyenoord Rotterdam|feyenoord rotterdam;feyenoord
            ucl|Galatasaray|galatasaray
            ucl|Internazionale|internazionale;inter milan
            ucl|LASK Linz|lask linz
            ucl|Lens|lens
            ucl|Lille|lille
            ucl|Liverpool|liverpool
            ucl|Manchester City|manchester city;man city
            ucl|Manchester United|manchester united;man utd
            ucl|Napoli|napoli
            ucl|PSV Eindhoven|psv eindhoven
            ucl|Paris Saint-Germain|paris saint germain
            ucl|RB Leipzig|rb leipzig
            ucl|Real Betis|real betis;betis
            ucl|Real Madrid|real madrid
            ucl|Sabah FK|sabah fk;sabah
            ucl|Shakhtar Donetsk|shakhtar donetsk;shakhtar
            ucl|Slavia Prague|slavia prague
            ucl|Slovan Bratislava|slovan bratislava;s bratislava
            ucl|Sporting CP|sporting cp
            ucl|VfB Stuttgart|vfb stuttgart;stuttgart
            ucl|Viking FK|viking fk
            ucl|Villarreal|villarreal
        """.trimIndent(),
        """
            uecl|AGF|agf
            uecl|AS Monaco|as monaco;monaco
            uecl|Ajax Amsterdam|ajax amsterdam;ajax
            uecl|Atalanta|atalanta
            uecl|Borac Banja Luka|borac banja luka;borac
            uecl|Braga|braga
            uecl|Brighton & Hove Albion|brighton and hove albion;brighton
            uecl|CSKA Sofia|cska sofia
            uecl|Egnatia|egnatia
            uecl|F.C. København|f c kobenhavn;kobenhavn
            uecl|FC Lugano|fc lugano
            uecl|FC Midtjylland|fc midtjylland;midtjylland
            uecl|FC Nordsjælland|fc nordsjaelland;nordsjaelland
            uecl|FC Thun|fc thun
            uecl|FC Twente|fc twente
            uecl|Getafe|getafe
            uecl|Hajduk Split|hajduk split
            uecl|Heart of Midlothian|heart of midlothian;hearts
            uecl|Iberia 1999|iberia 1999
            uecl|Inter D'Escaldes|inter d escaldes
            uecl|Jablonec|jablonec
            uecl|KAA Gent|kaa gent
            uecl|Kairat Almaty|kairat almaty
            uecl|Kauno Zalgiris|kauno zalgiris
            uecl|KuPS Kuopio|kups kuopio
            uecl|Lincoln Red Imps|lincoln red imps;red imps
            uecl|Mjällby AIF|mjallby aif;mjallby
            uecl|Pafos|pafos
            uecl|Panathinaikos|panathinaikos
            uecl|Red Star Belgrade|red star belgrade;red star
            uecl|Riga FC|riga fc
            uecl|SC Freiburg|sc freiburg;freiburg
            uecl|SK Brann|sk brann
            uecl|Sint-Truidense|sint truidense
            uecl|Trabzonspor|trabzonspor
            uecl|Universitatea Craiova|universitatea craiova;craiova
        """.trimIndent(),
        """
            uel|AC Milan|ac milan;milan
            uel|AFC Bournemouth|afc bournemouth;bournemouth
            uel|AZ Alkmaar|az alkmaar
            uel|Anderlecht|anderlecht
            uel|Ararat-Armenia|ararat armenia
            uel|Bayer Leverkusen|bayer leverkusen;leverkusen
            uel|Benfica|benfica
            uel|Besiktas|besiktas
            uel|Celta Vigo|celta vigo
            uel|Celtic|celtic
            uel|Crystal Palace|crystal palace;c palace
            uel|Dinamo Zagreb|dinamo zagreb
            uel|Ferencvaros|ferencvaros
            uel|Hapoel Be'er|hapoel be er
            uel|Jagiellonia Bialystok|jagiellonia bialystok;jagiellonia
            uel|Juventus|juventus
            uel|Lech Poznan|lech poznan
            uel|Levski Sofia|levski sofia
            uel|Lillestrom|lillestrom
            uel|Lyon|lyon
            uel|Marseille|marseille
            uel|NEC Nijmegen|nec nijmegen
            uel|NK Celje|nk celje
            uel|OFI Crete|ofi crete
            uel|Olympiacos|olympiacos
            uel|Omonia Nicosia|omonia nicosia;omonia
            uel|RB Salzburg|rb salzburg
            uel|Real Sociedad|real sociedad
            uel|SK Sturm Graz|sk sturm graz;sturm graz
            uel|Sparta Prague|sparta prague;sparta
            uel|Stade Rennais|stade rennais;rennes
            uel|Sunderland|sunderland
            uel|TSG Hoffenheim|tsg hoffenheim;hoffenheim
            uel|Torreense|torreense
            uel|Union St.-Gilloise|union st gilloise;union sg
            uel|Viktoria Plzen|viktoria plzen
        """.trimIndent(),
        """
            urc|Benetton Treviso|benetton treviso
            urc|Bulls|bulls
            urc|Cardiff Blues|cardiff blues
            urc|Connacht|connacht
            urc|Dragons|dragons
            urc|Edinburgh|edinburgh
            urc|Glasgow Warriors|glasgow warriors
            urc|Leinster|leinster
            urc|Lions|lions
            urc|Munster|munster
            urc|Ospreys|ospreys
            urc|Scarlets|scarlets
            urc|Sharks|sharks
            urc|Stormers|stormers
            urc|Ulster|ulster
            urc|Zebre|zebre
        """.trimIndent(),
        """
            uwcl|Arsenal|arsenal
            uwcl|Austria Vienna|austria vienna;vienna
            uwcl|BK Häcken|bk hacken
            uwcl|Barcelona|barcelona
            uwcl|Bayern Munich|bayern munich;bayern
            uwcl|Benfica|benfica
            uwcl|Chelsea|chelsea
            uwcl|HB Køge|hb koge
            uwcl|Internazionale|internazionale;inter milan
            uwcl|Juventus|juventus
            uwcl|Manchester City|manchester city;man city
            uwcl|OH Leuven|oh leuven;oud heverlee leuven
            uwcl|OL Lyonnes|ol lyonnes;lyonnes
            uwcl|Paris FC|paris fc
            uwcl|Paris Saint-Germain|paris saint germain
            uwcl|Real Madrid|real madrid
            uwcl|Roma|roma
            uwcl|Servette|servette
        """.trimIndent(),
        """
            vnl|Argentina|argentina
            vnl|Brazil|brazil
            vnl|Bulgaria|bulgaria
            vnl|Canada|canada
            vnl|China|china
            vnl|Cuba|cuba
            vnl|France|france
            vnl|Germany|germany
            vnl|Iran|iran
            vnl|Italy|italy
            vnl|Japan|japan
            vnl|Netherlands|netherlands
            vnl|Poland|poland
            vnl|Serbia|serbia
            vnl|Slovenia|slovenia
            vnl|Turkey|turkey;turkiye
            vnl|USA|usa;united states
        """.trimIndent(),
        """
            wbbl|Adelaide Strikers Women|adelaide strikers women;strikers
            wbbl|Brisbane Heat Women|brisbane heat women;heat
            wbbl|Hobart Hurricanes Women|hobart hurricanes women;hurricanes
            wbbl|Melbourne Renegades Women|melbourne renegades women;renegades
            wbbl|Melbourne Stars Women|melbourne stars women;stars
            wbbl|Perth Scorchers Women|perth scorchers women;scorchers
            wbbl|Sydney Sixers Women|sydney sixers women;sixers
            wbbl|Sydney Thunder Women|sydney thunder women;thunder
        """.trimIndent(),
        """
            wbc|Australia|australia
            wbc|BEIJING|beijing
            wbc|Brazil|brazil
            wbc|Canada|canada
            wbc|Chinese Taipei|chinese taipei
            wbc|Colombia|colombia
            wbc|Cuba|cuba
            wbc|Czechia|czechia
            wbc|Dominican Republic|dominican republic
            wbc|Great Britain|great britain
            wbc|Israel|israel
            wbc|Italy|italy
            wbc|Japan|japan
            wbc|Korea|korea
            wbc|Mexico|mexico
            wbc|Netherlands|netherlands
            wbc|Nicaragua|nicaragua
            wbc|Panama|panama
            wbc|Puerto Rico|puerto rico
            wbc|TBD|tbd
            wbc|United States|united states
            wbc|Venezuela|venezuela
            wbc|null|null
        """.trimIndent(),
        """
            wnba|Atlanta Dream|atlanta dream;dream;atlanta
            wnba|Chicago Sky|chicago sky;chicago
            wnba|Dallas Wings|dallas wings;wings;dallas
            wnba|Golden State Valkyries|golden state valkyries;valkyries;golden state
            wnba|Indiana Fever|indiana fever;fever;indiana
            wnba|Las Vegas Aces|las vegas aces;aces;las vegas
            wnba|Los Angeles Sparks|los angeles sparks;sparks;los angeles
            wnba|Minnesota Lynx|minnesota lynx;lynx;minnesota
            wnba|New York Liberty|new york liberty;liberty;new york
            wnba|Phoenix Mercury|phoenix mercury;mercury;phoenix
            wnba|Portland Fire|portland fire;fire;portland
            wnba|Seattle Storm|seattle storm;storm;seattle
            wnba|Toronto Tempo|toronto tempo;tempo;toronto
            wnba|Washington Mystics|washington mystics;mystics;washington
        """.trimIndent(),
        """
            wsl|Arsenal|arsenal
            wsl|Aston Villa|aston villa
            wsl|Birmingham City|birmingham city;birmingham
            wsl|Brighton & Hove Albion|brighton and hove albion;brighton
            wsl|Charlton Athletic|charlton athletic;charlton
            wsl|Chelsea|chelsea
            wsl|Crystal Palace|crystal palace;c palace
            wsl|Everton|everton
            wsl|Liverpool|liverpool
            wsl|London City Lionesses|london city lionesses;london city
            wsl|Manchester City|manchester city;man city
            wsl|Manchester United|manchester united;man utd
            wsl|Tottenham Hotspur|tottenham hotspur;spurs
            wsl|West Ham United|west ham united;west ham
        """.trimIndent(),
    )
}
