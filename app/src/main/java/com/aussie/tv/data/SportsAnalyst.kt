package com.aussie.tv.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Turns the numbers in a [SportsFeed.Board] into a short analyst readout.
 *
 * Nothing here is guessed: every line names the data it uses, and a line is
 * left out when its data is missing. The verdict weighs recent form, the table
 * and the betting market, in that order, the way a preview desk does.
 */
object SportsAnalyst {

    data class Insight(val title: String, val body: String)

    /** A form line as points: win 3, draw 1, loss 0. Null when unknown. */
    fun formPoints(form: List<String>): Int? {
        if (form.isEmpty()) return null
        return form.take(5).sumOf { letter ->
            when (letter.uppercase(Locale.US)) {
                "W" -> 3
                "D" -> 1
                else -> 0
            }
        }
    }

    /** American moneyline to a win chance in percent. */
    fun implied(money: Int?): Int? {
        if (money == null || money == 0) return null
        val chance = if (money > 0) 100.0 / (money + 100.0) else -money / (-money + 100.0)
        return (chance * 100).toInt().coerceIn(1, 99)
    }

    fun insights(board: SportsFeed.Board): List<Insight> {
        val match = board.featured ?: return emptyList()
        val out = ArrayList<Insight>()

        // 1. Recent form and the table.
        val homeForm = match.home.form.ifEmpty { formFromRuns(match, match.home.name) }
        val awayForm = match.away.form.ifEmpty { formFromRuns(match, match.away.name) }
        if (homeForm.isNotEmpty() || awayForm.isNotEmpty()) {
            val homePoints = formPoints(homeForm)
            val awayPoints = formPoints(awayForm)
            out.add(
                Insight(
                    "RECENT FORM",
                    buildString {
                        append(match.home.name).append(' ').append(strip(homeForm))
                        if (homePoints != null) append(" (").append(homePoints).append("/15)")
                        append("  -  ")
                        append(match.away.name).append(' ').append(strip(awayForm))
                        if (awayPoints != null) append(" (").append(awayPoints).append("/15)")
                    },
                ),
            )
        }

        val homeRow = standing(board, match.home.name)
        val awayRow = standing(board, match.away.name)
        if (homeRow != null || awayRow != null) {
            out.add(
                Insight(
                    "TABLE",
                    buildString {
                        if (homeRow != null) {
                            append(match.home.name).append(' ').append(ordinal(homeRow.rank))
                            homeRow.points?.let { append(" - ").append(it).append(" PTS") }
                            homeRow.diff?.let { append(" - ").append(it) }
                        }
                        if (awayRow != null) {
                            if (isNotEmpty()) append("  -  ")
                            append(match.away.name).append(' ').append(ordinal(awayRow.rank))
                            awayRow.points?.let { append(" - ").append(it).append(" PTS") }
                            awayRow.diff?.let { append(" - ").append(it) }
                        }
                    },
                ),
            )
        }

        // 2. Head to head.
        if (match.h2h.isNotEmpty()) {
            val homeWins = match.h2h.count { it.outcome == "W" }
            val awayWins = match.h2h.count { it.outcome == "L" }
            val draws = match.h2h.count { it.outcome == "D" }
            out.add(
                Insight(
                    "HEAD TO HEAD",
                    "Last ${match.h2h.size}: ${match.home.name} $homeWins, " +
                        "${match.away.name} $awayWins, draws $draws. " +
                        match.h2h.take(3).joinToString("  -  ") { result(it) },
                ),
            )
        }

        // 3. Team news.
        if (match.injuries.isNotEmpty()) {
            out.add(
                Insight(
                    "TEAM NEWS",
                    match.injuries.take(4).joinToString("  -  ") {
                        "${it.player} (${it.team}) ${it.status}"
                    },
                ),
            )
        }

        // 4. The market.
        val odds = match.odds
        val homeChance = implied(odds?.homeMoney) ?: implied(odds?.awayMoney)?.let { 100 - it }
        val awayChance = implied(odds?.awayMoney) ?: homeChance?.let { 100 - it }
        if (odds != null && (homeChance != null || odds.line != null || odds.overUnder != null)) {
            val parts = buildList {
                odds.line?.let { add("Line: $it") }
                odds.overUnder?.let { add("Total: $it") }
                if (homeChance != null && awayChance != null) {
                    add("${match.home.name} $homeChance%")
                    add("${match.away.name} $awayChance%")
                }
                if (odds.provider.isNotBlank()) add(odds.provider)
            }
            if (parts.isNotEmpty()) out.add(Insight("MARKET", parts.joinToString("  -  ")))
        }

        verdict(board)?.let { out.add(Insight("VERDICT", it)) }
        return out
    }

