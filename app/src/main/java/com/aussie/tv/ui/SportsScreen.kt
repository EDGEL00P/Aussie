package com.aussie.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aussie.tv.DebugSeed
import com.aussie.tv.R
import com.aussie.tv.data.AppState
import com.aussie.tv.data.Channel
import com.aussie.tv.data.PlayRequest
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.SearchText
import com.aussie.tv.data.SettingsStore
import com.aussie.tv.data.Spoiler
import com.aussie.tv.data.Sports
import com.aussie.tv.data.SportsAnalyst
import com.aussie.tv.data.SportsEngine
import com.aussie.tv.data.SportsFeed
import com.aussie.tv.data.toPlayRequest
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Sports hub, laid out the way the big sports apps lay out a TV screen: one
 * featured game at the top with the live games beside it, then the fixture
 * list in time order, then results, competitions and stations.
 *
 * The two-tier top is the important part. A single hero leaves the rest of the
 * screen empty; a wall of equal cards has no place to start. So the top row
 * carries one large scoreboard and a stack of live score lines, and the list
 * under it reads like a schedule.
 *
 * Scores come from the ESPN feed; the guide adds the channel each game is on.
 */
@Composable
fun SportsScreen(
    state: AppState,
    prefs: Prefs,
    store: SettingsStore,
    onTab: (Tab) -> Unit,
    onPlay: (PlayRequest) -> Unit,
    modifier: Modifier = Modifier,
) {
    var view by remember { mutableStateOf(initialView()) }
    // The Scores filter and the Leagues directory filter are separate choices:
    // a sport picked to browse leagues must not empty the live scores (H55).
    var sport by remember { mutableStateOf<String?>(null) }
    var directorySport by remember { mutableStateOf<String?>(null) }
    var group by remember { mutableStateOf("ALL") }
    var channelQuery by remember { mutableStateOf("") }
    var leagueQuery by remember { mutableStateOf("") }
    var openLeague by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val channels = state.sportsChannels
    val groups = remember(channels) { Sports.groups(channels) }
    val events = state.sportsEvents
    var summaries by remember { mutableStateOf<List<Sports.LeagueSummary>>(emptyList()) }
    var sportLabels by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(events) {
        val pair = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            Sports.summaries(events) to Sports.sportSummaries(events).associate { it.key to it.label }
        }
        summaries = pair.first
        sportLabels = pair.second
    }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    // One clock for every card, so the whole screen shows the same minute.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(20_000)
            }
        }
    }
    // Scores need no playlist. The feed caches for two minutes, so this poll is cheap.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                com.aussie.tv.data.attempt { state.loadHomeFixtures() }
                delay(120_000)
            }
        }
    }
    // Every league the guide shows gets its scoreboard, so no card falls back to a time.
    val guideLeagueKeys = remember(events) { events.mapNotNull { it.info.leagueKey }.toSet() }
    var lastGuideLeagues by remember { mutableStateOf(guideLeagueKeys) }
    LaunchedEffect(guideLeagueKeys) {
        if (guideLeagueKeys.isNotEmpty() && guideLeagueKeys != lastGuideLeagues) {
            lastGuideLeagues = guideLeagueKeys
            com.aussie.tv.data.attempt { state.loadHomeFixtures() }
        }
    }
    // The hub reads the guide for channels, so the tab loads it itself.
    LaunchedEffect(state.iptv) {
        val iptv = state.iptv
        if (iptv != null && iptv.channels.isNotEmpty() && events.isEmpty() && !state.guideLoading) {
            state.loadGuide(prefs, iptv, iptv.channels, false)
        }
    }
    val onTvLeagues = remember(summaries) { summaries.filter { it.hasFixtures }.map { it.league } }
    LaunchedEffect(onTvLeagues) {
        if (onTvLeagues.isNotEmpty()) state.loadSportBoards(onTvLeagues)
    }
    LaunchedEffect(openLeague) {
        val picked = Sports.league(openLeague) ?: return@LaunchedEffect
        state.loadSportBoard(picked)
    }

    val boardFixtures = remember(state.sportBoards) {
        state.sportBoards.values.flatMap { board ->
            val league = Sports.league(board.leagueKey) ?: return@flatMap emptyList()
            board.matches.map { SportsFeed.Fixture(league, it) }
        }
    }
    var cards by remember { mutableStateOf<List<HomeScoreCard>>(emptyList()) }
    LaunchedEffect(state.homeFixtures, boardFixtures, events, now, channels, state.iptvLoading) {
        val fixtures = state.homeFixtures + boardFixtures
        val loading = state.iptvLoading && channels.isEmpty()
        cards = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            homeScoreCards(fixtures, events, now, limit = 80, channels = channels, channelsLoading = loading)
        }
    }
    val sportOptions = remember(cards, sportLabels) {
        cards.mapNotNull { it.sportKey }
            .groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }
            .mapNotNull { (key, _) -> sportLabels[key]?.let { key to it } }
    }
    val shown = remember(cards, sport) { if (sport == null) cards else cards.filter { it.sportKey == sport } }

    var matchedChannels by remember { mutableStateOf(channels) }
    LaunchedEffect(channels, channelQuery) {
        if (channelQuery.isBlank()) {
            matchedChannels = channels
        } else {
            delay(140)
            val q = channelQuery
            matchedChannels = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                SearchText.rank(q, channels) { channel ->
                    listOf(SearchText.Field(channel.name, 1.2), SearchText.Field(channel.group, 0.5))
                }.map { it.value }
            }
        }
    }
    val channelRows = remember(matchedChannels, group) {
        if (group == "ALL") matchedChannels else matchedChannels.filter { it.group == group }
    }
    val directorySports = remember(summaries, sportLabels) {
        summaries.map { it.league.sportKey }.distinct()
            .mapNotNull { key -> sportLabels[key]?.let { key to it } }
    }
    val leagueRows = remember(summaries, directorySport, leagueQuery) {
        val query = leagueQuery.trim()
        summaries.filter { summary ->
            (directorySport == null || summary.league.sportKey == directorySport) &&
                (query.isBlank() ||
                    summary.league.name.contains(query, true) ||
                    summary.league.short.contains(query, true) ||
                    summary.league.region.contains(query, true) ||
                    summary.league.aliases.any { it.contains(query, true) })
        }
    }

    // One level at a time, from this one handler: a league page closes first,
    // then a hub page, then the tab. In GUIDE it asks the guide for its own
    // window first (a past or future window goes back to now). A playlist with
    // no sports channels has no guide to ask, so this handler steps up itself.
    val guideBack = remember { GuideBack() }
    // Each step up puts the ring back on the scores hub, so a press after Back
    // does what the viewer expects instead of jumping to the tab bar.
    var backTick by remember { mutableIntStateOf(0) }
    BackHandler(enabled = (openLeague != null || view != "SCORES") && !LocalPlayerActive.current) {
        when {
            openLeague != null -> {
                openLeague = null
                backTick++
            }
            view == "GUIDE" && guideBack.backToNow() -> Unit
            else -> {
                view = "SCORES"
                backTick++
            }
        }
    }

    val openCard: (HomeScoreCard) -> Unit = { card ->
        val channel = card.channel
        when {
            channel != null -> onPlay(channel.toPlayRequest())
            Sports.league(card.leagueKey) != null -> openLeague = card.leagueKey
        }
    }

    val liveCount = cards.count { it.state == HomeScoreCard.State.LIVE }
    val nextCount = cards.count { it.state == HomeScoreCard.State.SOON }

    Column(modifier) {
        val league = Sports.league(openLeague)
        if (league != null) {
            // A fresh page per league: its list position and effects never carry
            // over from the league shown before it (M44).
            androidx.compose.runtime.key(league.key) {
                LeaguePage(
                    league = league,
                    state = state,
                    events = events,
                    channels = channels,
                    now = now,
                    // The on-screen Back returns the ring to the hub, exactly as the Back key does (M44).
                    onBack = {
                        openLeague = null
                        backTick++
                    },
                    onCard = openCard,
                    onChannels = { view = "CHANNELS"; openLeague = null },
                )
            }
            return@Column
        }

        Row(Modifier.fillMaxWidth().heightIn(min = TabBarHeight), verticalAlignment = Alignment.CenterVertically) {
            SegmentBar(HUB_TABS, view) { picked ->
                view = picked
                if (picked != "LEAGUES") leagueQuery = ""
                if (picked != "CHANNELS") channelQuery = ""
            }
            Spacer(Modifier.weight(1f))
            if (liveCount > 0) HubTally(liveCount, MaterialTheme.colorScheme.error, stringResource(R.string.sports_live))
            if (liveCount > 0 && nextCount > 0) Spacer(Modifier.width(18.dp))
            if (nextCount > 0) HubTally(nextCount, MaterialTheme.colorScheme.primary, stringResource(R.string.sports_upcoming))
        }

        when (view) {
            "SCORES" -> if (sportOptions.size > 1 || sport != null) {
                // The chips also appear for a filter nothing matches, so it can always be cleared (H55).
                FilterChips(sportOptions, sport, allLabel = stringResource(R.string.sports_all_sports), sportIcons = true) { sport = it }
                Spacer(Modifier.height(TvLayout.contentTopGap))
            }
            "LEAGUES" -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SearchField(
                        query = leagueQuery,
                        onQueryChange = { leagueQuery = it },
                        hint = stringResource(R.string.sports_search_leagues),
                        modifier = Modifier.width(320.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    FilterChips(directorySports, directorySport, allLabel = stringResource(R.string.sports_all_sports), sportIcons = true) { directorySport = it }
                }
                Spacer(Modifier.height(TvLayout.contentTopGap))
            }
            "CHANNELS" -> if (channels.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SearchField(
                        query = channelQuery,
                        onQueryChange = { channelQuery = it },
                        hint = stringResource(R.string.sports_search_channels),
                        modifier = Modifier.width(320.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    FilterChips(
                        groups.map { it to it },
                        group.takeIf { it != "ALL" },
                        allLabel = stringResource(R.string.sports_all_groups),
                    ) { group = it ?: "ALL" }
                }
                Spacer(Modifier.height(TvLayout.contentTopGap))
            }
        }

        when {
            view == "LEAGUES" -> LeagueDirectory(leagueRows) { openLeague = it.league.key }
            (view == "CHANNELS" || view == "GUIDE") && channels.isEmpty() -> EmptyPanel(
                title = stringResource(R.string.sports_no_channels_title),
                message = stringResource(R.string.sports_no_channels_body),
                action = stringResource(R.string.sports_open_live_tv),
                onAction = { onTab(Tab.Live) },
            )
            view == "CHANNELS" -> {
                val grouped = remember(channelRows, group) {
                    val rows = channelRows.distinctBy { it.id }
                    if (group != "ALL") listOf("" to rows)
                    else rows.groupBy { it.group }.toList()
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = Space.xs, end = Space.xs, top = Space.xs, bottom = TvLayout.shelfEndPadding),
                    horizontalArrangement = Arrangement.spacedBy(TvLayout.shelfDenseGap),
                    verticalArrangement = Arrangement.spacedBy(TvLayout.shelfDenseGap),
                ) {
                    grouped.forEachIndexed { index, (name, list) ->
                        if (group == "ALL") {
                            item(key = "group-$index", span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
                                GroupRowHeader(name.ifBlank { stringResource(R.string.sports_group_other) }, list.size)
                            }
                        }
                        items(list, key = { it.id }, contentType = { "channel" }) { channel ->
                            ChannelTile(channel, Modifier.fillMaxWidth()) { onPlay(channel.toPlayRequest()) }
                        }
                    }
                }
            }
            view == "GUIDE" -> GuideView(
                state = state,
                prefs = prefs,
                store = store,
                channels = channels,
                modifier = Modifier.fillMaxSize(),
                onPlay = onPlay,
                back = guideBack,
            )
            else -> ScoresView(
                cards = shown,
                loading = state.homeScoresLoading || state.guideLoading,
                now = now,
                focusTick = backTick,
                leagues = summaries.filter { it.hasFixtures && (sport == null || it.league.sportKey == sport) },
                directorySize = summaries.size,
                channels = channels,
                boards = state.sportBoards,
                onCard = openCard,
                onLeague = { openLeague = it },
                onLeagues = { view = "LEAGUES" },
                onChannel = { onPlay(it.toPlayRequest()) },
                onChannels = { view = "CHANNELS" },
                onGuide = { view = "GUIDE" },
            )
        }
    }
}

