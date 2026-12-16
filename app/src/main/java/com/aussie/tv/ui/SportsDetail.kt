package com.aussie.tv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aussie.tv.R
import com.aussie.tv.data.Spoiler
import com.aussie.tv.data.SportsAnalyst
import com.aussie.tv.data.SportsFeed
import kotlinx.coroutines.delay
import java.util.Locale

/** Team crest, name, record and last-five strip. */
@Composable
fun TeamBadge(team: SportsFeed.Team, end: Boolean, modifier: Modifier = Modifier) {
    val tint = teamTint(team.color)
    Column(
        modifier,
        horizontalAlignment = if (end) Alignment.End else Alignment.Start,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!end) {
                Crest(team.name, team.logo, tint, 52.dp)
                Spacer(Modifier.width(10.dp))
            }
            Column(horizontalAlignment = if (end) Alignment.End else Alignment.Start) {
                Txt(
                    team.name.uppercase(Locale.US),
                    cond(22.sp, MaterialTheme.colorScheme.onSurface, 0.8.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                team.record?.takeIf { it.isNotBlank() }?.let {
                    Txt(it, cond(13.sp, MaterialTheme.colorScheme.muted, 1.4.sp), maxLines = 1)
                }
            }
            if (end) {
                Spacer(Modifier.width(10.dp))
                Crest(team.name, team.logo, tint, 52.dp)
            }
        }
        Spacer(Modifier.height(4.dp))
        FormStrip(team.form)
    }
}

/** Last five results, newest last, as W/D/L blocks. */
@Composable
fun FormStrip(form: List<String>, modifier: Modifier = Modifier) {
    if (form.isEmpty()) return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        form.take(5).forEach { letter ->
            val color = when (letter.uppercase(Locale.US)) {
                "W" -> MaterialTheme.colorScheme.secondary
                "D" -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.error
            }
            Box(
                Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(Radii.xs))
                    .background(color.copy(alpha = 0.24f))
                    .border(1.dp, color.copy(alpha = 0.75f), RoundedCornerShape(Radii.xs)),
                contentAlignment = Alignment.Center,
            ) {
                Txt(letter.uppercase(Locale.US), cond(13.sp, color, 0.sp), maxLines = 1)
            }
        }
    }
}

/** Teams, score or kick-off, venue and broadcaster: the top of the league page. */
@Composable
fun MatchSpotlight(
    match: SportsFeed.Match,
    modifier: Modifier = Modifier,
    homeRank: SportsFeed.Standing? = null,
    awayRank: SportsFeed.Standing? = null,
) {
    val homeTint = teamTint(match.home.color)
    val awayTint = teamTint(match.away.color, MaterialTheme.colorScheme.onSurfaceVariant)
    Column(
        modifier
            .fillMaxWidth()
            .background(Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.surfaceContainer)), RoundedCornerShape(Radii.lg))
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Txt(
                when {
                    match.live -> stringResource(R.string.sports_live_now)
                    match.finished -> stringResource(R.string.sports_last_match)
                    else -> stringResource(R.string.sports_next_match)
                },
                cond(14.sp, if (match.live) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary, 2.4.sp),
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            val edge = standingEdge(homeRank, awayRank)
            if (edge != null) {
                Txt(edge.uppercase(Locale.US), cond(11.sp, MaterialTheme.colorScheme.muted, 1.4.sp), maxLines = 1)
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TeamBadge(match.home, end = false, modifier = Modifier.weight(1f))
            Column(
                Modifier.width(170.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (match.live || match.finished) {
                    val spoiler = LocalSpoilerFree.current
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Txt(Spoiler.mask(match.home.score?.toString() ?: "-", spoiler) ?: "-", digits(44.sp, homeTint, 0.5.sp), maxLines = 1)
                        Txt("  -  ", digits(28.sp, MaterialTheme.colorScheme.muted, 0.sp), maxLines = 1)
                        Txt(Spoiler.mask(match.away.score?.toString() ?: "-", spoiler) ?: "-", digits(44.sp, awayTint, 0.5.sp), maxLines = 1)
                    }
                } else {
                    Txt(sportTime(match.start), digits(40.sp, MaterialTheme.colorScheme.onSurface, 1.sp), maxLines = 1)
                }
                Txt(
                    when {
                        match.live -> match.clock.ifBlank { match.detail }.ifBlank {
                            stringResource(R.string.sports_live_title)
                        }.uppercase(Locale.US)
                        match.finished -> stringResource(R.string.sports_full_time)
                        else -> sportDay(match.start)
                    },
                    cond(15.sp, if (match.live) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.muted, 1.6.sp),
                    maxLines = 1,
                )
                val odds = match.odds
                if (odds?.line != null || odds?.overUnder != null) {
                    Spacer(Modifier.height(4.dp))
                    Txt(
                        listOfNotNull(odds.line, odds.overUnder?.let { stringResource(R.string.sports_over_under, it) }).joinToString("  "),
                        cond(11.sp, MaterialTheme.colorScheme.primary, 1.2.sp),
                        maxLines = 1,
                    )
                }
            }
            TeamBadge(match.away, end = true, modifier = Modifier.weight(1f))
        }
        val meta = listOfNotNull(match.venue, match.broadcast).joinToString("  -  ")
        if (meta.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Txt(meta.uppercase(Locale.US), cond(14.sp, MaterialTheme.colorScheme.muted, 1.6.sp), maxLines = 1)
        }
        match.headline?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(6.dp))
            Txt(it, body(15.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 2)
        }
    }
}