    private val NO_DRAW_LEAGUES = setOf(
        "nba", "nba-g", "wnba", "ncaa-basketball", "nbl", "euroleague", "eurobasket", "fiba-world-cup",
        "mlb", "npb", "kbo", "wbc", "nhl", "iihf",
        "ufc", "pfl", "bellator", "world-boxing",
        "atp", "wta", "wimbledon", "us-open", "australian-open", "french-open",
        "super-netball", "vnl",
    )

    /**
     * The call. Form and table set the base, home advantage adds a little and
     * the market, when present, confirms or pushes back. Confidence is reported
     * only when comparative data exists.
     */
    fun verdict(board: SportsFeed.Board): String? {
        val match = board.featured ?: return null
        val homeForm = formPoints(match.home.form.ifEmpty { formFromRuns(match, match.home.name) })
        val awayForm = formPoints(match.away.form.ifEmpty { formFromRuns(match, match.away.name) })
        val homeRow = standing(board, match.home.name)
        val awayRow = standing(board, match.away.name)
        val homeChance = implied(match.odds?.homeMoney) ?: implied(match.odds?.awayMoney)?.let { 100 - it }
        val hasFormPair = homeForm != null && awayForm != null
        val hasTablePair = homeRow != null && awayRow != null
        if (!hasFormPair && !hasTablePair && homeChance == null) return null

        var edge = 0.0
        val basis = ArrayList<String>()
        if (hasFormPair) {
            edge += (homeForm!! - awayForm!!) * 0.8
            basis.add("form ${homeForm}-${awayForm}")
        }
        if (hasTablePair) {
            edge += (awayRow!!.rank - homeRow!!.rank).coerceIn(-6, 6) * 0.6
            basis.add("table ${homeRow.rank} v ${awayRow.rank}")
        }
        edge += if (match.home.home) 2.0 else 0.0
        if (homeChance != null) {
            edge += (homeChance - 50) / 8.0
            basis.add("market $homeChance% home")
        }

        val canDraw = board.leagueKey !in NO_DRAW_LEAGUES
        val pick = when {
            edge >= 2.0 -> match.home.name
            edge <= -2.0 -> match.away.name
            canDraw -> "Draw"
            edge >= 0.0 -> match.home.name
            else -> match.away.name
        }
        val confidence = when {
            abs(edge) >= 6.0 -> "high"
            abs(edge) >= 3.0 -> "medium"
            else -> "low"
        }
        val detail = if (basis.isEmpty()) "limited data" else basis.joinToString(", ")
        return "$pick - $confidence confidence ($detail). " +
            "Form and standings lead. Market odds are a cross-check, not a prediction."
    }

    private fun standing(board: SportsFeed.Board, team: String): SportsFeed.Standing? {
        board.standings.firstOrNull { it.team.equals(team, ignoreCase = true) }?.let { return it }
        val wanted = tokens(team)
        if (wanted.isEmpty()) return null
        board.standings.firstOrNull { tokens(it.team) == wanted }?.let { return it }
        return board.standings.firstOrNull { row ->
            val have = tokens(row.team)
            have.isNotEmpty() && (have.containsAll(wanted) || wanted.containsAll(have))
        }
    }

    private val NON_ALNUM = Regex("[^a-z0-9]+")

    private fun tokens(text: String): Set<String> = text.lowercase(Locale.US)
        .split(NON_ALNUM)
        .filter { it.length > 2 && it !in STOP }
        .toSet()

    private val STOP = setOf("the", "and", "fc", "club", "sc", "afc", "cf")

    /** A team's last results from the head-to-head runs, for leagues that send no form of their own. */
    fun formFromRuns(match: SportsFeed.Match, team: String): List<String> =
        match.form.firstOrNull { it.team.equals(team, true) }
            ?.results?.map { it.outcome }.orEmpty()

    private fun strip(form: List<String>): String =
        if (form.isEmpty()) "no form" else form.take(5).joinToString(" ")

    private fun result(item: SportsFeed.Result): String {
        val date = if (item.date > 0L) SimpleDateFormat("d MMM", Locale.US).format(Date(item.date)) else ""
        val outcome = when (item.outcome) {
            "W" -> "W"
            "D" -> "D"
            "L" -> "L"
            else -> "-"
        }
        return listOf(outcome, date, item.score).filter { it.isNotBlank() }.joinToString(" ")
    }

    private fun ordinal(value: Int): String {
        val suffix = when {
            value % 100 in 11..13 -> "th"
            value % 10 == 1 -> "st"
            value % 10 == 2 -> "nd"
            value % 10 == 3 -> "rd"
            else -> "th"
        }
        return "$value$suffix"
    }
}