private val HUB_TABS = listOf("SCORES", "LEAGUES", "CHANNELS", "GUIDE")

/** Group key for the live games in the league page fixture list. */
private const val LIVE_DAY_KEY = "live-now"

/** Debug builds can land straight on a view. Older seed names still work. */
private fun initialView(): String = when (DebugSeed.sportsSegment?.uppercase(Locale.US)) {
    "LIVE", "CHANNELS" -> "CHANNELS"
    "LEAGUES" -> "LEAGUES"
    "TV GUIDE", "GUIDE" -> "GUIDE"
    else -> "SCORES"
}

/** A live or upcoming count in the hub bar: a dot, the number, the word. */
@Composable
private fun HubTally(count: Int, color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(6.dp).height(6.dp).background(color, RoundedCornerShape(Radii.pill)))
        Spacer(Modifier.width(7.dp))
        Txt("$count", digits(15.sp, color, 0.5.sp), maxLines = 1)
        Spacer(Modifier.width(5.dp))
        Txt(label.uppercase(Locale.US), cond(12.sp, MaterialTheme.colorScheme.muted, 1.8.sp), maxLines = 1)
    }
}

// ---------------------------------------------------------------- scores

/** Height of the top band: one scoreboard, two live lines beside it. */
private val HERO_HEIGHT = 182.dp
/** Width of the live stack beside the hero. */
private val LIVE_COLUMN = 286.dp
private const val NEXT_LIMIT = 8

