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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import com.aussie.tv.R
import com.aussie.tv.data.Channel
import com.aussie.tv.data.ChannelHygiene
import com.aussie.tv.data.SearchText
import com.aussie.tv.data.SportTeams
import com.aussie.tv.data.SportsEngine
import com.aussie.tv.data.SportsFeed
import com.aussie.tv.data.SportsNetworks
import com.aussie.tv.data.hhmm
import java.lang.ref.WeakReference
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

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

internal class IndexedChannel(
    val channel: Channel,
    val tokens: Set<String>,
    val upper: Set<String>,
)

/** Per-playlist channel indexes built once and reused across Home, Sports, and live scorebugs. */
internal class ChannelMatchIndex(channels: List<Channel>) {
    val byToken: Map<String, List<IndexedChannel>> = run {
        val postings = HashMap<String, MutableList<IndexedChannel>>(channels.size * 2)
        for (ch in channels) {
            val toks = SportsEngine.clubTokens(ch.name)
            if (toks.isEmpty()) continue
            val tokSet = toks.toHashSet()
            // Track uppercase words separately so short team codes (ASU, LAL, BOS) match only when capitalized.
            val uppers = UPPER_CODE_RE.findAll(ch.name).map { it.value.lowercase(Locale.US) }.toHashSet()
            val entry = IndexedChannel(ch, tokSet, uppers)
            for (t in tokSet) {
                if (t.length >= 2) postings.getOrPut(t) { ArrayList() }.add(entry)
            }
            for (u in uppers) {
                if (u.length >= 3 && u !in tokSet) postings.getOrPut(u) { ArrayList() }.add(entry)
            }
        }
        postings
    }

    val networkIndex: SportsNetworks.Index by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        SportsNetworks.Index(channels)
    }
}

private class ChannelIndexSlot(
    val ref: WeakReference<List<Channel>>,
    val index: ChannelMatchIndex,
)

// Two-slot identity cache so iptv.channels (Home + ProvideLiveBugs) and sportsChannels (SportsScreen)
// stay warm simultaneously without thrashing, while WeakReference lets cleared playlists GC cleanly.
private val channelMatchLock = Any()
private var channelSlot0: ChannelIndexSlot? = null
private var channelSlot1: ChannelIndexSlot? = null

