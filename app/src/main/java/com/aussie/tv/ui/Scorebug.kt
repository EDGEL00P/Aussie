package com.aussie.tv.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.aussie.tv.data.AppState
import com.aussie.tv.data.Spoiler
import com.aussie.tv.data.SportsEngine
import com.aussie.tv.data.attempt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

private val ABBR_WS = Regex("\\s+")
private val QUARTER_RE = Regex("(\\d)(?:ST|ND|RD|TH)\\s+QUARTER")

/**
 * Live matches by playlist channel id. Provided once at the root so every
 * channel card, tile and the player can show the score without new parameters.
 */
val LocalLiveBugs = compositionLocalOf<Map<String, HomeScoreCard>> { emptyMap() }

/** All live two-sided sports matches across leagues, for rotating player scorebugs. */
val LocalLiveSportCards = compositionLocalOf<List<HomeScoreCard>> { emptyList() }

/** Spoiler switch: when on, every bug renders the placeholder instead of the score. */
val LocalSpoilerFree = compositionLocalOf { false }

/** Builds the channel -> live match map from the feed and the guide, refreshed every 30 s off Main. */
@Composable
fun ProvideLiveBugs(state: AppState, enabled: Boolean, content: @Composable () -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val channels = state.iptv?.channels.orEmpty()
    val liveFixtures = state.liveFixtures
    val homeFixtures = state.homeFixtures
    val sportsEvents = state.sportsEvents
    var bugs by remember { mutableStateOf<Map<String, HomeScoreCard>>(emptyMap()) }
    var liveCards by remember { mutableStateOf<List<HomeScoreCard>>(emptyList()) }
    LaunchedEffect(lifecycleOwner, enabled, liveFixtures, homeFixtures, sportsEvents, channels) {
        if (!enabled) {
            if (bugs.isNotEmpty()) bugs = emptyMap()
            if (liveCards.isNotEmpty()) liveCards = emptyList()
            return@LaunchedEffect
        }
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val now = System.currentTimeMillis()
                val computed = attempt {
                    withContext(Dispatchers.Default) {
                        val cards = homeScoreCards(
                            // Fresh 30-second liveFixtures MUST come first so distinctBy keeps live updates over stale homeFixtures.
                            liveFixtures.values.flatten() + homeFixtures,
                            sportsEvents,
                            now,
                            limit = 400,
                            channels = channels,
                        )
                        val live = cards
                            .filter { it.state == HomeScoreCard.State.LIVE && it.isMatch }
                            .sortedByDescending { it.homeScore != null }
                        liveBugMap(live) to live
                    }
                }.getOrNull()
                if (computed != null) {
                    if (computed.first != bugs) bugs = computed.first
                    if (computed.second != liveCards) liveCards = computed.second
                }
                delay(30_000)
            }
        }
    }
    CompositionLocalProvider(
        LocalLiveBugs provides bugs,
        LocalLiveSportCards provides liveCards,
        content = content,
    )
}

/**
 * Live matches to rotate in the player scorebug:
 * 1. The channel's own live match (if any)
 * 2. Every other live match in the same league (e.g. NFL RedZone, NBA slate)
 * 3. Every other live match across all major sports
 */
fun relatedLiveBugs(
    primary: HomeScoreCard?,
    leagueKey: String?,
    allLive: List<HomeScoreCard>,
): List<HomeScoreCard> {
    val key = leagueKey ?: primary?.leagueKey
    val out = ArrayList<HomeScoreCard>(allLive.size + 1)
    val seen = HashSet<String>(allLive.size + 1)
    if (primary != null && seen.add(primary.key)) out.add(primary)
    if (key != null) {
        allLive.forEach { card ->
            if (card.leagueKey == key && seen.add(card.key)) out.add(card)
        }
    }
    allLive.forEach { card ->
        if (seen.add(card.key)) out.add(card)
    }
    return out
}

/**
 * Broadcast scorebug that rotates through [cards] every 7 seconds when multiple
 * related games are live at once (e.g. NFL RedZone or simultaneous NBA games).
 */
