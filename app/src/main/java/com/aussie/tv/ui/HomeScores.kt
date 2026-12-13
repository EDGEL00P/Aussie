package com.aussie.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aussie.tv.data.Channel
import com.aussie.tv.data.SportsEngine
import com.aussie.tv.data.SportsFeed
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * One scorebug, shared by the Home row and the Sports hub. It comes from the
 * ESPN scoreboard, or from the guide when ESPN carries no score for that
 * league. The card never invents a number: no score, no match minute.
 */
data class HomeScoreCard(
    val key: String,
    val league: String,
    val home: String,
    /** Null for a programme that is not a two-sided match (a Test day, a race, a round). */
    val away: String?,
    val homeScore: String?,
    val awayScore: String?,
    val state: State,
    val clock: String,
    val phase: String,
    val channel: Channel?,
    val channelCount: Int,
    val start: Long,
    val stop: Long?,
    /** Crest and team colour from the feed; null when only the guide knows the match. */
    val homeLogo: String? = null,
    val awayLogo: String? = null,
    val homeColor: Int? = null,
    val awayColor: Int? = null,
    val leagueKey: String? = null,
    val sportKey: String? = null,
    /** Second line for a programme card, e.g. "Day 2, Session 3". */
    val subtitle: String? = null,
    /** Short team codes for the scorebug, e.g. "RIC". */
    val homeAbbr: String = teamAbbr(home),
    val awayAbbr: String? = away?.let(::teamAbbr),
    /** Every playlist channel carrying the match. */
    val channelIds: List<String> = listOfNotNull(channel?.id),
    /** The playlist is still arriving, so "no channel" would be a guess. */
    val channelPending: Boolean = false,
) {
    enum class State { LIVE, SOON, DONE }

    val isMatch: Boolean get() = away != null
}

/** Live first, then what is next, then what finished. */
fun homeScoreCards(
    fixtures: List<SportsFeed.Fixture>,
    events: List<SportsEngine.Event>,
    now: Long = System.currentTimeMillis(),
    limit: Int = 12,
    channels: List<Channel> = emptyList(),
    channelsLoading: Boolean = false,
): List<HomeScoreCard> {
    val taken = HashSet<String>()
    val out = ArrayList<HomeScoreCard>(fixtures.size + events.size)
    // Tokenising every playlist name is the expensive half of a name match:
    // with 4,000+ channels it must happen once per call, not once per fixture.
    var tokenised: List<Pair<Channel, Set<String>>>? = null
    fun channelNamed(home: String, away: String): Channel? {
        if (channels.isEmpty()) return null
        val homeTokens = nameTokens(home)
        val awayTokens = nameTokens(away)
        if (homeTokens.isEmpty() || awayTokens.isEmpty()) return null
        val pool = tokenised ?: channels.mapNotNull { ch ->
            val set = nameTokens(ch.name).toHashSet()
            if (set.isEmpty()) null else ch to set
        }.also { tokenised = it }
        return pool.firstOrNull { (_, hay) ->
            homeTokens.all { it in hay } && awayTokens.all { it in hay }
        }?.first
    }
    for (fixture in fixtures.distinctBy { "${it.league.key}:${it.match.id}" }) {
        val match = fixture.match
        if (!inWindow(match, now)) continue
        // Same league first, so "Liverpool" in a Europa listing never borrows a league score.
        // Every step needs both clubs, so a channel is never borrowed on a guess.
        val guide = events.firstOrNull {
            guideKey(it) !in taken && it.info.leagueKey == fixture.league.key && sameFixture(match, it)
        } ?: events.firstOrNull {
            guideKey(it) !in taken && it.info.leagueKey == null && sameFixture(match, it)
        } ?: events.firstOrNull {
            // The guide guessed the wrong competition, but named both clubs.
            guideKey(it) !in taken && sameFixture(match, it)
        }
        if (guide != null) taken += guideKey(guide)
        val named = if (guide == null) channelNamed(match.home.name, match.away.name) else null
        out += fixtureCard(fixture, guide, named, now)
    }
    for (event in events) {
        if (guideKey(event) in taken) continue
        // A programme that already ended is not news, and has no result to show.
        if (event.program.stop <= now) continue
        out += guideCard(event, now)
    }
    return out
        .map { if (channelsLoading) it.copy(channelPending = true) else it }
        .sortedWith(compareBy<HomeScoreCard> { it.state.ordinal }.thenBy { it.start })
        .distinctBy { it.key }
        .take(limit)
}