@Composable
private fun standingEdge(home: SportsFeed.Standing?, away: SportsFeed.Standing?): String? {
    if (home == null || away == null) return null
    val gap = home.points?.toIntOrNull()?.let { hp -> away.points?.toIntOrNull()?.let { kotlin.math.abs(hp - it) } }
    val head = stringResource(R.string.sports_rank_versus, home.rank, away.rank)
    return if (gap != null) head + stringResource(R.string.sports_pts_gap, gap) else head
}

/** One analyst point: a short label and a sentence. */
@Composable
fun InsightLine(insight: SportsAnalyst.Insight) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Box(Modifier.width(150.dp)) {
            Txt(insight.title.uppercase(Locale.US), cond(14.sp, MaterialTheme.colorScheme.primary, 1.8.sp), maxLines = 2)
        }
        Txt(insight.body, body(15.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 3)
    }
    Hairline()
}

/** Prominent analyst verdict + confidence, the "desk call" card. */
@Composable
fun VerdictCard(match: SportsFeed.Match, board: SportsFeed.Board, modifier: Modifier = Modifier) {
    val verdict = SportsAnalyst.verdict(board) ?: return
    val homeChance = SportsAnalyst.implied(match.odds?.homeMoney) ?: SportsAnalyst.implied(match.odds?.awayMoney)?.let { 100 - it }
    val awayChance = SportsAnalyst.implied(match.odds?.awayMoney) ?: homeChance?.let { 100 - it }
    // Many leagues send no form of a team's own: fall back to its last games in
    // the head-to-head runs, exactly as the analyst text does (M45).
    val homeForm = SportsAnalyst.formPoints(match.home.form.ifEmpty { SportsAnalyst.formFromRuns(match, match.home.name) })
    val awayForm = SportsAnalyst.formPoints(match.away.form.ifEmpty { SportsAnalyst.formFromRuns(match, match.away.name) })
    Column(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.40f), RoundedCornerShape(Radii.lg))
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), RoundedCornerShape(Radii.lg))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(3.dp).height(14.dp).background(MaterialTheme.colorScheme.primary))
            Spacer(Modifier.width(8.dp))
            Txt(stringResource(R.string.sports_analyst_desk), cond(16.sp, MaterialTheme.colorScheme.onSurface, 3.sp), maxLines = 1)
            Spacer(Modifier.weight(1f))
            match.odds?.provider?.takeIf { it.isNotBlank() }?.let {
                Txt(it.uppercase(Locale.US), cond(10.sp, MaterialTheme.colorScheme.muted, 1.4.sp), maxLines = 1)
            }
        }
        Spacer(Modifier.height(6.dp))
        Txt(verdict, body(16.sp, MaterialTheme.colorScheme.onSurface), maxLines = 4)
        if (homeChance != null && awayChance != null) {
            Spacer(Modifier.height(8.dp))
            OddsBar(match.home.abbr, homeChance, match.away.abbr, awayChance, teamTint(match.home.color), teamTint(match.away.color, MaterialTheme.colorScheme.onSurfaceVariant))
        }
        val form = formLabel(match.home.abbr, homeForm, match.away.abbr, awayForm)
        val hr = standingRank(board, match.home.name)
        val ar = standingRank(board, match.away.name)
        val table = rankLabel(match.home.abbr, hr, match.away.abbr, ar)
        val line = match.odds?.line ?: match.odds?.overUnder?.let { stringResource(R.string.sports_over_under, it) }
        val market = line ?: if (homeChance != null) {
            stringResource(R.string.sports_market_split, homeChance, awayChance ?: (100 - homeChance))
        } else null
        val formKey = stringResource(R.string.sports_form)
        val tableKey = stringResource(R.string.sports_table)
        val marketKey = stringResource(R.string.sports_market)
        val stats = buildList {
            if (form != null) add(formKey to form)
            if (table != null) add(tableKey to table)
            if (market != null) add(marketKey to market)
        }
        if (stats.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                stats.forEach { (label, value) -> KeyStat(label, value, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun OddsBar(home: String, homePct: Int, away: String, awayPct: Int, homeColor: Color, awayColor: Color) {
    val total = (homePct + awayPct).coerceAtLeast(1)
    val homeWeight = (homePct.toFloat() / total).coerceIn(0.01f, 0.99f)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Txt("$home $homePct%", cond(12.sp, homeColor, 1.2.sp), maxLines = 1)
            Spacer(Modifier.weight(1f))
            Txt(stringResource(R.string.sports_market_implied), cond(10.sp, MaterialTheme.colorScheme.muted, 1.4.sp), maxLines = 1)
            Spacer(Modifier.weight(1f))
            Txt("$awayPct% $away", cond(12.sp, awayColor, 1.2.sp), maxLines = 1)
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(Radii.xs))) {
            Box(Modifier.weight(homeWeight).height(8.dp).background(homeColor))
            Box(Modifier.weight(1f - homeWeight).height(8.dp).background(awayColor.copy(alpha = awayColor.alpha * 0.7f)))
        }
    }
}