@Composable
fun RotatingScorebug(
    cards: List<HomeScoreCard>,
    size: BugSize,
    modifier: Modifier = Modifier,
    flat: Boolean = false,
) {
    if (cards.isEmpty()) return
    var index by remember(cards.map { it.key }) { mutableIntStateOf(0) }
    LaunchedEffect(cards.size) {
        if (cards.size <= 1) {
            index = 0
            return@LaunchedEffect
        }
        while (true) {
            delay(7_000)
            index = (index + 1) % cards.size
        }
    }
    val current = cards[index.coerceIn(0, cards.lastIndex)]
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Crossfade(targetState = current, animationSpec = tween(320), label = "scorebugRotate") { card ->
            BroadcastBug(card, size, flat = flat)
        }
        if (cards.size > 1) {
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(ScorebugState.copy(alpha = 0.88f))
                    .padding(horizontal = 7.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Txt(
                    "${index + 1}/${cards.size}",
                    labelCaps(10.sp, PlayerPaper.copy(alpha = 0.85f), 1.0.sp),
                    maxLines = 1,
                )
            }
        }
    }
}

/** Every live two-sided match, keyed by each channel that carries it. A scored card wins a tie. */
fun liveBugMap(cards: List<HomeScoreCard>): Map<String, HomeScoreCard> {
    val out = HashMap<String, HomeScoreCard>()
    cards
        .filter { it.state == HomeScoreCard.State.LIVE && it.isMatch }
        .sortedByDescending { it.homeScore != null }
        .forEach { card -> card.channelIds.forEach { id -> out.putIfAbsent(id, card) } }
    return out
}

/**
 * While a live channel plays, keeps its league's scoreboard fresh so the
 * overlay follows the game rather than the two-minute home cache.
 */
@Composable
fun LiveScorePoller(state: AppState, channelId: String?, enabled: Boolean) {
    val lifecycleOwner = LocalLifecycleOwner.current
    // Read the bug map inside the loop. A new live score must not restart this
    // effect: the restart skips the wait and polls the league again at once.
    val liveBugs = rememberUpdatedState(LocalLiveBugs.current)
    LaunchedEffect(lifecycleOwner, channelId, enabled, state.sportsEvents) {
        if (!enabled || channelId == null) return@LaunchedEffect
        val channelName = state.iptv?.channels?.firstOrNull { it.id == channelId }?.name.orEmpty()
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val now = System.currentTimeMillis()
                val event = state.sportsEvents.firstOrNull { ev ->
                    ev.program.start <= now && ev.program.stop > now && ev.channels.any { it.id == channelId }
                }
                val leagueKey = event?.info?.leagueKey
                    ?: liveBugs.value[channelId]?.leagueKey
                    ?: SportsEngine.leagueForText(channelName)?.key
                if (leagueKey != null) attempt { state.pollLeague(leagueKey) }
                delay(if (leagueKey != null) 30_000 else 120_000)
            }
        }
    }
}

/** "West Coast Eagles" -> "WCE", "Richmond" -> "RIC". */
fun teamAbbr(name: String): String {
    val words = name.trim().split(ABBR_WS).filter { it.isNotBlank() }
    return when {
        words.isEmpty() -> "-"
        words.size >= 2 -> words.take(3).joinToString("") { it.take(1) }.uppercase(Locale.US)
        else -> words[0].take(3).uppercase(Locale.US)
    }
}

enum class BugSize(
    val height: Dp,
    val abbr: TextUnit,
    val score: TextUnit,
    val meta: TextUnit,
    val crest: Dp,
    val side: Dp,
    val scoreCell: Dp,
    val showLeague: Boolean,
) {
    /** Over full-screen video. */
    Large(48.dp, 21.sp, 26.sp, 15.sp, 30.dp, 118.dp, 58.dp, true),
    /** Inside a 240 dp Home score card, under its own league header. */
    Card(26.dp, 12.sp, 14.sp, 11.sp, 12.dp, 40.dp, 22.dp, false),
    /** List rows and the featured match. */
    Medium(34.dp, 15.sp, 19.sp, 12.sp, 20.dp, 84.dp, 42.dp, true),
    /** Channel tiles. */
    Small(22.dp, 10.sp, 12.sp, 8.sp, 0.dp, 34.dp, 22.dp, false),
}