private val WEEKDAY = DateTimeFormatter.ofPattern("EEE", Locale.US)
private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

/** A scoreboard can hold a whole season. Keep yesterday, today and the next four days. */
private fun inWindow(match: SportsFeed.Match, now: Long): Boolean =
    match.state == "in" ||
        match.start in (now - 18 * 3_600_000L)..(now + 96 * 3_600_000L)

internal fun fixtureCard(
    fixture: SportsFeed.Fixture,
    guide: SportsEngine.Event?,
    now: Long,
): HomeScoreCard = fixtureCard(fixture, guide, null, now)

internal fun fixtureCard(
    fixture: SportsFeed.Fixture,
    guide: SportsEngine.Event?,
    fallback: Channel?,
    now: Long,
): HomeScoreCard {
    val match = fixture.match
    val state = when (match.state) {
        "in" -> HomeScoreCard.State.LIVE
        "post" -> HomeScoreCard.State.DONE
        else -> HomeScoreCard.State.SOON
    }
    val detail = match.detail.trim()
    val clock = match.clock.trim()
    val channel = guide?.channel ?: fallback
    return HomeScoreCard(
        key = "match:${fixture.league.key}:${match.id}",
        league = fixture.league.short,
        home = match.home.name,
        away = match.away.name,
        // A match that has not started has no score to show.
        homeScore = if (state == HomeScoreCard.State.SOON) null else match.home.score?.toString(),
        awayScore = if (state == HomeScoreCard.State.SOON) null else match.away.score?.toString(),
        state = state,
        clock = when (state) {
            HomeScoreCard.State.LIVE -> clock.ifBlank { detail.ifBlank { "LIVE" } }
            HomeScoreCard.State.DONE -> "FT"
            HomeScoreCard.State.SOON -> sportTime(match.start)
        },
        phase = when (state) {
            HomeScoreCard.State.LIVE ->
                if (detail.isBlank() || detail.equals(clock, true)) "LIVE"
                else detail.uppercase(Locale.US).take(18)
            HomeScoreCard.State.DONE -> "FULL TIME"
            HomeScoreCard.State.SOON -> sportDay(match.start, now)
        },
        channel = channel,
        channelCount = guide?.channelCount ?: if (fallback != null) 1 else 0,
        start = match.start,
        stop = guide?.program?.stop,
        homeLogo = match.home.logo,
        awayLogo = match.away.logo,
        homeColor = match.home.color?.toIntOrNull(16),
        awayColor = match.away.color?.toIntOrNull(16),
        leagueKey = fixture.league.key,
        sportKey = fixture.league.sportKey,
        homeAbbr = match.home.abbr.ifBlank { teamAbbr(match.home.name) },
        awayAbbr = match.away.abbr.ifBlank { teamAbbr(match.away.name) },
        channelIds = guide?.channels?.map { it.id } ?: listOfNotNull(fallback?.id),
    )
}

/**
 * A guide fixture ESPN does not carry: teams and the programme times, no
 * score. The guide only knows when the broadcast started, not the match clock,
 * so a live card shows when the broadcast ends instead of a made-up minute.
 */