@Composable
private fun KeyStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(Radii.md))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Txt(label, cond(10.sp, MaterialTheme.colorScheme.muted, 1.6.sp), maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Txt(value, cond(14.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 2)
    }
}

@Composable
private fun formLabel(home: String, hp: Int?, away: String, ap: Int?): String? = when {
    hp != null && ap != null -> stringResource(R.string.sports_form_pair, home, hp, away, ap)
    hp != null -> stringResource(R.string.sports_form_single, home, hp)
    ap != null -> stringResource(R.string.sports_form_single, away, ap)
    else -> null
}

@Composable
private fun rankLabel(home: String, hr: Int?, away: String, ar: Int?): String? = when {
    hr != null && ar != null -> stringResource(R.string.sports_rank_pair, home, hr, away, ar)
    hr != null -> stringResource(R.string.sports_rank_single, home, hr)
    ar != null -> stringResource(R.string.sports_rank_single, away, ar)
    else -> null
}

private fun standingRank(board: SportsFeed.Board, team: String): Int? {
    // Both names need a real word: an empty set is "contained" in every row, so a
    // short name used to take whatever team sits first in the table (H53).
    return board.standings.firstOrNull { row -> sameTeamName(row.team, team) }?.rank
}

/** Head-to-head recent meetings as a dedicated block. */
@Composable
fun H2HBlock(match: SportsFeed.Match, modifier: Modifier = Modifier) {
    val games = match.h2h.take(5)
    if (games.isEmpty()) return
    val homeWins = games.count { it.outcome == "W" }
    val awayWins = games.count { it.outcome == "L" }
    val draws = games.count { it.outcome == "D" }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Txt(match.home.abbr.uppercase(Locale.US), cond(14.sp, teamTint(match.home.color), 1.sp), maxLines = 1)
            Spacer(Modifier.width(8.dp))
            H2HCount(homeWins, MaterialTheme.colorScheme.secondary)
            Spacer(Modifier.width(6.dp))
            H2HCount(draws, MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(6.dp))
            H2HCount(awayWins, teamTint(match.away.color, MaterialTheme.colorScheme.onSurfaceVariant))
            Spacer(Modifier.width(8.dp))
            Txt(match.away.abbr.uppercase(Locale.US), cond(14.sp, teamTint(match.away.color, MaterialTheme.colorScheme.onSurfaceVariant), 1.sp), maxLines = 1)
            Spacer(Modifier.weight(1f))
            Txt(stringResource(R.string.sports_last_meetings_upper, games.size), cond(10.sp, MaterialTheme.colorScheme.muted, 1.4.sp), maxLines = 1)
        }
        Spacer(Modifier.height(6.dp))
        games.forEach { r ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                val c = when (r.outcome) { "W" -> MaterialTheme.colorScheme.secondary; "D" -> MaterialTheme.colorScheme.primary; "L" -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.muted }
                Box(Modifier.size(20.dp).clip(RoundedCornerShape(Radii.xs)).background(c.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
                    Txt(r.outcome.ifBlank { "-" }, cond(11.sp, c, 0.sp), maxLines = 1)
                }
                Spacer(Modifier.width(10.dp))
                Txt(Spoiler.mask(r.score, LocalSpoilerFree.current) ?: "-", digits(15.sp, MaterialTheme.colorScheme.onSurface, 0.5.sp), maxLines = 1)
                Spacer(Modifier.width(10.dp))
                r.opponent?.takeIf { it.isNotBlank() }?.let {
                    Txt(stringResource(R.string.sports_vs_opponent, it).uppercase(Locale.US), cond(12.sp, MaterialTheme.colorScheme.muted, 1.sp), maxLines = 1)
                }
                Spacer(Modifier.weight(1f))
                Txt(formatShortDate(r.date), cond(12.sp, MaterialTheme.colorScheme.muted, 1.sp), maxLines = 1)
            }
        }
    }
}