/**
 * Broadcast scorebug: league, each side on its club colour with the score
 * beside it, then the period and clock. A score that changes flashes gold.
 */
@Composable
fun BroadcastBug(
    card: HomeScoreCard,
    size: BugSize,
    modifier: Modifier = Modifier,
    fill: Boolean = false,
    /** No drop shadow: for the see-through bug over live video. */
    flat: Boolean = false,
) {
    if (!card.isMatch) return
    val awayName = card.away ?: return
    val spoiler = LocalSpoilerFree.current
    val shape = RoundedCornerShape(if (size == BugSize.Small) 2.dp else 4.dp)
    Column(
        modifier
            .then(if (fill) Modifier.fillMaxWidth() else Modifier.width(IntrinsicSize.Max))
            .shadow(if (size == BugSize.Small || flat) 0.dp else 10.dp, shape)
            .clip(shape),
    ) {
        Row(
            Modifier.then(if (fill) Modifier.fillMaxWidth() else Modifier).height(size.height).background(ScorebugInk),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (size.showLeague) {
                Row(
                    Modifier.fillMaxHeight().padding(horizontal = if (size == BugSize.Large) 12.dp else 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LeagueLogo(card.leagueKey, card.league, size.crest)
                    Spacer(Modifier.width(6.dp))
                    Txt(card.league.uppercase(Locale.US).take(6), cond(size.meta, MaterialTheme.colorScheme.onSurface, 1.2.sp), maxLines = 1)
                }
            }
            val showState = card.state != HomeScoreCard.State.SOON || size == BugSize.Small
            val fillSides = fill && !showState
            val sideMod = if (fillSides) Modifier.weight(1f) else Modifier
            BugSide(card.key, card.homeAbbr, card.home, card.homeLogo, card.homeColor, Spoiler.mask(card.homeScore, spoiler), card.sportKey, size, sideMod, fillSides)
            Box(Modifier.width(1.dp).fillMaxHeight().background(ScorebugInk))
            BugSide(card.key, card.awayAbbr ?: teamAbbr(awayName), awayName, card.awayLogo, card.awayColor, Spoiler.mask(card.awayScore, spoiler), card.sportKey, size, sideMod, fillSides)
            // A game not yet started has no score-strip state to show: its kick-off
            // time is printed in full under the names instead of squeezed in here.
            if (showState) {
                BugState(card, size, if (fill) Modifier.weight(1f) else Modifier)
            }
        }
        Box(Modifier.fillMaxWidth().height(if (size == BugSize.Small) 1.dp else 3.dp).background(MaterialTheme.colorScheme.primary))
    }
}

@Composable
private fun BugSide(
    matchKey: String,
    abbr: String,
    name: String,
    logo: String?,
    color: Int?,
    score: String?,
    sportKey: String?,
    size: BugSize,
    modifier: Modifier = Modifier,
    fillSide: Boolean = false,
) {
    val fill = color?.let { argb(it) } ?: MaterialTheme.colorScheme.surfaceContainerHigh
    val ink = if (fill.luminance() > 0.55f) ScorebugInk else PlayerPaper
    val padH = when (size) {
        BugSize.Card -> 3.dp
        BugSize.Small -> 4.dp
        else -> 6.dp
    }
    val crestGap = if (size == BugSize.Card) 3.dp else 6.dp
    val abbrLimit = if (size == BugSize.Card) 3 else 4
    Row(modifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .then(if (fillSide && score == null) Modifier.weight(1f) else Modifier)
                .widthIn(min = size.side)
                .fillMaxHeight()
                .background(fill)
                .padding(horizontal = padH),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (size.crest > 0.dp) {
                Crest(name, logo, ink, size.crest, sportKey)
                Spacer(Modifier.width(crestGap))
            }
            Txt(abbr.uppercase(Locale.US).take(abbrLimit), cond(size.abbr, ink, 0.8.sp), maxLines = 1)
        }
        if (score != null) ScoreCell(matchKey, score, size)
    }
}