private fun guideCard(event: SportsEngine.Event, now: Long): HomeScoreCard {
    val program = event.program
    val teams = fixtureTeams(event.headline) ?: fixtureTeams(program.subTitle)
    val live = event.info.live && now >= program.start
    val leagueShort = SportsEngine.league(event.info.leagueKey)?.short
    val title = cleanTitle(program.title, leagueShort).ifBlank { event.headline }
    val subtitle = when {
        teams != null -> null
        program.subTitle.isNotBlank() && !title.contains(program.subTitle.trim(), true) -> program.subTitle.trim()
        else -> event.info.competition?.takeIf { !title.contains(it, true) }
    }
    return HomeScoreCard(
        key = guideKey(event),
        league = leagueShort ?: event.info.label,
        home = teams?.first ?: title,
        away = teams?.second,
        homeScore = null,
        awayScore = null,
        state = if (live) HomeScoreCard.State.LIVE else HomeScoreCard.State.SOON,
        clock = if (live) "ON AIR" else sportTime(program.start),
        phase = if (live) "UNTIL ${sportTime(program.stop)}" else sportDay(program.start, now),
        channel = event.channel,
        channelCount = event.channelCount,
        start = program.start,
        stop = program.stop,
        leagueKey = event.info.leagueKey,
        sportKey = event.info.sportKey,
        subtitle = subtitle?.take(48),
        channelIds = event.channels.map { it.id },
    )
}

private val VS_SPLIT = Regex("\\s+(?:vs\\.?|v\\.?)\\s+", RegexOption.IGNORE_CASE)
private val CLEAN_PREFIX = Regex("^(live|en vivo|replay)\\s*[:\\-]\\s*", RegexOption.IGNORE_CASE)
private val CLEAN_SUFFIX = Regex("\\s*\\((r|live|hd)\\)\\s*$", RegexOption.IGNORE_CASE)

/** "Richmond v Carlton" from a guide title or sub-title, or null when none is named. */
private fun fixtureTeams(headline: String): Pair<String, String>? {
    if (headline.isBlank()) return null
    val parts = headline.split(VS_SPLIT)
    if (parts.size != 2) return null
    // "UCL: Viking" keeps only the team after a competition prefix.
    val home = parts[0].substringAfterLast(':').trim().trim('-', '\u2013', '\u2014').trim()
    val away = parts[1].substringBefore(" - ").substringBefore(" \u2013 ").substringBefore(" \u2014 ").substringBefore(" | ").trim().trim(':', '-', '\u2013', '\u2014').trim()
    if (home.length !in 2..30 || away.length !in 2..30) return null
    return home to away
}

/** Drops "LIVE:", "(R)" and a repeated league tag from a guide title. */
private fun cleanTitle(raw: String, leagueShort: String?): String {
    var text = raw.trim()
    text = text.replace(CLEAN_PREFIX, "")
    text = text.replace(CLEAN_SUFFIX, "")
    if (leagueShort != null && text.startsWith(leagueShort, ignoreCase = true)) {
        val rest = text.substring(leagueShort.length).trimStart()
        if (rest.startsWith(':') || rest.startsWith('-')) {
            text = rest.substring(1).trimStart()
        }
    }
    return text.trim()
}

private fun guideKey(event: SportsEngine.Event): String =
    "${event.channel.id}|${event.program.start}"

/**
 * The same fixture on a channel and in the feed: one card, score plus channel.
 * Both clubs and kick-off must agree, or the card would name a channel that
 * shows something else.
 */
internal fun sameFixture(match: SportsFeed.Match, event: SportsEngine.Event): Boolean =
    SportsEngine.sameBroadcast(match.home.name, match.away.name, match.start, event)

/**
 * Last-resort channel match: a playlist channel whose name names both clubs.
 * Used when no guide programme matched (event-slot channels, missing EPG rows).
 * Both clubs are required, so a channel is never guessed.
 */
private val NAME_STOP = setOf("fc", "afc", "cf", "sc", "ac", "ss", "ssc", "cd", "ud", "rc", "rcd", "ca", "the", "de", "do", "da")
private val NAME_ALIASES = mapOf(
    "man" to listOf("manchester"),
    "utd" to listOf("united"),
    "nottm" to listOf("nottingham"),
    "nott" to listOf("nottingham"),
    "wba" to listOf("west", "bromwich", "albion"),
    "wolves" to listOf("wolverhampton"),
    "spurs" to listOf("tottenham"),
    "juve" to listOf("juventus"),
    "barca" to listOf("barcelona"),
    "atleti" to listOf("atletico"),
    "psg" to listOf("paris", "saint", "germain"),
    "bvb" to listOf("borussia", "dortmund"),
    "ny" to listOf("new", "york"),
    "st" to listOf("saint"),
)