@Composable
private fun H2HCount(n: Int, color: Color) {
    Box(
        Modifier.size(28.dp).clip(RoundedCornerShape(Radii.xs)).background(color.copy(alpha = 0.18f)).border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(Radii.xs)),
        contentAlignment = Alignment.Center,
    ) { Txt("$n", digits(14.sp, color, 0.5.sp), maxLines = 1) }
}

private val SHORT_DATE_FMT = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)

private fun formatShortDate(epoch: Long): String {
    if (epoch <= 0L) return ""
    return java.time.Instant.ofEpochMilli(epoch)
        .atZone(java.time.ZoneId.systemDefault())
        .format(SHORT_DATE_FMT)
        .uppercase(Locale.US)
}

/** Freshness/source line for a board. */
@Composable
fun DataFreshness(updated: Long, modifier: Modifier = Modifier) {
    // A page left open keeps a clock, so "just now" grows up on screen (M45).
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(updated) {
        now = System.currentTimeMillis()
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    val ageMin = ((now - updated) / 60_000L).coerceAtLeast(0)
    val label = when {
        updated <= 0L -> stringResource(R.string.sports_no_live_data)
        ageMin < 1 -> stringResource(R.string.sports_updated_just_now)
        ageMin == 1L -> stringResource(R.string.sports_updated_one_min)
        ageMin < 60 -> stringResource(R.string.sports_updated_min, ageMin.toInt())
        else -> stringResource(R.string.sports_updated_hours, (ageMin / 60).toInt())
    }
    Txt(
        stringResource(R.string.sports_espn_feed, label),
        cond(10.sp, MaterialTheme.colorScheme.muted, 1.6.sp),
        maxLines = 1,
        modifier = modifier,
    )
}

/** Team-vs-team stat comparison bars (boxscore). */
@Composable
fun TeamStatsBars(match: SportsFeed.Match, modifier: Modifier = Modifier) {
    val stats = match.stats.take(8)
    if (stats.isEmpty()) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Txt(match.home.abbr.uppercase(Locale.US), cond(12.sp, teamTint(match.home.color), 1.2.sp), maxLines = 1)
            Spacer(Modifier.weight(1f))
            Txt(stringResource(R.string.sports_team_stats), cond(10.sp, MaterialTheme.colorScheme.muted, 1.6.sp), maxLines = 1)
            Spacer(Modifier.weight(1f))
            Txt(match.away.abbr.uppercase(Locale.US), cond(12.sp, teamTint(match.away.color, MaterialTheme.colorScheme.onSurfaceVariant), 1.2.sp), maxLines = 1)
        }
        stats.forEach { stat ->
            val hv = stat.homeValue ?: stat.home.filter { it.isDigit() || it == '.' || it == '-' }.toDoubleOrNull()
            val av = stat.awayValue ?: stat.away.filter { it.isDigit() || it == '.' || it == '-' }.toDoubleOrNull()
            val total = ((hv ?: 0.0) + (av ?: 0.0)).takeIf { it > 0.0 }
            val hw = if (total != null && hv != null) (hv / total).toFloat().coerceIn(0.08f, 0.92f) else 0.5f
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Txt(stat.home.ifBlank { "-" }, digits(14.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp), maxLines = 1, modifier = Modifier.width(54.dp))
                    val awayTint = teamTint(match.away.color, MaterialTheme.colorScheme.onSurfaceVariant)
                    Box(Modifier.weight(1f).height(7.dp).clip(RoundedCornerShape(Radii.xs)).background(MaterialTheme.colorScheme.outlineVariant)) {
                        Row(Modifier.fillMaxWidth()) {
                            Box(Modifier.weight(hw).height(7.dp).background(teamTint(match.home.color)))
                            Box(Modifier.weight(1f - hw).height(7.dp).background(awayTint.copy(alpha = awayTint.alpha * 0.75f)))
                        }
                    }
                    Txt(stat.away.ifBlank { "-" }, digits(14.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp), maxLines = 1, modifier = Modifier.width(54.dp), align = androidx.compose.ui.text.style.TextAlign.End)
                }
                Spacer(Modifier.height(3.dp))
                Txt(stat.label.uppercase(Locale.US), cond(9.sp, MaterialTheme.colorScheme.muted, 1.2.sp), maxLines = 1, modifier = Modifier.fillMaxWidth(), align = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

/** Win probability bar from predictor/winprobability feed. */
@Composable
fun WinProbabilityBar(match: SportsFeed.Match, modifier: Modifier = Modifier) {
    val p = match.predictor ?: return
    val home = p.homePct
    val away = p.awayPct
    val draw = p.drawPct
    val total = (home + away + draw).takeIf { it > 0 } ?: return
    Column(modifier.fillMaxWidth()) {
        Txt(stringResource(R.string.sports_win_probability), cond(10.sp, MaterialTheme.colorScheme.muted, 1.6.sp), maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(Radii.pill))) {
            Box(Modifier.weight((home / total).toFloat().coerceAtLeast(0.01f)).height(10.dp).background(teamTint(match.home.color)))
            if (draw > 0.5) Box(Modifier.weight((draw / total).toFloat().coerceAtLeast(0.01f)).height(10.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)))
            Box(Modifier.weight((away / total).toFloat().coerceAtLeast(0.01f)).height(10.dp).background(teamTint(match.away.color, MaterialTheme.colorScheme.onSurfaceVariant)))
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth()) {
            Txt("${match.home.abbr} ${home.toInt()}%", cond(12.sp, teamTint(match.home.color), 1.sp), maxLines = 1)
            Spacer(Modifier.weight(1f))
            if (draw > 0.5) {
                Txt(stringResource(R.string.sports_draw_percent, draw.toInt()), cond(11.sp, MaterialTheme.colorScheme.primary, 1.sp), maxLines = 1)
                Spacer(Modifier.weight(1f))
            }
            Txt("${away.toInt()}% ${match.away.abbr}", cond(12.sp, teamTint(match.away.color, MaterialTheme.colorScheme.onSurfaceVariant), 1.sp), maxLines = 1)
        }
    }
}