internal fun channelMatchIndexFor(channels: List<Channel>): ChannelMatchIndex = synchronized(channelMatchLock) {
    if (channelSlot0?.ref?.get() == null) channelSlot0 = null
    if (channelSlot1?.ref?.get() == null) channelSlot1 = null
    channelSlot0?.takeIf { it.ref.get() === channels }?.let { return it.index }
    channelSlot1?.takeIf { it.ref.get() === channels }?.let { hit ->
        channelSlot1 = channelSlot0
        channelSlot0 = hit
        return hit.index
    }
    val fresh = ChannelMatchIndex(channels)
    channelSlot1 = channelSlot0
    channelSlot0 = ChannelIndexSlot(WeakReference(channels), fresh)
    fresh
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
    if (channels.isEmpty()) {
        synchronized(channelMatchLock) {
            if (channelSlot0?.ref?.get() == null) channelSlot0 = null
            if (channelSlot1?.ref?.get() == null) channelSlot1 = null
        }
    }
    val taken = HashSet<String>()
    val dedupFixtures = fixtures
        .distinctBy { "${it.league.key}:${it.match.id}" }
        .filter { inWindow(it.match, now) }
    val out = ArrayList<HomeScoreCard>(dedupFixtures.size + events.size)
    var cachedIndex: ChannelMatchIndex? = null
    fun index(): ChannelMatchIndex = cachedIndex ?: channelMatchIndexFor(channels).also { cachedIndex = it }

    fun channelsNamed(fixture: SportsFeed.Fixture): List<Channel> {
        if (channels.isEmpty()) return emptyList()
        val match = fixture.match
        val leagueKey = fixture.league.key
        val postings = index().byToken

        fun seedKeys(team: SportsFeed.Team): Set<String> {
            val outKeys = HashSet<String>()
            SportsEngine.clubTokens(team.name).forEach { if (it.length >= 2) outKeys.add(it) }
            SportTeams.aliasTokenSets(team.name, leagueKey).forEach { alias ->
                alias.forEach { if (it.length >= 2) outKeys.add(it) }
            }
            val abbr = team.abbr.trim().lowercase(Locale.US)
            if (abbr.length >= 3 && abbr !in ABBR_STOPWORDS) outKeys.add(abbr)
            return outKeys
        }

        val homeSeeds = seedKeys(match.home)
        val awaySeeds = seedKeys(match.away)
        if (homeSeeds.isEmpty() || awaySeeds.isEmpty()) return emptyList()

        val homeCands = homeSeeds.flatMapTo(HashSet()) { postings[it].orEmpty() }
        if (homeCands.isEmpty()) return emptyList()
        // Deduplicate IndexedChannel instances across posting hits without dropping distinct
        // channels that share an id before validation and quality ranking run.
        val bothCands = awaySeeds.asSequence()
            .flatMap { postings[it].orEmpty().asSequence() }
            .filter { it in homeCands }
            .distinct()
            .toList()
        if (bothCands.isEmpty()) return emptyList()

        val wantWomen = SportsEngine.isWomensLeague(leagueKey) ||
            SportsEngine.isWomensText(match.home.name) || SportsEngine.isWomensText(match.away.name)
        val wantYouth = SportsEngine.isYouthLeague(leagueKey) ||
            SportsEngine.isYouthText(match.home.name) || SportsEngine.isYouthText(match.away.name)

        fun teamMatchesChannel(team: SportsFeed.Team, entry: IndexedChannel): Boolean {
            if (SportsEngine.teamInTokenSet(team.name, entry.tokens, leagueKey)) return true
            val abbr = team.abbr.trim().lowercase(Locale.US)
            return abbr.length >= 3 && abbr !in ABBR_STOPWORDS && abbr in entry.upper
        }

        val matched = bothCands.mapNotNull { entry ->
            val name = entry.channel.name
            if (!titleDateFits(name, match.start)) return@mapNotNull null
            if (SportsEngine.isWomensText(name) != wantWomen) return@mapNotNull null
            if (SportsEngine.isYouthText(name) != wantYouth) return@mapNotNull null
            if (!SportTeams.couldPlayInLeague(name, leagueKey)) return@mapNotNull null
            if (!teamMatchesChannel(match.home, entry) || !teamMatchesChannel(match.away, entry)) return@mapNotNull null
            entry.channel
        }
        return orderDistinctQualityCopies(matched).distinctBy { it.id }
    }

    // Bind a generic guide listing (no teams in title/subtitle) via <desc> only when
    // exactly one fixture in that league matches it. Track matches per event instance
    // so duplicate channel ids never corrupt uniqueness and sibling 4K feeds merge cleanly.
    val descOnlyEvents = events.filter { it.info.teams == null && it.program.description.isNotBlank() }
    val uniqueDescMatches = HashMap<String, MutableList<SportsEngine.Event>>()
    if (descOnlyEvents.isNotEmpty() && dedupFixtures.isNotEmpty()) {
        for (ev in descOnlyEvents) {
            val descTokens = SportsEngine.clubTokens(ev.program.description.trim()).toHashSet()
            if (descTokens.isEmpty()) continue
            var soleFxKey: String? = null
            var ambiguous = false
            for (fx in dedupFixtures) {
                val leagueMatches = ev.info.leagueKey == fx.league.key ||
                    (ev.info.leagueKey == null && ev.info.sportKey == fx.league.sportKey)
                if (!leagueMatches) continue
                if (SportsEngine.matchesDescription(fx.match.home.name, fx.match.away.name, fx.match.start, ev, fx.league.key, descTokens)) {
                    val fxKey = "${fx.league.key}:${fx.match.id}"
                    if (soleFxKey == null) {
                        soleFxKey = fxKey
                    } else if (soleFxKey != fxKey) {
                        ambiguous = true
                        break
                    }
                }
            }
            if (!ambiguous && soleFxKey != null) {
                uniqueDescMatches.getOrPut(soleFxKey) { ArrayList() }.add(ev)
            }
        }
    }

    for (fixture in dedupFixtures) {
        val match = fixture.match
        val fxKey = "${fixture.league.key}:${match.id}"
        // Same league first, so "Liverpool" in a Europa listing never borrows a league score.
        // Every step needs both clubs (or tennis surnames), so a channel is never borrowed on a guess.
        val guide = events.firstOrNull {
            guideKey(it) !in taken && it.info.leagueKey == fixture.league.key && sameFixture(fixture, it)
        } ?: events.firstOrNull {
            guideKey(it) !in taken && it.info.leagueKey == null && sameFixture(fixture, it)
        } ?: events.firstOrNull {
            // The guide guessed a different competition in the same sport, but named both clubs.
            guideKey(it) !in taken &&
                (it.info.sportKey == null || it.info.sportKey == fixture.league.sportKey) &&
                sameFixture(fixture, it)
        }
        val descGuides = uniqueDescMatches[fxKey]
            ?.filter { guideKey(it) !in taken }
            .orEmpty()
        val matchedGuides = buildList {
            if (guide != null) add(guide)
            descGuides.forEach { ev -> if (ev !== guide) add(ev) }
        }
        matchedGuides.forEach { taken += guideKey(it) }

        val guideChannels = if (matchedGuides.isNotEmpty()) {
            orderDistinctQualityCopies(matchedGuides.flatMap { it.channels }).distinctBy { it.id }
        } else {
            emptyList()
        }
        // Pick the event owning the sharpest winning channel so stop-time metadata stays deterministic.
        val topGuideChannel = guideChannels.firstOrNull()
        val chosenGuide = topGuideChannel?.let { top ->
            matchedGuides.firstOrNull { ev -> ev.channels.any { it.id == top.id && it.name == top.name } }
        } ?: matchedGuides.firstOrNull()

        val fallbackChannels = if (chosenGuide == null) {
            channelsNamed(fixture).ifEmpty {
                // Finished matches are no longer on live broadcaster channels.
                if (match.state != "post" && channels.isNotEmpty() && match.broadcasts.isNotEmpty()) {
                    SportsNetworks.matchChannels(match.broadcasts, index().networkIndex, fixture.league.key, limit = 3)
                } else {
                    emptyList()
                }
            }
        } else {
            emptyList()
        }
        out += fixtureCard(fixture, chosenGuide, guideChannels.ifEmpty { fallbackChannels }, now)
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

private val UPPER_CODE_RE = Regex("\\b[A-Z]{3,5}\\b")
private val ABBR_STOPWORDS = setOf(
    "LIVE", "PPV", "VIP", "FHD", "UHD", "HDR", "RAW", "USA", "UK", "AUS", "CAN",
    "ESPN", "FOX", "CBS", "NBC", "ABC", "TNT", "TBS", "TSN", "SKY", "BBC", "ITV",
    "NBA", "NFL", "NHL", "MLB", "MLS", "EPL", "UCL", "NRL", "AFL", "UFC", "WWE", "CFL",
    "SAT", "SUN", "MON", "TUE", "WED", "THU", "FRI", "JAN", "FEB", "MAR", "APR", "MAY",
    "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC", "EST", "EDT", "CST", "CDT", "PST",
    "PDT", "GMT", "UTC", "BST", "AEST", "AEDT", "NEW", "THE", "FOR", "AND", "ALL", "PRO",
)

private val ISO_DATE_RE = Regex("\\b(20\\d{2})[-/](\\d{1,2})[-/](\\d{1,2})\\b")
// Exact month words only, so team/event names like "12 Marlins", "4 Augsburg", or "Octagon 1" never parse as dates.
private const val MONTH_WORDS =
    "january|jan|february|feb|march|mar|april|apr|may|june|jun|july|jul|august|aug|september|sept|sep|october|oct|november|nov|december|dec"
private val MONTH_DAY_RE = Regex(
    "\\b($MONTH_WORDS)\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?(?!(?:\\s*:|\\d))\\b",
    RegexOption.IGNORE_CASE,
)
private val DAY_MONTH_RE = Regex(
    "(?<!:)\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+($MONTH_WORDS)(?=\\.?\\s|\\.?$|[^A-Za-z])",
    RegexOption.IGNORE_CASE,
)
private val MONTHS_SHORT = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

/**
 * Stale event-slot date guard: if an event channel title carries an explicit date
 * ("Oct 12", "12 Oct", "2026-10-12"), require it to fall within ±1 calendar day of
 * [kickOff] so last week's stale provider title never matches today's game.
 */
internal fun titleDateFits(channelName: String, kickOff: Long): Boolean {
    if (kickOff <= 0L) return true
    val zone = ZoneId.systemDefault()
    val matchDate = Instant.ofEpochMilli(kickOff).atZone(zone).toLocalDate()
    val parsedGroups = ArrayList<List<LocalDate>>()

    for (m in ISO_DATE_RE.findAll(channelName)) {
        val y = m.groupValues[1].toIntOrNull() ?: continue
        val mo = m.groupValues[2].toIntOrNull() ?: continue
        val d = m.groupValues[3].toIntOrNull() ?: continue
        runCatching { LocalDate.of(y, mo, d) }.getOrNull()?.let { parsedGroups += listOf(it) }
    }

    // Collect day-month and month-day spans together and keep the earlier-starting span on overlap,
    // so "15 Jul 26" or "15 Jul 2nd Leg" parses as 15 Jul rather than Jul 26 / Jul 2.
    val mdSpans = ArrayList<Triple<IntRange, Int, Int>>()
    for (m in DAY_MONTH_RE.findAll(channelName)) {
        val day = m.groupValues[1].toIntOrNull() ?: continue
        val month = MONTHS_SHORT.indexOf(m.groupValues[2].lowercase(Locale.US).take(3)) + 1
        if (month in 1..12 && day in 1..31) mdSpans += Triple(m.range, month, day)
    }
    for (m in MONTH_DAY_RE.findAll(channelName)) {
        val month = MONTHS_SHORT.indexOf(m.groupValues[1].lowercase(Locale.US).take(3)) + 1
        val day = m.groupValues[2].toIntOrNull() ?: continue
        if (month in 1..12 && day in 1..31) mdSpans += Triple(m.range, month, day)
    }
    mdSpans.sortBy { it.first.first }
    var lastEnd = -1
    for ((range, month, day) in mdSpans) {
        if (range.first <= lastEnd) continue
        val candidates = listOf(matchDate.year - 1, matchDate.year, matchDate.year + 1).mapNotNull { y ->
            runCatching { LocalDate.of(y, month, day) }.getOrNull()
        }
        if (candidates.isNotEmpty()) {
            parsedGroups += candidates
            lastEnd = range.last
        }
    }

    if (parsedGroups.isEmpty()) return true
    return parsedGroups.any { candidates ->
        candidates.any { abs(ChronoUnit.DAYS.between(it, matchDate)) <= 1L }
    }
}

/** Group quality copies so the sharpest copy of each distinct channel leads deterministically. */
private fun orderDistinctQualityCopies(channels: List<Channel>): List<Channel> {
    if (channels.size <= 1) return channels
    val ranked = channels.sortedWith(
        compareByDescending<Channel> { SearchText.titleQuality(it.name).first }
            .thenBy { it.name.length }
            .thenBy { it.name.lowercase(Locale.US) }
            .thenBy { it.id },
    )
    val leaders = ArrayList<Channel>()
    val rest = ArrayList<Channel>()
    val seenCopy = HashSet<String>()
    for (ch in ranked) {
        val key = ChannelHygiene.clean(ch.name).lowercase(Locale.US)
        if (key.isEmpty() || seenCopy.add(key)) leaders.add(ch) else rest.add(ch)
    }
    return leaders + rest
}

private val WEEKDAY = DateTimeFormatter.ofPattern("EEE", Locale.US)

/** A scoreboard can hold a whole season. Keep yesterday, today and the next four days. */
private fun inWindow(match: SportsFeed.Match, now: Long): Boolean =
    match.state == "in" ||
        match.start in (now - 18 * 3_600_000L)..(now + 96 * 3_600_000L)

internal fun fixtureCard(
    fixture: SportsFeed.Fixture,
    guide: SportsEngine.Event?,
    orderedChannels: List<Channel>,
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
    val channel = orderedChannels.firstOrNull()
    val channelIds = orderedChannels.map { it.id }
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
        channelCount = channelIds.size,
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
        channelIds = channelIds,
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
 * Both clubs (or tennis surnames) and kick-off must agree, with cross-league
 * and women's/youth guards so a channel is never borrowed on a guess.
 */
internal fun sameFixture(fixture: SportsFeed.Fixture, event: SportsEngine.Event): Boolean {
    val match = fixture.match
    return if (fixture.league.sportKey == "tennis") {
        SportsEngine.sameTennisBroadcast(match.home.name, match.away.name, match.start, event)
    } else {
        SportsEngine.sameBroadcast(match.home.name, match.away.name, match.start, event, fixture.league.key)
    }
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

/** Formats a match time on the viewer's chosen 12- or 24-hour clock. */
fun sportTime(start: Long): String = hhmm(start)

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
    val progress = liveProgress(card, now)

    Focusable(
        modifier = modifier.height(height),
        shape = RoundedCornerShape(Radii.lg),
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.card,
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
                    .height(26.dp)
                    .background(
                        when {
                            live -> MaterialTheme.colorScheme.primary
                            done -> MaterialTheme.colorScheme.surfaceContainerHigh
                            else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                        },
                    )
                    .padding(horizontal = Space.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LeagueLogo(card.leagueKey, card.league, 18.dp)
                Spacer(Modifier.width(Space.xxs))
                Txt(
                    card.league.uppercase(Locale.US),
                    cond(
                        12.sp,
                        when {
                            live -> MaterialTheme.colorScheme.onPrimary
                            done -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        1.4.sp,
                    ),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                )
                Spacer(Modifier.width(Space.xxs))
                when {
                    live -> IconLabel(Glyph.Sensors, stringResource(R.string.sports_live_title), cond(11.sp, MaterialTheme.colorScheme.onPrimary, 1.4.sp), MaterialTheme.colorScheme.onPrimary, iconSize = 11.dp)
                    done -> Txt(stringResource(R.string.sports_full_time), cond(11.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.4.sp), maxLines = 1)
                    else -> Txt(stringResource(R.string.sports_upcoming).uppercase(Locale.US), cond(11.sp, MaterialTheme.colorScheme.primary, 1.4.sp), maxLines = 1)
                }
                if (card.channelCount > 1) {
                    Spacer(Modifier.width(Space.xxs))
                    Txt(
                        stringResource(R.string.sports_feeds_count, card.channelCount),
                        cond(
                            11.sp,
                            when {
                                live -> MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.72f)
                                done -> MaterialTheme.colorScheme.muted
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            1.2.sp,
                        ),
                        maxLines = 1,
                    )
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = Space.xs, vertical = Space.xxs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (card.isMatch) {
                    // Matches wear the broadcast scorebug; full names sit underneath it.
                    // Two lines: a full matchup does not fit on one at a readable size.
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
                        BroadcastBug(card, BugSize.Card, fill = true)
                        Txt(
                            "${card.home} v ${card.away}".uppercase(Locale.US),
                            cond(12.sp, MaterialTheme.colorScheme.onSurfaceVariant, 0.8.sp),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SportIcon(card.sportKey, 30.dp)
                            Spacer(Modifier.width(Space.xs))
                            Column(Modifier.weight(1f)) {
                                Txt(
                                    card.home.uppercase(Locale.US),
                                    cond(17.sp, MaterialTheme.colorScheme.onSurface, 0.8.sp),
                                    maxLines = 2,
                                )
                                card.subtitle?.let {
                                    Txt(it, body(12.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.width(Space.xs))
                    Column(horizontalAlignment = Alignment.End) {
                        Txt(
                            card.clock,
                            digits(if (card.clock.length > 5) 18.sp else 24.sp, if (live) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, 0.5.sp),
                            maxLines = 1,
                        )
                        Txt(
                            card.phase,
                            cond(12.sp, if (live) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.muted, 1.4.sp),
                            maxLines = 1,
                        )
                    }
                }
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Space.xs)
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
                    .padding(horizontal = Space.xs, vertical = Space.xxs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val channel = card.channel
                if (channel != null && live) {
                    GlyphIcon(Glyph.Play, 12.dp, MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(Space.xxs))
                }
                // A match that has not started leads with its kick-off, in full: in the
                // score strip it would be squeezed to "TODAY 06:...".
                if (card.isMatch && !live && card.clock.isNotBlank()) {
                    Txt(card.clock, digits(14.sp, if (done) MaterialTheme.colorScheme.muted else MaterialTheme.colorScheme.onSurface, 0.5.sp), maxLines = 1)
                    if (card.phase.isNotBlank()) {
                        Spacer(Modifier.width(Space.xxs))
                        Txt(card.phase.take(9), cond(12.sp, if (done) MaterialTheme.colorScheme.muted else MaterialTheme.colorScheme.primary, 1.2.sp), maxLines = 1)
                    }
                    Spacer(Modifier.width(Space.xs))
                }
                Txt(
                    channel?.name?.uppercase(Locale.US)
                        // Shorter beside a kick-off time, so it is never cut to "NOT ON YOUR CHAN...".
                        ?: when {
                            card.channelPending -> stringResource(R.string.scorebug_finding_channel)
                            card.isMatch && !live && card.clock.isNotBlank() -> stringResource(R.string.scorebug_no_channel)
                            else -> stringResource(R.string.scorebug_not_on_channels)
                        },
                    cond(12.sp, if (channel != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.muted, 1.2.sp),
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