private fun nameTokens(raw: String): List<String> {
    val out = ArrayList<String>(6)
    val sb = StringBuilder(16)
    fun flush() {
        if (sb.isEmpty()) return
        val token = sb.toString()
        sb.setLength(0)
        val expanded = NAME_ALIASES[token]
        if (expanded != null) {
            for (part in expanded) if (part.length > 1 && part !in NAME_STOP) out.add(part)
        } else if (token.length > 1 && token !in NAME_STOP) {
            out.add(token)
        }
    }
    for (i in 0 until raw.length) {
        val r = raw[i]
        val c = if (r in 'A'..'Z') (r.code + 32).toChar() else r
        if ((c in 'a'..'z') || (c in '0'..'9')) sb.append(c) else flush()
    }
    flush()
    return out
}

/** "TODAY", "TOMORROW", "YESTERDAY" or the weekday. */
fun sportDay(start: Long, now: Long = System.currentTimeMillis()): String {
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when (day) {
        today -> "TODAY"
        today.plusDays(1) -> "TOMORROW"
        today.minusDays(1) -> "YESTERDAY"
        else -> day.format(WEEKDAY).uppercase(Locale.US)
    }
}

fun sportTime(start: Long): String =
    Instant.ofEpochMilli(start).atZone(ZoneId.systemDefault()).format(TIME)

/**
 * Broadcast scorebug: league strip, both sides with their score, and the period
 * or clock from the ESPN feed. A guide fixture lends it a channel to play.
 */