@Composable
private fun ScoresView(
    cards: List<HomeScoreCard>,
    loading: Boolean,
    now: Long,
    /** Bumped on each Back step, so the hero card takes the ring again. */
    focusTick: Int = 0,
    leagues: List<Sports.LeagueSummary>,
    directorySize: Int,
    channels: List<Channel>,
    boards: Map<String, SportsFeed.Board> = emptyMap(),
    onCard: (HomeScoreCard) -> Unit,
    onLeague: (String) -> Unit,
    onLeagues: () -> Unit,
    onChannel: (Channel) -> Unit,
    onChannels: () -> Unit,
    onGuide: () -> Unit,
) {
    val live = cards.filter { it.state == HomeScoreCard.State.LIVE }
    val upcoming = cards.filter { it.state == HomeScoreCard.State.SOON }
    val results = cards.filter { it.state == HomeScoreCard.State.DONE }.sortedByDescending { it.start }
    // The biggest game: live and watchable first, then the next watchable kick-off.
    val hero = live.firstOrNull { it.channel != null && it.isMatch }
        ?: live.firstOrNull { it.channel != null }
        ?: live.firstOrNull()
        ?: upcoming.firstOrNull { it.channel != null && it.isMatch }
        ?: upcoming.firstOrNull()
    val liveRest = live.filter { it != hero }
    val nextRest = upcoming.filter { it != hero }
    val nextShown = nextRest.take(NEXT_LIMIT)
    val heroBoard = hero?.leagueKey?.let { boards[it] }
    // The desk describes the game in the hero, never the one the board ranks first (H55).
    val featuredMatch = hero?.let { card ->
        val board = heroBoard ?: return@let null
        board.matches.firstOrNull { match ->
            sameTeamName(match.home.name, card.home) &&
                (card.away == null || sameTeamName(match.away.name, card.away))
        }
    }
    val heroFocus = remember { FocusRequester() }
    // Back from a league or a hub page: the hero card takes the ring again
    // (never steal focus on initial tab open so TopNav stays navigable).
    FocusReturn(focusTick, heroFocus, 150)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(TvLayout.shelfRowSpacing),
        contentPadding = PaddingValues(start = Space.xs, end = Space.xs, top = Space.xs, bottom = TvLayout.shelfEndPadding),
    ) {
        if (hero == null) {
            item("empty") {
                if (loading) {
                    FeedNote(stringResource(R.string.sports_loading_scores))
                } else {
                    EmptyPanel(
                        title = stringResource(R.string.sports_no_fixtures_title),
                        message = stringResource(R.string.sports_no_fixtures_body),
                        action = stringResource(R.string.sports_browse_leagues),
                        onAction = onLeagues,
                    )
                }
            }
        } else {
            // One band: the featured game left, the other live games right.
            item("board") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HeroBoard(hero, now, Modifier.weight(1f).focusRequester(heroFocus)) { onCard(hero) }
                    if (liveRest.isNotEmpty()) {
                        // The header counts every live game; "+N MORE" counts only the ones not on screen (M43).
                        LiveColumn(
                            cards = liveRest.take(2),
                            liveTotal = live.size,
                            hidden = liveRest.size - minOf(2, liveRest.size),
                            now = now,
                            onCard = onCard,
                        )
                    }
                }
            }
            // Analyst desk: turn the featured game into a dashboard, not just a score.
            if (heroBoard != null && featuredMatch != null) {
                item("analyst") {
                    AnalystDesk(featuredMatch, heroBoard, now)
                }
            }
        }

        if (nextShown.isNotEmpty()) {
            item("next-h") {
                SectionHead(
                    stringResource(R.string.sports_section_next_up),
                    stringResource(R.string.sports_fixtures_count, upcoming.size),
                    stringResource(R.string.sports_guide),
                    onGuide,
                )
            }
            nextShown.groupBy { sportDay(it.start, now) }.forEach { (day, list) ->
                item("day-$day") { DayHeader(day, list.size) }
                items(list, key = { "row-${it.key}" }) { card -> FixtureLine(card, now) { onCard(card) } }
            }
            if (nextRest.size > NEXT_LIMIT) {
                item("next-more") {
                    MoreLine(stringResource(R.string.sports_more_in_guide, nextRest.size - NEXT_LIMIT), onGuide)
                }
            }
        }

        if (results.isNotEmpty()) {
            item("results-h") {
                SectionHead(stringResource(R.string.sports_section_results), stringResource(R.string.sports_latest))
            }
            item("results") {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(TvLayout.shelfCardGap),
                    contentPadding = PaddingValues(horizontal = Space.xs, vertical = Space.xs),
                ) {
                    items(results, key = { it.key }) { card ->
                        ResultTile(card, now, Modifier.width(214.dp)) { onCard(card) }
                    }
                }
            }
        }

        if (leagues.isNotEmpty()) {
            item("leagues-h") {
                SectionHead(
                    stringResource(R.string.sports_section_competitions),
                    stringResource(R.string.sports_with_fixtures, leagues.size),
                    stringResource(R.string.sports_all_leagues_action),
                    onLeagues,
                )
            }
            item("leagues") {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(TvLayout.shelfCardGap),
                    contentPadding = PaddingValues(horizontal = Space.xs, vertical = Space.xs),
                ) {
                    items(leagues, key = { it.league.key }) { summary ->
                        LeagueTile(summary, Modifier.width(214.dp)) { onLeague(summary.league.key) }
                    }
                    item("all") {
                        SeeAllTile(
                            stringResource(R.string.sports_all_leagues),
                            stringResource(R.string.sports_leagues_count, directorySize),
                            Modifier.width(214.dp),
                            onClick = onLeagues,
                        )
                    }
                }
            }
        }

        if (channels.isNotEmpty()) {
            item("channels-h") {
                SectionHead(
                    stringResource(R.string.sports_section_channels),
                    stringResource(R.string.sports_channels_count, channels.size),
                    stringResource(R.string.sports_all_channels_action),
                    onChannels,
                )
            }
            item("channels") {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(TvLayout.shelfCardGap),
                    contentPadding = PaddingValues(horizontal = Space.xs, vertical = Space.xs),
                ) {
                    items(channels.take(10), key = { it.id }) { channel ->
                        ChannelTile(channel, Modifier.width(206.dp)) { onChannel(channel) }
                    }
                    item("all") {
                        SeeAllTile(
                            stringResource(R.string.sports_all_channels),
                            stringResource(R.string.sports_channels_count, channels.size),
                            Modifier.width(206.dp),
                            height = 156.dp,
                            onClick = onChannels,
                        )
                    }
                }
            }
        }
    }
}

/**
 * The featured game, drawn as a scoreboard rather than a broadcast bug: both
 * clubs on their own colour rule, crests at the same size, the score as the
 * largest thing on the screen, and the channel along the bottom.
 */
@Composable
private fun HeroBoard(card: HomeScoreCard, now: Long, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val live = card.state == HomeScoreCard.State.LIVE
    val done = card.state == HomeScoreCard.State.DONE
    val homeTint = readable(card.homeColor?.let { argb(it) } ?: MaterialTheme.colorScheme.onSurface)
    val awayTint = readable(card.awayColor?.let { argb(it) } ?: MaterialTheme.colorScheme.onSurfaceVariant)
    val progress = liveProgress(card, now)
    Focusable(
        modifier = modifier.height(HERO_HEIGHT),
        shape = RoundedCornerShape(Radii.lg),
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.row,
        onClick = onClick,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.surfaceContainer))),
        ) {
            // The club colours sit on the top edge only. A whole tinted card
            // collides with the next club's colours on the same screen.
            Row(Modifier.fillMaxWidth().height(2.dp)) {
                Box(Modifier.weight(1f).fillMaxHeight().background(homeTint.copy(alpha = 0.85f)))
                Box(Modifier.weight(1f).fillMaxHeight().background(awayTint.copy(alpha = 0.85f)))
            }
            Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)) {
                Row(Modifier.fillMaxWidth().height(22.dp), verticalAlignment = Alignment.CenterVertically) {
                    LeagueLogo(card.leagueKey, card.league, 22.dp)
                    Spacer(Modifier.width(6.dp))
                    Txt(card.league.uppercase(Locale.US), cond(13.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
                    Spacer(Modifier.width(8.dp))
                    Chip(
                        when {
                            live -> stringResource(R.string.sports_live)
                            done -> stringResource(R.string.sports_state_final)
                            else -> stringResource(R.string.sports_state_up_next)
                        },
                        when {
                            live -> MaterialTheme.colorScheme.error
                            done -> MaterialTheme.colorScheme.muted
                            else -> MaterialTheme.colorScheme.primary
                        },
                    )
                    Spacer(Modifier.weight(1f))
                    if (card.channelCount > 1) {
                        Txt(stringResource(R.string.sports_feeds_count, card.channelCount), cond(10.sp, MaterialTheme.colorScheme.muted, 1.6.sp), maxLines = 1)
                        Spacer(Modifier.width(8.dp))
                    }
                    Txt(heroStatus(card, now), cond(12.sp, if (live) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant, 1.6.sp), maxLines = 1)
                }

                Row(
                    Modifier.fillMaxWidth().weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (card.isMatch) {
                        HeroTeam(card.home, card.homeLogo, card.homeAbbr, homeTint, card.sportKey, false, Modifier.weight(1f))
                        HeroScore(card, live, homeTint, awayTint, now)
                        HeroTeam(
                            card.away.orEmpty(),
                            card.awayLogo,
                            card.awayAbbr ?: teamAbbr(card.away.orEmpty()),
                            awayTint,
                            card.sportKey,
                            true,
                            Modifier.weight(1f),
                        )
                    } else {
                        SportIcon(card.sportKey, 46.dp)
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Txt(card.home.uppercase(Locale.US), display(26.sp, MaterialTheme.colorScheme.onSurface, 0.8.sp), maxLines = 1)
                            card.subtitle?.let { Txt(it, body(13.sp, MaterialTheme.colorScheme.muted), maxLines = 1) }
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Txt(card.clock, digits(28.sp, if (live) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, 0.5.sp), maxLines = 1)
                            Txt(card.phase, cond(11.sp, if (live) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.muted, 1.6.sp), maxLines = 1)
                        }
                    }
                }

                if (progress > 0f) {
                    Box(Modifier.fillMaxWidth().height(3.dp).background(MaterialTheme.colorScheme.outlineVariant)) {
                        Box(Modifier.fillMaxWidth(progress).height(3.dp).background(MaterialTheme.colorScheme.primary))
                    }
                    Spacer(Modifier.height(4.dp))
                }
                Row(Modifier.fillMaxWidth().height(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    val channel = card.channel
                    if (channel != null) {
                        GlyphIcon(Glyph.Play, 14.dp, MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(6.dp))
                        val channelName = channel.name.uppercase(Locale.US)
                        Txt(
                            if (live || done) {
                                stringResource(R.string.sports_watch_channel, channelName)
                            } else {
                                stringResource(R.string.sports_on_channel, channelName)
                            },
                            cond(13.sp, MaterialTheme.colorScheme.onSurface, 1.8.sp),
                            maxLines = 1,
                        )
                    } else {
                        Txt(stringResource(R.string.sports_not_on_channels), cond(12.sp, MaterialTheme.colorScheme.muted, 1.4.sp), maxLines = 1)
                    }
                }
            }
        }
    }
}