@Composable
private fun ScoreCell(matchKey: String, score: String, size: BugSize) {
    var last by remember(matchKey) { mutableStateOf(score) }
    var flash by remember(matchKey) { mutableStateOf(false) }
    LaunchedEffect(matchKey, score) {
        if (score != last) {
            last = score
            flash = true
            delay(4_000)
            flash = false
        }
    }
    val bg by animateColorAsState(if (flash) MaterialTheme.colorScheme.primary else ScorebugScore, tween(350), label = "bug-score")
    val padH = when (size) {
        BugSize.Card -> 3.dp
        BugSize.Small -> 4.dp
        else -> 6.dp
    }
    Box(
        Modifier.widthIn(min = size.scoreCell).fillMaxHeight().background(bg).padding(horizontal = padH),
        contentAlignment = Alignment.Center,
    ) {
        Txt(score, digits(size.score, if (flash) ScorebugInk else PlayerPaper, 0.5.sp), maxLines = 1)
    }
}

@Composable
private fun BugState(card: HomeScoreCard, size: BugSize, modifier: Modifier = Modifier) {
    val live = card.state == HomeScoreCard.State.LIVE
    val period = bugPeriod(card)
    val clock = bugClock(card)
    val padH = when (size) {
        BugSize.Card -> 4.dp
        BugSize.Small -> 5.dp
        else -> 10.dp
    }
    val iconSize = when (size) {
        BugSize.Card, BugSize.Small -> 9.dp
        else -> 13.dp
    }
    val iconGap = when (size) {
        BugSize.Card, BugSize.Small -> 3.dp
        else -> 6.dp
    }
    val clockGap = when (size) {
        BugSize.Card, BugSize.Small -> 3.dp
        else -> 8.dp
    }
    Row(
        modifier.fillMaxHeight().background(ScorebugState).padding(horizontal = padH),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (live) {
            // The live signal icon marks an in-play game; text alone did not read as live.
            GlyphIcon(Glyph.Sensors, iconSize, MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(iconGap))
        }
        if (period.isNotBlank()) {
            Txt(
                period,
                cond(size.meta, MaterialTheme.colorScheme.primary, 1.sp),
                modifier = if (clock.isNotBlank()) Modifier.weight(1f, fill = false) else Modifier,
                maxLines = 1,
            )
        }
        if (clock.isNotBlank()) {
            if (period.isNotBlank()) Spacer(Modifier.width(clockGap))
            Txt(clock, digits(size.meta * 1.15f, PlayerPaper, 0.5.sp), maxLines = 1)
        }
    }
}

/** "2ND QUARTER" -> "Q2", "SECOND HALF" -> "2H"; the feed's wording otherwise, kept short. */
internal fun bugPeriod(card: HomeScoreCard): String = when (card.state) {
    HomeScoreCard.State.DONE -> "FINAL"
    HomeScoreCard.State.SOON -> card.phase.take(9)
    HomeScoreCard.State.LIVE -> {
        if (card.homeScore == null) "LIVE"
        else {
            var p = card.phase.uppercase(Locale.US)
            if (card.clock.isNotBlank()) p = p.replace(card.clock.uppercase(Locale.US), "")
            p = p.trim(' ', '-', '\u2013', '\u2014', ',')
            QUARTER_RE.find(p)?.let { p = "Q${it.groupValues[1]}" }
            p = p.replace("FIRST HALF", "1H").replace("SECOND HALF", "2H")
                .replace("1ST HALF", "1H").replace("2ND HALF", "2H")
                .replace("HALFTIME", "HT").replace("HALF TIME", "HT")
                .replace("QUARTER", "QTR").replace("PERIOD", "PER")
            if (p == "LIVE") "" else p.take(9)
        }
    }
}

internal fun bugClock(card: HomeScoreCard): String = when (card.state) {
    HomeScoreCard.State.LIVE -> if (card.homeScore == null || card.clock == "ON AIR") "" else card.clock.take(7)
    HomeScoreCard.State.SOON -> card.clock
    HomeScoreCard.State.DONE -> ""
}