@Composable
fun ScoreBug(
    card: HomeScoreCard,
    now: Long,
    modifier: Modifier = Modifier,
    height: Dp = 170.dp,
    onClick: () -> Unit,
) {
    val live = card.state == HomeScoreCard.State.LIVE
    val done = card.state == HomeScoreCard.State.DONE
    val homeTint = readable(card.homeColor?.let { argb(it) } ?: MaterialTheme.colorScheme.onSurface)
    val awayTint = readable(card.awayColor?.let { argb(it) } ?: MaterialTheme.colorScheme.onSurfaceVariant)
    val progress = liveProgress(card, now)

    Focusable(
        modifier = modifier.height(height),
        shape = RoundedCornerShape(Radii.lg),
        baseBorder = Color.White.copy(alpha = 0.08f),
        focusBorder = Color.White.copy(alpha = 0.92f),
        scaleTo = 1.04f,
        onClick = onClick,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.surfaceContainer))),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .background(
                        when {
                            live -> MaterialTheme.colorScheme.primary
                            done -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                            else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.58f)
                        }
                    )
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LeagueLogo(card.leagueKey, card.league, 22.dp)
                Spacer(Modifier.width(8.dp))
                Txt(
                    card.league.uppercase(Locale.US),
                    cond(14.sp, if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.background, 1.8.sp),
                    maxLines = 1,
                )
                Spacer(Modifier.width(10.dp))
                when {
                    live -> {
                        IconLabel(Glyph.Sensors, "LIVE", cond(13.sp, MaterialTheme.colorScheme.background, 2.sp), MaterialTheme.colorScheme.background, iconSize = 12.dp)
                    }
                    done -> Txt("FULL TIME", cond(13.sp, MaterialTheme.colorScheme.onSurfaceVariant, 2.sp), maxLines = 1)
                    else -> Txt("UPCOMING", cond(13.sp, MaterialTheme.colorScheme.background.copy(alpha = 0.75f), 2.sp), maxLines = 1)
                }
                Spacer(Modifier.weight(1f))
                if (card.channelCount > 1) {
                    Txt(
                        "${card.channelCount} FEEDS",
                        cond(13.sp, if (done) MaterialTheme.colorScheme.muted else MaterialTheme.colorScheme.background.copy(alpha = 0.7f), 2.sp),
                        maxLines = 1,
                    )
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (card.isMatch) {
                    // Matches wear the broadcast scorebug; full names sit underneath it.
                    // Two lines: a full matchup ("Columbus Blue Jackets v Montreal
                    // Canadiens") does not fit on one at a readable size.
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        BroadcastBug(card, BugSize.Card, fill = true)
                        Txt(
                            "${card.home} v ${card.away}".uppercase(Locale.US),
                            cond(13.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.sp),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    run {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SportIcon(card.sportKey, 34.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Txt(
                                    card.home.uppercase(Locale.US),
                                    cond(19.sp, MaterialTheme.colorScheme.onSurface, 1.sp),
                                    maxLines = 2,
                                )
                                card.subtitle?.let {
                                    Txt(it, body(13.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Txt(
                        card.clock,
                        digits(if (card.clock.length > 5) 20.sp else 26.sp, if (live) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, 0.5.sp),
                        maxLines = 1,
                    )
                    Txt(
                        card.phase,
                        cond(13.sp, if (live) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.muted, 1.6.sp),
                        maxLines = 1,
                    )
                }
                }
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .height(2.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant),
            ) {
                if (progress > 0f) {
                    Box(Modifier.fillMaxWidth(progress).height(2.dp).background(MaterialTheme.colorScheme.primary))
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val channel = card.channel
                if (channel != null) {
                    GlyphIcon(Glyph.Play, 12.dp, if (done) MaterialTheme.colorScheme.muted else MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(7.dp))
                }
                // A match that has not started leads with its kick-off, in full: in the
                // score strip it was squeezed to "TODAY 06:...".
                if (card.isMatch && !live && card.clock.isNotBlank()) {
                    Txt(card.clock, digits(15.sp, if (done) MaterialTheme.colorScheme.muted else MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 1)
                    if (card.phase.isNotBlank()) {
                        Spacer(Modifier.width(6.dp))
                        Txt(card.phase.take(9), cond(13.sp, if (done) MaterialTheme.colorScheme.muted else MaterialTheme.colorScheme.primary, 1.4.sp), maxLines = 1)
                    }
                    Spacer(Modifier.width(12.dp))
                }
                Txt(
                    channel?.name?.uppercase(Locale.US)
                        // Shorter beside a kick-off time, so it is never cut to "NOT ON YOUR CHAN...".
                        ?: when {
                            card.channelPending -> "FINDING CHANNEL..."
                            card.isMatch && !live && card.clock.isNotBlank() -> "NO CHANNEL"
                            else -> "NOT ON YOUR CHANNELS"
                        },
                    cond(13.sp, if (channel != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.muted.copy(alpha = 0.7f), 1.4.sp),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                )
            }
        }
    }
}

/** Share of the broadcast that has aired, or 0 when the card is not live. */
fun liveProgress(card: HomeScoreCard, now: Long): Float {
    val stop = card.stop ?: return 0f
    if (card.state != HomeScoreCard.State.LIVE || stop <= card.start) return 0f
    return ((now - card.start).toFloat() / (stop - card.start)).coerceIn(0.02f, 1f)
}

/**
 * Crest, name, score. The crest carries the club, so the score is the only
 * other place colour appears.
 */
@Composable
fun TeamLine(
    name: String,
    score: String?,
    logo: String?,
    tint: Color,
    crest: Dp = 28.dp,
    nameSize: Int = 17,
    scoreSize: Int = 22,
    sportKey: String? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Crest(name, logo, tint, crest, sportKey)
        Txt(
            name.uppercase(Locale.US),
            cond(nameSize.sp, MaterialTheme.colorScheme.onSurface, 1.sp),
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (score != null) {
            Txt(score, digits(scoreSize.sp, tint, 0.5.sp), maxLines = 1)
        }
    }
}