/** Key moments / scoring plays. */
@Composable
fun KeyMoments(plays: List<SportsFeed.PlayEvent>, modifier: Modifier = Modifier) {
    if (plays.isEmpty()) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        plays.take(8).forEach { play ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                val time = listOfNotNull(play.period.takeIf { it.isNotBlank() }, play.clock.takeIf { it.isNotBlank() }).joinToString(" ")
                Txt(time.ifBlank { "-" }, cond(12.sp, MaterialTheme.colorScheme.primary, 1.sp), maxLines = 1, modifier = Modifier.width(72.dp))
                play.team?.takeIf { it.isNotBlank() }?.let {
                    Txt(it.uppercase(Locale.US), cond(12.sp, MaterialTheme.colorScheme.onSurface, 1.sp), maxLines = 1, modifier = Modifier.width(52.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Txt(play.text, body(14.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 2, modifier = Modifier.weight(1f))
                // Home first, as every other score on the page reads (H55).
                val rawScore = listOfNotNull(play.homeScore, play.awayScore).takeIf { it.size == 2 }?.joinToString("-")
                val score = Spoiler.mask(rawScore, LocalSpoilerFree.current)
                if (score != null) {
                    Spacer(Modifier.width(6.dp))
                    Txt(score, digits(13.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp), maxLines = 1)
                }
            }
            Hairline()
        }
    }
}

/** Game info: attendance, officials, weather. */
@Composable
fun GameInfoBlock(info: SportsFeed.GameInfo, modifier: Modifier = Modifier) {
    val attendance = stringResource(R.string.sports_attendance)
    val officials = stringResource(R.string.sports_officials)
    val weather = stringResource(R.string.sports_weather_label)
    val rows = buildList {
        info.attendance?.let { add(attendance to it) }
        if (info.officials.isNotEmpty()) add(officials to info.officials.joinToString(", "))
        info.weather?.let { add(weather to it) }
    }
    if (rows.isEmpty()) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { (label, value) ->
            Row(Modifier.fillMaxWidth()) {
                Txt(label, cond(11.sp, MaterialTheme.colorScheme.muted, 1.6.sp), maxLines = 1, modifier = Modifier.width(120.dp))
                Txt(value, body(14.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 2, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** Lineups / rosters (starters first) when the feed provides them. */
@Composable
fun LineupsBlock(match: SportsFeed.Match, modifier: Modifier = Modifier) {
    val lineups = match.lineups.filter { it.players.isNotEmpty() }
    if (lineups.isEmpty()) return
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        lineups.take(2).forEach { lineup ->
            // The colour follows the club, not the order the feed lists the lineups in (M45).
            val isHome = sameTeamName(lineup.team, match.home.name)
            val tint = if (isHome) teamTint(match.home.color) else teamTint(match.away.color, MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Txt(lineup.team.uppercase(Locale.US), cond(13.sp, tint, 1.2.sp), maxLines = 1)
                    lineup.formation?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.width(8.dp))
                        Txt(it, cond(11.sp, MaterialTheme.colorScheme.muted, 1.sp), maxLines = 1)
                    }
                }
                Spacer(Modifier.height(8.dp))
                val starters = lineup.players.filter { it.starter }
                val shown = (if (starters.isNotEmpty()) starters else lineup.players).take(11)
                shown.forEach { p ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Txt(p.position?.uppercase(Locale.US) ?: "-", cond(10.sp, MaterialTheme.colorScheme.muted, 1.sp), maxLines = 1, modifier = Modifier.width(34.dp))
                        Txt(p.name.uppercase(Locale.US), cond(12.sp, MaterialTheme.colorScheme.onSurfaceVariant, 0.4.sp), maxLines = 1)
                    }
                }
            }
        }
    }
}

/** Generic shot/location chart. Renders only when coordinate data exists. */
@Composable
fun ShotChart(match: SportsFeed.Match, modifier: Modifier = Modifier) {
    val shots = match.shots
    if (shots.isEmpty()) return
    val homeColor = teamTint(match.home.color)
    val awayColor = teamTint(match.away.color, MaterialTheme.colorScheme.onSurfaceVariant)
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LegendDot(homeColor, stringResource(R.string.sports_shots_legend, match.home.abbr))
            Spacer(Modifier.width(14.dp))
            LegendDot(awayColor, stringResource(R.string.sports_shots_legend, match.away.abbr))
            Spacer(Modifier.weight(1f))
            Txt(stringResource(R.string.sports_events_count, shots.size), cond(10.sp, MaterialTheme.colorScheme.muted, 1.4.sp), maxLines = 1)
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(180.dp)
                .clip(RoundedCornerShape(Radii.md))
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.45f))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(Radii.md))
        ) {
            // Read once here: a Canvas body is a DrawScope, not a composable.
            val line = MaterialTheme.colorScheme.outline
            Canvas(Modifier.fillMaxWidth().height(180.dp).padding(10.dp)) {
                val w = size.width
                val h = size.height
                drawRect(line, style = Stroke(1.5f))
                drawLine(line, Offset(w / 2f, 0f), Offset(w / 2f, h), 1.5f)
                drawCircle(line, radius = h * 0.18f, center = Offset(w / 2f, h / 2f), style = Stroke(1.5f))
                // goal/hoop hints
                drawRect(line, topLeft = Offset(0f, h * 0.3f), size = androidx.compose.ui.geometry.Size(w * 0.08f, h * 0.4f), style = Stroke(1f))
                drawRect(line, topLeft = Offset(w * 0.92f, h * 0.3f), size = androidx.compose.ui.geometry.Size(w * 0.08f, h * 0.4f), style = Stroke(1f))

                val minX = shots.minOf { it.x }
                val maxX = shots.maxOf { it.x }
                val minY = shots.minOf { it.y }
                val maxY = shots.maxOf { it.y }
                val dx = (maxX - minX).takeIf { it > 0.001 } ?: 1.0
                val dy = (maxY - minY).takeIf { it > 0.001 } ?: 1.0
                // The margin can never exceed the canvas: coerceIn throws when its
                // maximum is below its minimum, which a very narrow canvas hit (H55).
                val pad = 6f.coerceAtMost(minOf(w, h) / 2f)
                // One scale for both axes, centred, so the field keeps its shape
                // instead of stretching to fill the box (H55).
                val scale = minOf((w - 2 * pad) / dx, (h - 2 * pad) / dy).toFloat()
                val originX = ((w - dx * scale) / 2f).toFloat()
                val originY = ((h - dy * scale) / 2f).toFloat()
                fun px(x: Double): Float = (((x - minX) * scale).toFloat() + originX).coerceIn(pad, (w - pad).coerceAtLeast(pad))
                fun py(y: Double): Float = (((y - minY) * scale).toFloat() + originY).coerceIn(pad, (h - pad).coerceAtLeast(pad))
                shots.forEach { s ->
                    val c = if (s.home) homeColor else awayColor
                    val center = Offset(px(s.x), py(s.y))
                    if (s.made) {
                        drawCircle(c, radius = 7f, center = center)
                    } else {
                        drawCircle(c.copy(alpha = 0.85f), radius = 7f, center = center, style = Stroke(2f))
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        Txt(label, cond(10.sp, MaterialTheme.colorScheme.muted, 1.2.sp), maxLines = 1)
    }
}

/** League table: soccer shows draws and points, other sports drop the draws column. */
@Composable
fun StandingsTable(
    rows: List<SportsFeed.Standing>,
    modifier: Modifier = Modifier,
    highlight: Set<String> = emptySet(),
) {
    val withDraws = rows.any { !it.draws.isNullOrBlank() }
    // Column keys stay stable English codes; only the header text is a resource.
    val columns = buildList {
        add("P"); add("W")
        if (withDraws) add("D")
        add("L"); add("+/-"); add("PTS")
    }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(36.dp)) { Txt(stringResource(R.string.sports_col_rank), cond(13.sp, MaterialTheme.colorScheme.muted, 1.5.sp), maxLines = 1) }
            Box(Modifier.weight(1f)) { Txt(stringResource(R.string.sports_col_team), cond(13.sp, MaterialTheme.colorScheme.muted, 1.5.sp), maxLines = 1) }
            columns.forEach { key ->
                Box(Modifier.width(statWidth(key)), contentAlignment = Alignment.CenterEnd) {
                    Txt(
                        stringResource(statHeader(key)),
                        cond(13.sp, if (key == "PTS") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.muted, 1.5.sp),
                        maxLines = 1,
                    )
                }
            }
        }
        Hairline(color = MaterialTheme.colorScheme.outline)
        rows.forEach { row ->
            val mine = row.team in highlight
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .background(if (mine) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f) else Color.Transparent),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(36.dp)) {
                    Txt(row.rank.toString(), digits(15.sp, MaterialTheme.colorScheme.primary, 0.5.sp), maxLines = 1)
                }
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Crest(row.team, row.logo, MaterialTheme.colorScheme.onSurface, 22.dp)
                    Spacer(Modifier.width(8.dp))
                    Txt(
                        row.team.uppercase(Locale.US),
                        cond(16.sp, MaterialTheme.colorScheme.onSurface, 0.8.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val values = buildList {
                    add(row.played); add(row.wins)
                    if (withDraws) add(row.draws)
                    add(row.losses); add(row.diff); add(row.points)
                }
                values.forEachIndexed { index, value ->
                    val label = columns[index]
                    Box(Modifier.width(statWidth(label)), contentAlignment = Alignment.CenterEnd) {
                        Txt(
                            value ?: "-",
                            digits(
                                16.sp,
                                when (label) {
                                    "PTS" -> MaterialTheme.colorScheme.onSurface
                                    "P", "+/-" -> MaterialTheme.colorScheme.muted
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                0.5.sp,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }
            Hairline()
        }
    }
}

private fun statWidth(label: String): Dp = when (label) {
    "+/-", "PTS" -> 58.dp
    else -> 42.dp
}

/** Header text for a standings column key. */
private fun statHeader(key: String): Int = when (key) {
    "P" -> R.string.sports_col_played
    "W" -> R.string.sports_col_won
    "D" -> R.string.sports_col_drawn
    "L" -> R.string.sports_col_lost
    "+/-" -> R.string.sports_col_diff
    else -> R.string.sports_col_points
}

/** Leaders for the featured match: who to watch and what they do. */
@Composable
fun PlayersStrip(players: List<SportsFeed.Player>, modifier: Modifier = Modifier, columns: Int = 3) {
    val cols = columns.coerceAtLeast(1)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        players.take(6).chunked(cols).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { player ->
                    Row(
                        Modifier
                            .weight(1f)
                            .height(68.dp)
                            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.34f), RoundedCornerShape(Radii.md))
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RemoteImage(player.headshot, player.name, Modifier.size(44.dp).clip(CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Txt(player.name.uppercase(Locale.US), cond(15.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 1)
                            Txt(
                                listOfNotNull(player.team, player.position).joinToString("  -  ").uppercase(Locale.US),
                                cond(12.sp, MaterialTheme.colorScheme.muted, 1.2.sp),
                                maxLines = 1,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Txt(player.stat, digits(20.sp, MaterialTheme.colorScheme.primary, 0.5.sp), maxLines = 1)
                            Txt(player.statLabel.uppercase(Locale.US), cond(11.sp, MaterialTheme.colorScheme.muted, 1.2.sp), maxLines = 1)
                        }
                    }
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
fun InjuryLine(injury: SportsFeed.Injury) {
    Row(
        Modifier.fillMaxWidth().height(34.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyph.Injury, 14.dp, MaterialTheme.colorScheme.error)
        Spacer(Modifier.width(8.dp))
        Txt(injury.player.uppercase(Locale.US), cond(15.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 1)
        Spacer(Modifier.width(8.dp))
        Txt(
            listOfNotNull(injury.team, injury.note).joinToString("  -  "),
            body(13.sp, MaterialTheme.colorScheme.muted),
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Txt(injury.status.uppercase(Locale.US), cond(13.sp, MaterialTheme.colorScheme.error, 1.4.sp), maxLines = 1)
    }
    Hairline()
}

/** Plain, bordered note for a feed that is missing or still loading. */
@Composable
fun FeedNote(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(Radii.md))
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.32f), RoundedCornerShape(Radii.md))
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Txt(text, body(16.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 3)
    }
}