/** What the hero says on its right-hand label: the clock, the wait, or full time. */
@Composable
private fun heroStatus(card: HomeScoreCard, now: Long): String = when (card.state) {
    HomeScoreCard.State.LIVE -> {
        val detail = listOf(bugPeriod(card), bugClock(card))
            .filter { it.isNotBlank() }.joinToString("  ")
        detail.ifBlank { stringResource(R.string.sports_live_title) }
    }
    HomeScoreCard.State.DONE -> stringResource(R.string.sports_full_time)
    // The kick-off time is in the middle of the scoreboard, so this label
    // answers the other question: how long until it starts.
    HomeScoreCard.State.SOON -> startsIn(card.start, now)
}

@Composable
private fun startsIn(start: Long, now: Long): String {
    val minutes = ((start - now) / 60_000L).coerceAtLeast(1)
    return when {
        minutes < 60 -> stringResource(R.string.sports_starts_in_min, minutes.toInt())
        minutes < 24 * 60 -> stringResource(R.string.sports_starts_in_hours, (minutes / 60).toInt())
        else -> {
            val days = minutes / (24 * 60)
            if (days == 1L) stringResource(R.string.sports_starts_in_one_day)
            else stringResource(R.string.sports_starts_in_days, days.toInt())
        }
    }
}

/** One club in the hero: crest, short code, full name. The away side mirrors it. */
@Composable
private fun HeroTeam(
    name: String,
    logo: String?,
    abbr: String,
    tint: Color,
    sportKey: String?,
    end: Boolean,
    modifier: Modifier,
) {
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (end) Arrangement.End else Arrangement.Start,
    ) {
        if (!end) {
            Crest(name, logo, tint, 40.dp, sportKey)
            Spacer(Modifier.width(8.dp))
        }
        Column(
            horizontalAlignment = if (end) Alignment.End else Alignment.Start,
            modifier = Modifier.weight(1f, fill = false),
        ) {
            Txt(abbr.uppercase(Locale.US), display(21.sp, MaterialTheme.colorScheme.onSurface, 1.sp), maxLines = 1)
            Txt(name.uppercase(Locale.US), cond(10.sp, MaterialTheme.colorScheme.muted, 1.2.sp), maxLines = 1)
        }
        if (end) {
            Spacer(Modifier.width(8.dp))
            Crest(name, logo, tint, 40.dp, sportKey)
        }
    }
}

/** The hero score: two large numerals, the state under them, or the kick-off time. */
@Composable
private fun HeroScore(card: HomeScoreCard, live: Boolean, homeTint: Color, awayTint: Color, now: Long) {
    val spoiler = LocalSpoilerFree.current
    Column(Modifier.width(154.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (card.state == HomeScoreCard.State.SOON) {
            Txt(sportTime(card.start), digits(34.sp, MaterialTheme.colorScheme.onSurface, 0.5.sp), maxLines = 1)
            Txt(sportDay(card.start, now), cond(10.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(Spoiler.mask(card.homeScore, spoiler) ?: "-", digits(40.sp, homeTint, 0.5.sp), maxLines = 1)
                Txt(
                    "-",
                    digits(18.sp, MaterialTheme.colorScheme.muted, 0.sp),
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
                Txt(Spoiler.mask(card.awayScore, spoiler) ?: "-", digits(40.sp, awayTint, 0.5.sp), maxLines = 1)
            }
            Txt(
                if (live) {
                    listOf(bugPeriod(card), bugClock(card)).filter { it.isNotBlank() }.joinToString("  ")
                        .ifBlank { stringResource(R.string.sports_live_title) }
                } else {
                    stringResource(R.string.sports_full_time)
                },
                cond(10.sp, if (live) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.muted, 1.6.sp),
                maxLines = 1,
            )
        }
    }
}

/** The live games beside the hero: compact score lines, two at a time. */
@Composable
private fun LiveColumn(
    cards: List<HomeScoreCard>,
    /** Every live game, including the hero. */
    liveTotal: Int,
    /** Live games on neither the hero nor these lines. */
    hidden: Int,
    now: Long,
    onCard: (HomeScoreCard) -> Unit,
) {
    Column(Modifier.width(LIVE_COLUMN).height(HERO_HEIGHT)) {
        Row(Modifier.fillMaxWidth().height(20.dp), verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(Glyph.Sensors, 12.dp, MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(6.dp))
            Txt(stringResource(R.string.sports_live_now_count, liveTotal), cond(13.sp, MaterialTheme.colorScheme.onSurface, 2.sp), maxLines = 1)
            Spacer(Modifier.weight(1f))
            if (hidden > 0) {
                Txt(stringResource(R.string.sports_more_count, hidden), cond(10.sp, MaterialTheme.colorScheme.muted, 1.6.sp), maxLines = 1)
            }
        }
        Spacer(Modifier.height(4.dp))
        cards.forEachIndexed { index, card ->
            if (index > 0) Spacer(Modifier.height(4.dp))
            LiveRow(card, now, Modifier.fillMaxWidth().height((HERO_HEIGHT - 24.dp - 4.dp) / 2)) { onCard(card) }
        }
    }
}

/** A live score line: league, both club codes, both scores, the clock. */
@Composable
private fun LiveRow(card: HomeScoreCard, now: Long, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val live = card.state == HomeScoreCard.State.LIVE
    val spoiler = LocalSpoilerFree.current
    val tint = readable(card.homeColor?.let { argb(it) } ?: MaterialTheme.colorScheme.primary)
    Focusable(
        modifier,
        shape = RoundedCornerShape(Radii.md),
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.row,
        onClick = onClick,
    ) {
        Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(tint))
            Column(Modifier.fillMaxSize().padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)) {
                Row(Modifier.fillMaxWidth().height(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Txt(
                        card.league.uppercase(Locale.US),
                        cond(10.sp, MaterialTheme.colorScheme.primary, 1.6.sp),
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                    Txt(
                        if (live) card.clock else sportTime(card.start),
                        digits(11.sp, if (live) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.muted, 0.5.sp),
                        maxLines = 1,
                    )
                }
                if (card.isMatch) {
                    LiveSideRow(card.homeAbbr, Spoiler.mask(card.homeScore, spoiler), if (live) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    LiveSideRow(card.awayAbbr ?: card.away.orEmpty(), Spoiler.mask(card.awayScore, spoiler), MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    // A programme with no two sides (a race, qualifying, a draft
                    // round) is one titled line, not two empty ones (M43).
                    Txt(
                        listOfNotNull(card.home.takeIf { it.isNotBlank() }, card.subtitle).joinToString(" - "),
                        cond(13.sp, MaterialTheme.colorScheme.onSurfaceVariant, 0.6.sp),
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        maxLines = 2,
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveSideRow(abbr: String, score: String?, color: Color) {
    Row(Modifier.fillMaxWidth().height(23.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(abbr.uppercase(Locale.US), cond(13.sp, color, 1.sp), maxLines = 1, modifier = Modifier.weight(1f))
        Txt(score ?: "-", digits(19.sp, color, 0.5.sp), maxLines = 1)
    }
}

/** Analyst dashboard panel for the featured match on the hub. */
@Composable
internal fun AnalystDesk(match: SportsFeed.Match, board: SportsFeed.Board, now: Long, compact: Boolean = false) {
    // The desk describes the card above it, not the board's own featured match.
    val focused = board.copy(featured = match)
    val insights = SportsAnalyst.insights(focused)
    val verdict = SportsAnalyst.verdict(focused)
    val hasContent = verdict != null || insights.isNotEmpty() || match.players.isNotEmpty() || match.injuries.isNotEmpty() ||
        match.stats.isNotEmpty() || match.predictor != null || match.plays.isNotEmpty() || match.h2h.isNotEmpty()
    if (!hasContent) return
    val matchup = "${match.home.name} ${stringResource(R.string.sports_versus)} ${match.away.name}".uppercase(Locale.US)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionHead(stringResource(R.string.sports_match_analysis), matchup)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1.2f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                VerdictCard(match, focused)
                if (match.predictor != null || match.stats.isNotEmpty()) {
                    ReadPanel(
                        stringResource(R.string.sports_match_stats),
                        if (match.live) stringResource(R.string.sports_live_tag) else stringResource(R.string.sports_comparison),
                    ) {
                        match.predictor?.let { WinProbabilityBar(match); if (match.stats.isNotEmpty()) Spacer(Modifier.height(8.dp)) }
                        if (match.stats.isNotEmpty()) TeamStatsBars(match)
                    }
                }
                if (match.h2h.isNotEmpty()) {
                    ReadPanel(
                        stringResource(R.string.sports_head_to_head),
                        stringResource(R.string.sports_last_count, match.h2h.size.coerceAtMost(5)),
                    ) { H2HBlock(match) }
                }
                if (!compact && match.plays.isNotEmpty()) {
                    ReadPanel(stringResource(R.string.sports_key_moments)) { KeyMoments(match.plays.take(5)) }
                }
            }
            Column(Modifier.weight(0.8f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!compact && match.shots.isNotEmpty()) {
                    ReadPanel(stringResource(R.string.sports_shot_map)) { ShotChart(match) }
                }
                if (match.players.isNotEmpty()) {
                    ReadPanel(stringResource(R.string.sports_key_players)) { PlayersStrip(match.players.take(if (compact) 3 else 4), columns = 1) }
                } else if (insights.isNotEmpty()) {
                    ReadPanel(stringResource(R.string.sports_analysis_notes)) { insights.take(3).forEach { InsightLine(it) } }
                }
                if (!compact && match.lineups.isNotEmpty()) {
                    ReadPanel(stringResource(R.string.sports_lineups)) { LineupsBlock(match) }
                }
                if (match.injuries.isNotEmpty()) {
                    ReadPanel(stringResource(R.string.sports_team_news)) { match.injuries.take(if (compact) 3 else 4).forEach { InjuryLine(it) } }
                }
                if (!compact) match.gameInfo?.let { info -> ReadPanel(stringResource(R.string.sports_game_info)) { GameInfoBlock(info) } }
                DataFreshness(board.updated)
            }
        }
    }
}

/** Section heading, with an optional focusable way to the whole section. */
@Composable
private fun SectionHead(
    title: String,
    trailing: String? = null,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(3.dp).height(16.dp).background(MaterialTheme.colorScheme.primary))
        Spacer(Modifier.width(8.dp))
        Txt(title.uppercase(Locale.US), cond(18.sp, MaterialTheme.colorScheme.onSurface, 3.sp), maxLines = 1)
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            Txt(trailing.uppercase(Locale.US), cond(11.sp, MaterialTheme.colorScheme.muted, 1.8.sp), maxLines = 1)
        }
        Spacer(Modifier.weight(1f))
        if (action != null) {
            Focusable(
                modifier = Modifier.height(26.dp),
                shape = RoundedCornerShape(Radii.sm),
                baseBorder = Color.Transparent,
                focusBorder = MaterialTheme.colorScheme.focus,
                background = MaterialTheme.colorScheme.background.copy(alpha = 0.3f),
                scaleTo = FocusScale.chip,
                onClick = onAction,
            ) {
                Row(
                    Modifier.fillMaxHeight().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Txt(action.uppercase(Locale.US), cond(10.sp, MaterialTheme.colorScheme.primary, 1.8.sp), maxLines = 1)
                    Spacer(Modifier.width(4.dp))
                    GlyphIcon(Glyph.Arrow, 12.dp, MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun GroupRowHeader(name: String, count: Int) {
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp).height(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(name.uppercase(Locale.US), cond(12.sp, MaterialTheme.colorScheme.primary, 2.2.sp), maxLines = 1)
        Spacer(Modifier.width(6.dp))
        Txt("$count", cond(10.sp, MaterialTheme.colorScheme.muted, 1.4.sp), maxLines = 1)
        Spacer(Modifier.width(8.dp))
        Hairline(Modifier.weight(1f))
    }
}

@Composable
private fun DayHeader(day: String, count: Int) {
    Row(Modifier.fillMaxWidth().height(18.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(day, cond(11.sp, MaterialTheme.colorScheme.primary, 2.4.sp), maxLines = 1)
        Spacer(Modifier.width(6.dp))
        Txt("$count", cond(10.sp, MaterialTheme.colorScheme.muted, 1.4.sp), maxLines = 1)
        Spacer(Modifier.width(8.dp))
        Hairline(Modifier.weight(1f))
    }
}

/**
 * One fixture in the schedule: kick-off or state, league, both clubs with
 * crests, and the station. The score only shows on a finished game; a live
 * game shows its clock, because the score is in the hero band above.
 */
@Composable
private fun FixtureLine(card: HomeScoreCard, now: Long, onClick: () -> Unit) {
    val live = card.state == HomeScoreCard.State.LIVE
    val done = card.state == HomeScoreCard.State.DONE
    val spoiler = LocalSpoilerFree.current
    val homeTint = readable(card.homeColor?.let { argb(it) } ?: MaterialTheme.colorScheme.onSurfaceVariant)
    val awayTint = readable(card.awayColor?.let { argb(it) } ?: MaterialTheme.colorScheme.onSurfaceVariant)
    Focusable(
        modifier = Modifier.fillMaxWidth().height(52.dp),
        shape = RoundedCornerShape(Radii.md),
        focusBorder = MaterialTheme.colorScheme.focus,
        background = MaterialTheme.colorScheme.background.copy(alpha = 0.36f),
        scaleTo = FocusScale.row,
        onClick = onClick,
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(48.dp)) {
                Txt(
                    when {
                        live -> stringResource(R.string.sports_live_title)
                        done -> stringResource(R.string.sports_ft)
                        else -> sportTime(card.start)
                    },
                    digits(
                        15.sp,
                        when {
                            live -> MaterialTheme.colorScheme.secondary
                            done -> MaterialTheme.colorScheme.muted
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        0.5.sp,
                    ),
                    maxLines = 1,
                )
            }
            Row(Modifier.width(82.dp), verticalAlignment = Alignment.CenterVertically) {
                LeagueLogo(card.leagueKey, card.league, 20.dp)
                Spacer(Modifier.width(6.dp))
                Txt(card.league.uppercase(Locale.US), cond(10.sp, MaterialTheme.colorScheme.primary, 1.4.sp), maxLines = 1)
            }
            if (card.isMatch) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Crest(card.home, card.homeLogo, homeTint, 20.dp, card.sportKey)
                    Spacer(Modifier.width(5.dp))
                    Txt(card.homeAbbr.uppercase(Locale.US), cond(13.sp, MaterialTheme.colorScheme.onSurface, 1.sp), maxLines = 1)
                    Spacer(Modifier.width(8.dp))
                    Txt(
                        if (done && !spoiler) "${card.homeScore ?: "-"} - ${card.awayScore ?: "-"}" else stringResource(R.string.sports_versus),
                        cond(11.sp, if (done) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.muted, 0.8.sp),
                        maxLines = 1,
                        align = TextAlign.Center,
                        modifier = Modifier.width(42.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Txt(
                        (card.awayAbbr ?: teamAbbr(card.away.orEmpty())).uppercase(Locale.US),
                        cond(13.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.sp),
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(5.dp))
                    Crest(card.away.orEmpty(), card.awayLogo, awayTint, 20.dp, card.sportKey)
                }
            } else {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    SportIcon(card.sportKey, 20.dp)
                    Spacer(Modifier.width(6.dp))
                    Txt(card.home.uppercase(Locale.US), cond(13.sp, MaterialTheme.colorScheme.onSurface, 0.8.sp), maxLines = 1)
                    card.subtitle?.let {
                        Spacer(Modifier.width(8.dp))
                        Txt(it, body(11.sp, MaterialTheme.colorScheme.muted), maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.width(180.dp), contentAlignment = Alignment.CenterEnd) {
                ChannelTag(card.channel, done)
            }
        }
    }
}

/** The station a fixture is on. A game off the playlist leaves the cell empty. */
@Composable
private fun ChannelTag(channel: Channel?, done: Boolean) {
    if (channel == null) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        GlyphIcon(Glyph.Play, 12.dp, if (done) MaterialTheme.colorScheme.muted else MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(4.dp))
        Txt(
            channel.name.uppercase(Locale.US),
            cond(10.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.2.sp),
            maxLines = 1,
        )
    }
}

/**
 * A finished game in the results rail. It speaks the same language as the live
 * score lines: league at the top, both club codes and scores, the winner in
 * full cream and the loser dimmed.
 */
@Composable
private fun ResultTile(card: HomeScoreCard, now: Long, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val spoiler = LocalSpoilerFree.current
    val homeScore = card.homeScore?.toIntOrNull()
    val awayScore = card.awayScore?.toIntOrNull()
    val homeWon = homeScore != null && awayScore != null && homeScore > awayScore
    val awayWon = homeScore != null && awayScore != null && awayScore > homeScore
    Focusable(
        modifier = modifier.height(96.dp),
        shape = RoundedCornerShape(Radii.md),
        focusBorder = MaterialTheme.colorScheme.focus,
        background = MaterialTheme.colorScheme.background.copy(alpha = 0.36f),
        scaleTo = FocusScale.card,
        onClick = onClick,
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth().height(18.dp), verticalAlignment = Alignment.CenterVertically) {
                LeagueLogo(card.leagueKey, card.league, 18.dp)
                Spacer(Modifier.width(6.dp))
                Txt(
                    card.league.uppercase(Locale.US),
                    cond(10.sp, MaterialTheme.colorScheme.primary, 1.6.sp),
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Txt(stringResource(R.string.sports_ft), cond(11.sp, MaterialTheme.colorScheme.muted, 1.6.sp), maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
            ResultLine(card.homeAbbr, Spoiler.mask(card.homeScore, spoiler), !spoiler && (homeWon || !awayWon))
            ResultLine(
                card.awayAbbr ?: teamAbbr(card.away.orEmpty()),
                Spoiler.mask(card.awayScore, spoiler),
                !spoiler && (awayWon || !homeWon),
            )
            Spacer(Modifier.weight(1f))
            Txt(
                "${sportDay(card.start, now)}  -  ${sportTime(card.start)}",
                cond(11.sp, MaterialTheme.colorScheme.muted, 1.4.sp),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ResultLine(abbr: String, score: String?, bright: Boolean) {
    Row(Modifier.fillMaxWidth().height(22.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(
            abbr.uppercase(Locale.US),
            cond(13.sp, if (bright) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.muted, 1.sp),
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Txt(
            score ?: "-",
            digits(18.sp, if (bright) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.muted, 0.5.sp),
            maxLines = 1,
        )
    }
}

@Composable
private fun MoreLine(label: String, onClick: () -> Unit) {
    Focusable(
        modifier = Modifier.fillMaxWidth().height(34.dp),
        shape = RoundedCornerShape(Radii.md),
        baseBorder = Color.Transparent,
        focusBorder = MaterialTheme.colorScheme.focus,
        background = MaterialTheme.colorScheme.background.copy(alpha = 0.26f),
        scaleTo = FocusScale.row,
        onClick = onClick,
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt(label.uppercase(Locale.US), cond(12.sp, MaterialTheme.colorScheme.primary, 1.8.sp), maxLines = 1)
            Spacer(Modifier.weight(1f))
            GlyphIcon(Glyph.Arrow, 14.dp, MaterialTheme.colorScheme.primary)
        }
    }
}

/** Sport filter. Null selects everything. */
@Composable
private fun FilterChips(
    options: List<Pair<String, String>>,
    selected: String?,
    allLabel: String,
    sportIcons: Boolean = false,
    onSelect: (String?) -> Unit,
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        contentPadding = PaddingValues(horizontal = Space.xs, vertical = Space.xxs),
    ) {
        item("all") { FilterChip(allLabel, selected == null, null) { onSelect(null) } }
        items(options, key = { "opt:${it.first}" }) { (key, label) ->
            FilterChip(label, selected == key, if (sportIcons) key else null) { onSelect(key) }
        }
    }
}

@Composable
private fun FilterChip(label: String, active: Boolean, sportKey: String?, onClick: () -> Unit) {
    var focused by remember(label) { mutableStateOf(false) }
    Focusable(
        modifier = Modifier.height(34.dp),
        shape = RoundedCornerShape(Radii.pill),
        baseBorder = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.85f) else MaterialTheme.colorScheme.outline,
        focusBorder = MaterialTheme.colorScheme.focus,
        background = when {
            focused -> MaterialTheme.colorScheme.primary
            active -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
            else -> MaterialTheme.colorScheme.background.copy(alpha = 0.3f)
        },
        scaleTo = FocusScale.chip,
        onFocus = { focused = it },
        onClick = onClick,
    ) {
        Row(
            Modifier.fillMaxHeight().padding(start = if (sportKey != null) 6.dp else 12.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (sportKey != null) {
                SportIcon(sportKey, 22.dp)
                Spacer(Modifier.width(6.dp))
            }
            Txt(
                label.uppercase(Locale.US),
                cond(
                    12.sp,
                    when {
                        focused -> MaterialTheme.colorScheme.onPrimary
                        active -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    1.8.sp,
                ),
                maxLines = 1,
            )
        }
    }
}

// ---------------------------------------------------------------- leagues

private val LEAGUE_TILE_HEIGHT = 88.dp

@Composable
private fun LeagueTile(summary: Sports.LeagueSummary, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val live = summary.live > 0
    Focusable(
        modifier = modifier.height(LEAGUE_TILE_HEIGHT),
        shape = RoundedCornerShape(Radii.md),
        focusBorder = MaterialTheme.colorScheme.focus,
        background = MaterialTheme.colorScheme.background.copy(alpha = 0.36f),
        scaleTo = FocusScale.card,
        onClick = onClick,
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LeagueLogo(summary.league.key, summary.league.short, 28.dp)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Txt(summary.league.short.uppercase(Locale.US), cond(14.sp, MaterialTheme.colorScheme.onSurface, 1.2.sp), maxLines = 1)
                    Txt(summary.league.name.uppercase(Locale.US), cond(11.sp, MaterialTheme.colorScheme.muted, 1.1.sp), maxLines = 1)
                }
                if (live) {
                    GlyphIcon(Glyph.Sensors, 11.dp, MaterialTheme.colorScheme.secondary)
                }
            }
            Spacer(Modifier.weight(1f))
            Txt(leagueLine(summary), cond(10.sp, fixtureColor(summary), 1.6.sp), maxLines = 1)
        }
    }
}

@Composable
private fun SeeAllTile(
    label: String,
    sub: String,
    modifier: Modifier = Modifier,
    height: Dp = LEAGUE_TILE_HEIGHT,
    onClick: () -> Unit,
) {
    Focusable(
        modifier = modifier.height(height),
        shape = RoundedCornerShape(Radii.md),
        focusBorder = MaterialTheme.colorScheme.focus,
        background = MaterialTheme.colorScheme.background.copy(alpha = 0.26f),
        scaleTo = FocusScale.card,
        onClick = onClick,
    ) {
        Column(
            Modifier.fillMaxSize().padding(10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            GlyphIcon(Glyph.Arrow, 18.dp, MaterialTheme.colorScheme.primary)
            Column {
                Txt(label, cond(14.sp, MaterialTheme.colorScheme.onSurface, 1.8.sp), maxLines = 1)
                Txt(sub.uppercase(Locale.US), cond(11.sp, MaterialTheme.colorScheme.primary, 1.4.sp), maxLines = 1)
            }
        }
    }
}

@Composable
private fun leagueLine(summary: Sports.LeagueSummary): String = when {
    summary.live > 0 && summary.upcoming > 0 -> stringResource(R.string.sports_league_live_upcoming, summary.live, summary.upcoming)
    summary.live > 0 -> stringResource(R.string.sports_league_live_now, summary.live)
    summary.upcoming > 0 -> stringResource(R.string.sports_league_upcoming, summary.upcoming)
    else -> stringResource(R.string.sports_league_none)
}

@Composable
private fun fixtureColor(summary: Sports.LeagueSummary): Color = when {
    summary.live > 0 -> MaterialTheme.colorScheme.secondary
    summary.upcoming > 0 -> MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.muted
}

@Composable
private fun LeagueDirectory(rows: List<Sports.LeagueSummary>, onLeague: (Sports.LeagueSummary) -> Unit) {
    if (rows.isEmpty()) {
        EmptyPanel(
            title = stringResource(R.string.sports_no_leagues_title),
            message = stringResource(R.string.sports_no_leagues_body),
        )
        return
    }
    val grouped = remember(rows) {
        val order = LinkedHashMap<String, MutableList<Sports.LeagueSummary>>()
        rows.forEach { row -> order.getOrPut(row.league.sportLabel) { mutableListOf() }.add(row) }
        order.toList()
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = Space.xs, end = Space.xs, top = Space.xs, bottom = TvLayout.shelfEndPadding),
        horizontalArrangement = Arrangement.spacedBy(TvLayout.shelfDenseGap),
        verticalArrangement = Arrangement.spacedBy(TvLayout.shelfDenseGap),
    ) {
        grouped.forEachIndexed { index, (sport, list) ->
            if (grouped.size > 1) {
                item(key = "sport-$index-$sport", span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
                    GroupRowHeader(sport, list.size)
                }
            }
            items(list, key = { it.league.key }, contentType = { "league" }) { summary ->
                LeagueTile(summary, Modifier.fillMaxWidth()) { onLeague(summary) }
            }
        }
    }
}

/**
 * One league page: a header band, a strip of the four counts a fan checks,
 * then the headline match, the fixtures by day, the table, the analyst read,
 * players and team news.
 */
@Composable
private fun LeaguePage(
    league: SportsEngine.League,
    state: AppState,
    events: List<SportsEngine.Event>,
    channels: List<Channel>,
    now: Long,
    onBack: () -> Unit,
    onCard: (HomeScoreCard) -> Unit,
    onChannels: () -> Unit,
) {
    val board = state.sportBoards[league.key]
    val failed = state.sportBoardErrors[league.key] != null
    val hasFeed = SportsFeed.hasFeed(league.key)
    // The league is a key too: two leagues with the same inputs must never share one cached card list (M44).
    // Compute off the main thread so 20 s clock ticks never tokenize sports channels during composition.
    var cards by remember(league.key) { mutableStateOf<List<HomeScoreCard>>(emptyList()) }
    LaunchedEffect(league, board, state.homeFixtures, events, now, channels, state.iptvLoading) {
        cards = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val fixtures = board?.matches.orEmpty().map { SportsFeed.Fixture(league, it) } +
                state.homeFixtures.filter { it.league.key == league.key }
            homeScoreCards(
                fixtures, events.filter { it.info.leagueKey == league.key }, now, limit = 40,
                channels = channels, channelsLoading = state.iptvLoading && channels.isEmpty(),
            )
        }
    }
    val live = cards.count { it.state == HomeScoreCard.State.LIVE }
    val onTv = cards.count { it.channel != null }
    val today = cards.count { sportDay(it.start, now) == "TODAY" }
    val next = cards.filter { it.state == HomeScoreCard.State.SOON }.minByOrNull { it.start }
    val backFocus = remember(league.key) { FocusRequester() }
    LaunchedEffect(league.key) {
        delay(120)
        runCatching { backFocus.requestFocus() }
    }

    Row(Modifier.fillMaxWidth().height(68.dp), verticalAlignment = Alignment.CenterVertically) {
        BackButton(onBack, Modifier.focusRequester(backFocus))
        Spacer(Modifier.width(12.dp))
        LeagueLogo(league.key, league.short, 48.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Txt(league.name.uppercase(Locale.US), display(26.sp, MaterialTheme.colorScheme.onSurface, 0.8.sp), maxLines = 1)
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Chip(league.sportLabel, MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Txt(league.region.uppercase(Locale.US), cond(12.sp, MaterialTheme.colorScheme.muted, 1.8.sp), maxLines = 1)
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            if (live > 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlyphIcon(Glyph.Sensors, 13.dp, MaterialTheme.colorScheme.secondary)
                    Spacer(Modifier.width(4.dp))
                    Txt(stringResource(R.string.sports_league_live_now, live), cond(14.sp, MaterialTheme.colorScheme.onSurface, 2.sp), maxLines = 1)
                }
            }
            Txt(stringResource(R.string.sports_on_your_channels, onTv), cond(11.sp, MaterialTheme.colorScheme.muted, 1.6.sp), maxLines = 1)
        }
    }

    // The four counts sit in one band, so the page answers "is it on, when, and where"
    // before the viewer reads a single fixture.
    Row(Modifier.fillMaxWidth().height(44.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        LeagueStat("$live", stringResource(R.string.sports_live), if (live > 0) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.muted, Modifier.weight(1f))
        LeagueStat("$today", stringResource(R.string.sports_stat_today), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
        LeagueStat("${cards.size}", stringResource(R.string.sports_stat_this_week), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
        LeagueStat(
            next?.let { sportTime(it.start) } ?: "-",
            if (next != null) stringResource(R.string.sports_stat_next) else stringResource(R.string.sports_stat_next_match),
            MaterialTheme.colorScheme.primary,
            Modifier.weight(1f),
        )
    }
    Spacer(Modifier.height(TvLayout.contentTopGap))

    val data = board
    if (cards.isEmpty() && data == null && (!hasFeed || failed)) {
        EmptyPanel(
            title = stringResource(R.string.sports_no_league_fixtures_title, league.short),
            message = stringResource(R.string.sports_no_league_fixtures_body, league.name),
            action = if (channels.isNotEmpty()) stringResource(R.string.sports_sports_channels) else null,
            onAction = onChannels,
        )
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(TvLayout.shelfRowSpacing),
        contentPadding = PaddingValues(start = Space.xs, end = Space.xs, top = Space.xxs, bottom = TvLayout.shelfEndPadding),
    ) {
        data?.featured?.let { match ->
            val homeRank = data.standings.firstOrNull { sameTeamName(it.team, match.home.name) }
            val awayRank = data.standings.firstOrNull { sameTeamName(it.team, match.away.name) }
            item("spotlight") {
                Focusable(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(Radii.lg),
                    baseBorder = Color.Transparent,
                    focusBorder = MaterialTheme.colorScheme.focus,
                    background = Color.Transparent,
                    scaleTo = FocusScale.none,
                    onClick = {},
                ) {
                    MatchSpotlight(match, homeRank = homeRank, awayRank = awayRank)
                }
            }
            item("verdict") { VerdictCard(match, data) }
            if (match.predictor != null || match.stats.isNotEmpty()) {
                item("match-stats") {
                    ReadPanel(
                        stringResource(R.string.sports_match_stats),
                        if (match.live) stringResource(R.string.sports_live_tag) else stringResource(R.string.sports_comparison),
                    ) {
                        match.predictor?.let { WinProbabilityBar(match); Spacer(Modifier.height(12.dp)) }
                        if (match.stats.isNotEmpty()) TeamStatsBars(match)
                    }
                }
            }
            if (match.plays.isNotEmpty()) {
                item("plays") {
                    ReadPanel(stringResource(R.string.sports_key_moments), stringResource(R.string.sports_latest_plays)) { KeyMoments(match.plays) }
                }
            }
            if (match.shots.isNotEmpty()) {
                item("shots") {
                    ReadPanel(stringResource(R.string.sports_shot_map), stringResource(R.string.sports_feed_coordinates)) { ShotChart(match) }
                }
            }
            if (match.lineups.isNotEmpty()) {
                item("lineups") { ReadPanel(stringResource(R.string.sports_lineups)) { LineupsBlock(match) } }
            }
            if (match.h2h.isNotEmpty()) {
                item("h2h") {
                    ReadPanel(
                        stringResource(R.string.sports_head_to_head),
                        stringResource(R.string.sports_last_meetings, match.h2h.size.coerceAtMost(5)),
                    ) { H2HBlock(match) }
                }
            }
            match.gameInfo?.let { info ->
                item("game-info") { ReadPanel(stringResource(R.string.sports_game_info)) { GameInfoBlock(info) } }
            }
        }

        if (cards.isNotEmpty()) {
            item("games-h") {
                SectionHead(
                    stringResource(R.string.sports_section_fixtures),
                    stringResource(R.string.sports_this_week_count, cards.size),
                    stringResource(R.string.sports_channels_action),
                    onChannels,
                )
            }
            cards.groupBy {
                if (it.state == HomeScoreCard.State.LIVE) LIVE_DAY_KEY else sportDay(it.start, now)
            }.forEach { (day, list) ->
                item("gday-$day") {
                    DayHeader(if (day == LIVE_DAY_KEY) stringResource(R.string.sports_live_now) else day, list.size)
                }
                items(list, key = { "g-${it.key}" }) { card -> FixtureLine(card, now) { onCard(card) } }
            }
        }

        when {
            data != null -> {
                val featured = data.featured
                val insights = SportsAnalyst.insights(data).filter { it.title !in setOf("HEAD TO HEAD", "VERDICT", "MARKET", "RECENT FORM", "TABLE", "TEAM NEWS") }
                if (data.standings.isNotEmpty()) {
                    item("table") {
                        ReadPanel(
                            stringResource(R.string.sports_standings),
                            stringResource(R.string.sports_teams_count, data.standings.size),
                        ) {
                            StandingsTable(
                                data.standings.take(12),
                                highlight = setOfNotNull(featured?.home?.name, featured?.away?.name),
                            )
                        }
                    }
                }
                if (insights.isNotEmpty()) {
                    item("insights") {
                        ReadPanel(stringResource(R.string.sports_analysis_notes)) { insights.forEach { InsightLine(it) } }
                    }
                }
                featured?.players?.takeIf { it.isNotEmpty() }?.let { players ->
                    item("players") { ReadPanel(stringResource(R.string.sports_key_players)) { PlayersStrip(players.take(6)) } }
                }
                featured?.injuries?.takeIf { it.isNotEmpty() }?.let { injuries ->
                    item("injuries") {
                        ReadPanel(stringResource(R.string.sports_team_news)) { injuries.take(6).forEach { InjuryLine(it) } }
                    }
                }
                item("freshness") { DataFreshness(data.updated, Modifier.padding(top = 6.dp)) }
            }
            hasFeed && failed -> item("feed-error") {
                FeedNote(stringResource(R.string.sports_feed_unavailable))
            }
            hasFeed -> item("feed-loading") { FeedNote(stringResource(R.string.sports_loading_standings)) }
        }
    }
}

/** One count in the league header band: the number, then the label. */
@Composable
private fun LeagueStat(value: String, label: String, tint: Color, modifier: Modifier = Modifier) {
    Row(
        modifier
            .height(44.dp)
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(Radii.md))
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(value, digits(20.sp, tint, 0.5.sp), maxLines = 1)
        Spacer(Modifier.width(6.dp))
        Txt(label.uppercase(Locale.US), cond(10.sp, MaterialTheme.colorScheme.muted, 1.6.sp), maxLines = 1)
    }
}

private val TEAM_NON_ALNUM = Regex("[^a-z0-9]+")
private val TEAM_STOP = setOf("the", "and", "fc", "club", "sc", "afc", "cf")

internal fun sameTeamName(a: String, b: String): Boolean {
    fun tokens(s: String) = s.lowercase(Locale.US).split(TEAM_NON_ALNUM)
        .filter { it.length > 2 && it !in TEAM_STOP }.toSet()
    val aa = tokens(a)
    val bb = tokens(b)
    // Both sides need a real word: an empty set is "contained" in every set, so a
    // name with no long word used to match every team (H53).
    return aa.isNotEmpty() && bb.isNotEmpty() && (aa == bb || aa.containsAll(bb) || bb.containsAll(aa))
}

/** A read-only block. It takes focus so the D-pad can scroll the page to it. */
@Composable
private fun ReadPanel(title: String, trailing: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Focusable(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Radii.lg),
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        background = MaterialTheme.colorScheme.background.copy(alpha = 0.34f),
        scaleTo = FocusScale.none,
        onClick = {},
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(3.dp).height(14.dp).background(MaterialTheme.colorScheme.primary))
                Spacer(Modifier.width(8.dp))
                Txt(title.uppercase(Locale.US), cond(16.sp, MaterialTheme.colorScheme.onSurface, 3.sp), maxLines = 1)
                if (trailing != null) {
                    Spacer(Modifier.width(8.dp))
                    Txt(trailing.uppercase(Locale.US), cond(10.sp, MaterialTheme.colorScheme.muted, 1.6.sp), maxLines = 1)
                }
            }
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}
