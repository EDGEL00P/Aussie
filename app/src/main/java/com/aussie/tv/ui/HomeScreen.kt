package com.aussie.tv.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.aussie.tv.R
import com.aussie.tv.data.AppEntry
import com.aussie.tv.data.AppShelfCodec
import com.aussie.tv.data.AppShelfStore
import com.aussie.tv.data.AppsRepository
import com.aussie.tv.data.AppState
import com.aussie.tv.data.Channel
import com.aussie.tv.data.OnDemandStore
import com.aussie.tv.data.PlayRequest
import com.aussie.tv.data.PlaybackStore
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.Program
import com.aussie.tv.data.Reminder
import com.aussie.tv.data.Sports
import com.aussie.tv.data.TmdbCard
import com.aussie.tv.data.TmdbShelves
import com.aussie.tv.data.hhmm
import com.aussie.tv.data.toPlayRequest
import com.aussie.tv.data.weatherText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * Home follows the Android TV "immersive list" pattern: a spotlight at the top
 * describes whatever card has focus, and the rows below stay image-led and
 * uniform. Rows are ordered by how often they are the reason the TV is on:
 * resume, live sport, own channels, then reminders.
 */

/** Card size shared by every row, so the grid reads as one system. 16:9. */
private val CARD_W = 240.dp
private val CARD_H = 135.dp
private val CARD_GAP = TvLayout.shelfCardGap
private val CARD_SHAPE = RoundedCornerShape(Radii.lg)
private val CARD_SCALE = 1.04f

/** What the spotlight shows for the focused card. */
private data class Spot(
    val kicker: String,
    val title: String,
    val meta: String = "",
    val body: String = "",
    val image: String? = null,
    val channel: Channel? = null,
    val progress: Float? = null,
    val live: Boolean = false,
)

private data class ResumeTitle(val card: TmdbCard, val progress: Float?, val note: String?)

private class SpotState {
    var current: Spot? by mutableStateOf(null)
}

/** Isolates spotlight recomposition from the rows: only this reads [SpotState.current]. */
@Composable
private fun SpotlightBlock(
    spotState: SpotState,
    idle: Spot,
    status: String?,
    onCategories: (() -> Unit)?,
) {
    Spotlight(spot = spotState.current ?: idle, status = status, onCategories = onCategories)
}

@Composable
fun HomeScreen(
    state: AppState,
    prefs: Prefs,
    onTab: (Tab) -> Unit,
    onWeather: () -> Unit,
    onOpenShelf: (String) -> Unit,
    onPlay: (PlayRequest) -> Unit,
    onOpenTitle: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val channels = state.iptv?.channels.orEmpty()

    // One ticker for the whole screen, so every card shows the same minute.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(20_000)
            now = System.currentTimeMillis()
        }
    }
    // Scores need no playlist, so the row shows on a bare install.
    LaunchedEffect(Unit) {
        state.loadHomeFixtures()
        while (true) {
            delay(180_000)
            state.loadHomeFixtures()
        }
    }
    // New guide leagues get their scoreboards now, not at the next poll.
    val guideLeagueKeys = remember(state.sportsEvents) {
        state.sportsEvents.mapNotNull { it.info.leagueKey }.toSet()
    }
    LaunchedEffect(guideLeagueKeys) {
        if (guideLeagueKeys.isNotEmpty()) state.loadHomeFixtures()
    }
    // The guide names what is on each channel and lends live scores a channel.
    LaunchedEffect(state.iptv) {
        val iptv = state.iptv
        if (iptv != null && iptv.channels.isNotEmpty() &&
            state.guide.isEmpty() && !state.guideLoading
        ) {
            state.loadGuide(prefs, iptv, iptv.channels)
        }
    }

    val guideById = remember(state.guide) { state.guide.associate { it.channel.id to it.programs } }
    fun nowOn(channel: Channel): Program? =
        guideById[channel.id]?.firstOrNull { now >= it.start && now < it.stop }
    fun nextOn(channel: Channel): Program? =
        guideById[channel.id]?.firstOrNull { it.start >= now }

    // ---- Row data -------------------------------------------------------

    val odStore = remember { OnDemandStore(context.applicationContext) }
    val playback = remember { PlaybackStore(context.applicationContext) }
    val playerOpen = state.player != null
    var resumeTitles by remember { mutableStateOf<List<ResumeTitle>>(emptyList()) }
    LaunchedEffect(odStore.version, playerOpen) {
        resumeTitles = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            odStore.recents()
                .filter { it.id.startsWith("tm:") }
                .mapNotNull { recent ->
                    val card = odStore.card(recent.id) ?: return@mapNotNull null
                    val progress = progressOf(playback, recent.playKey)
                    val episode = lastEpisodeOf(recent.playKey)
                    if (progress == null && !(card.type == "tv" && recent.playKey != null)) return@mapNotNull null
                    ResumeTitle(card, progress, episode?.let { "S${it.first} E${it.second}" })
                }
                .take(12)
        }
    }
    val lastChannel = remember(channels, state.lastLiveChannelId) { state.channel(state.lastLiveChannelId) }

    var scores by remember { mutableStateOf<List<HomeScoreCard>>(emptyList()) }
    LaunchedEffect(state.homeFixtures, state.sportsEvents, channels, state.iptvLoading, now) {
        val fixtures = state.homeFixtures
        val events = state.sportsEvents
        val loading = state.iptvLoading && channels.isEmpty()
        scores = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            homeScoreCards(fixtures, events, now = now, limit = 24, channels = channels, channelsLoading = loading)
        }
    }
    val liveScores = remember(scores) { scores.filter { it.state == HomeScoreCard.State.LIVE } }
    val nextScores = remember(scores) { scores.filter { it.state != HomeScoreCard.State.LIVE } }
    val sportsChannels = state.sportsChannels
    val heroScore = liveScores.firstOrNull { it.channel != null && it.isMatch }
        ?: liveScores.firstOrNull { it.isMatch }
        ?: nextScores.firstOrNull { it.channel != null && it.isMatch }
        ?: nextScores.firstOrNull { it.isMatch }
    val heroBoard = heroScore?.leagueKey?.let { state.sportBoards[it] }
    val heroMatch = heroBoard?.featured

    val favourites = remember(channels, state.favouriteChannels) {
        val byId = channels.associateBy { it.id }
        state.favouriteChannels.sorted().mapNotNull { byId[it] }
    }
    // With no favourites yet, show channels the guide knows something about,
    // so the row is never a random slice of the playlist.
    val onNow = remember(channels, guideById, favourites) {
        if (favourites.isNotEmpty()) emptyList()
        else channels.filter { guideById[it.id]?.isNotEmpty() == true }.take(16)
            .ifEmpty { channels.take(12) }
    }

    val reminderVersion by state.reminders.version.collectAsState()
    val upcoming = remember(reminderVersion, now, state.profile) {
        state.reminders.all().filter { it.stop > now }.take(12)
    }

    // ---- Spotlight ------------------------------------------------------

    val spotState = remember { SpotState() }
    // The categories dropdown stays closed until the viewer asks for it.
    var categoriesOpen by remember { mutableStateOf(false) }
    val liveGames = liveScores.size
    val todayReminders = upcoming.count { it.start - now < 12 * 3_600_000L }
    val idle = remember(state.profile, state.weather, liveGames, todayReminders, channels.size, now / 600_000L) {
        idleSpot(state, liveGames, todayReminders, channels.size)
    }
    val status: String? = when {
        !prefs.hasIptv -> null
        state.iptvLoading && state.iptv == null -> "LOADING CHANNELS..."
        state.guideLoading && state.guide.isEmpty() && channels.isNotEmpty() -> "LOADING PROGRAMME GUIDE..."
        else -> null
    }

    // Off by default: the toggle in Options > General adds the button to the billboard.
    val openCategories: (() -> Unit)? = if (prefs.homeCategories) {
        { categoriesOpen = true }
    } else {
        null
    }
    val homeContext = LocalContext.current
    val shelf by AppShelfStore.state.collectAsState()
    LaunchedEffect(Unit) { AppShelfStore.ensureLoaded(homeContext) }
    val pinnedApps = remember(state.apps, shelf) { shelf.pinnedEntries(state.apps) }
    var pinnedMenu by remember { mutableStateOf<AppEntry?>(null) }

    Column(modifier) {
        SpotlightBlock(
            spotState = spotState,
            idle = idle,
            status = status,
            onCategories = openCategories,
        )

        LazyColumn(
            Modifier
                .fillMaxSize()
                .onFocusChanged { if (!it.hasFocus) spotState.current = null },
            // No gap between items: each row's own header padding is the separation.
            contentPadding = PaddingValues(bottom = TvLayout.shelfEndPadding),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            val playlistFailed = prefs.hasIptv && state.iptvError != null && channels.isEmpty() && !state.iptvLoading
            if (playlistFailed) {
                item(key = "notice") {
                    NoticeBar(
                        title = "Playlist unavailable",
                        message = state.iptvError.orEmpty(),
                        action = "Try again",
                        onAction = { scope.launch { state.loadIptv(prefs, force = true) } },
                    )
                }
            }

            if (pinnedApps.isNotEmpty()) {
                homeRow("pinned-apps", "Pinned apps", "${pinnedApps.size}", onOpen = { onTab(Tab.Apps) }) {
                    items(pinnedApps, key = { "pin:" + it.packageName }) { app ->
                        AppTile(
                            entry = app,
                            modifier = Modifier
                                .width(156.dp)
                                .spotOn {
                                    spotState.current = Spot("APP", app.label, "Pinned to Home  ·  Hold OK or Menu for options")
                                },
                            onLongClick = { pinnedMenu = app },
                        ) {
                            AppsRepository.launch(homeContext, app)
                        }
                    }
                    item(key = "all-apps") {
                        ActionCard(Glyph.Apps, "All apps", "Folders, search & weather") { onTab(Tab.Apps) }
                    }
                }
            }

            if (lastChannel != null || resumeTitles.isNotEmpty()) {
                homeRow("continue", "Continue watching", null, onOpen = { onTab(Tab.Cinema) }) {
                    if (lastChannel != null) {
                        item(key = "last") {
                            val program = nowOn(lastChannel)
                            ChannelCard(
                                lastChannel, program, now, badge = "RESUME",
                                modifier = Modifier.spotOn { spotState.current = channelSpot(lastChannel, program, nextOn(lastChannel), now, "LAST WATCHED") },
                            ) { onPlay(lastChannel.toPlayRequest()) }
                        }
                    }
                    items(resumeTitles, key = { it.card.key }) { title ->
                        ArtCard(
                            image = title.card.backdrop ?: title.card.poster,
                            label = title.card.title,
                            badge = title.note,
                            progress = title.progress,
                            modifier = Modifier.spotOn {
                                spotState.current = Spot(
                                    kicker = if (title.card.type == "tv") "SERIES - RESUME" else "FILM - RESUME",
                                    title = title.card.title,
                                    meta = listOfNotNull(
                                        title.note,
                                        title.card.year.takeIf { it.isNotBlank() },
                                        title.card.ratingLabel,
                                        title.progress?.let { "${(it * 100).toInt()}% watched" },
                                    ).joinToString("  -  "),
                                    body = title.card.overview,
                                    image = title.card.backdrop ?: title.card.poster,
                                    progress = title.progress,
                                )
                            },
                        ) { onOpenTitle(title.card.key) }
                    }
                }
            }

            if (heroBoard != null && heroMatch != null) {
                item(key = "sports-analysis") {
                    Box(Modifier.fillMaxWidth()) {
                        AnalystDesk(heroMatch, heroBoard, now, compact = true)
                    }
                }
            }

            if (liveScores.isNotEmpty()) {
                homeRow("sport-live", "Live sport", "$liveGames live", onOpen = { onTab(Tab.Sports) }) {
                    items(liveScores, key = { it.key }) { card ->
                        Box(Modifier.spotOn { spotState.current = scoreSpot(card, now) }) {
                            ScoreBug(card, now, Modifier.width(CARD_W), height = CARD_H) {
                                val channel = card.channel
                                if (channel != null) onPlay(channel.toPlayRequest()) else onTab(Tab.Sports)
                            }
                        }
                    }
                    if (nextScores.isEmpty()) {
                        item(key = "sports-hub") {
                            ActionCard(Glyph.Trophy, "Sports hub", "Leagues, tables and fixtures", Modifier.spotOn {
                                spotState.current = Spot("SPORTS", "Sports hub", "Every league, fixture and sports channel")
                            }) { onTab(Tab.Sports) }
                        }
                    }
                }
            }
            if (nextScores.isNotEmpty()) {
                homeRow("sport", "Sport", "${nextScores.size} fixtures", onOpen = { onTab(Tab.Sports) }) {
                    items(nextScores, key = { it.key }) { card ->
                        Box(Modifier.spotOn { spotState.current = scoreSpot(card, now) }) {
                            ScoreBug(card, now, Modifier.width(CARD_W), height = CARD_H) {
                                val channel = card.channel
                                if (channel != null) onPlay(channel.toPlayRequest()) else onTab(Tab.Sports)
                            }
                        }
                    }
                    item(key = "sports-hub") {
                        ActionCard(Glyph.Trophy, "Sports hub", "Leagues, tables and fixtures", Modifier.spotOn {
                            spotState.current = Spot("SPORTS", "Sports hub", "Every league, fixture and sports channel")
                        }) { onTab(Tab.Sports) }
                    }
                }
            } else if (liveScores.isEmpty() && sportsChannels.isNotEmpty()) {
                homeRow("sport", "Sports channels", "${sportsChannels.size}", onOpen = { onTab(Tab.Sports) }) {
                    items(sportsChannels.take(14), key = { "s:" + it.id }) { channel ->
                        val program = nowOn(channel)
                        ChannelCard(channel, program, now, modifier = Modifier.spotOn {
                            spotState.current = channelSpot(channel, program, nextOn(channel), now)
                        }) { onPlay(channel.toPlayRequest()) }
                    }
                    item(key = "sports-hub") {
                        ActionCard(Glyph.Trophy, "Sports hub", "Leagues, tables and fixtures") { onTab(Tab.Sports) }
                    }
                }
            }

            val mine = favourites.ifEmpty { onNow }
            if (mine.isNotEmpty()) {
                homeRow(
                    "channels",
                    if (favourites.isNotEmpty()) "Favourite channels" else "On now",
                    if (favourites.isNotEmpty()) "${favourites.size} favourites" else "${channels.size} channels",
                    onOpen = { onTab(Tab.Live) },
                ) {
                    items(mine.take(20), key = { "c:" + it.id }) { channel ->
                        val program = nowOn(channel)
                        ChannelCard(channel, program, now, favourite = channel.id in state.favouriteChannels, modifier = Modifier.spotOn {
                            spotState.current = channelSpot(channel, program, nextOn(channel), now)
                        }) { onPlay(channel.toPlayRequest()) }
                    }
                    item(key = "guide") {
                        ActionCard(Glyph.Live, "Live TV", if (favourites.isEmpty()) "Favourite a channel to pin it here" else "Full guide", Modifier.spotOn {
                            spotState.current = Spot(
                                "LIVE TV", "Full guide",
                                if (favourites.isEmpty()) "Favourite a channel in Live TV to pin it here" else "Every channel, now and next",
                            )
                        }) { onTab(Tab.Live) }
                    }
                }
            }

            if (upcoming.isNotEmpty()) {
                homeRow("reminders", "Coming up", "${upcoming.size} reminders", onOpen = { onTab(Tab.Live) }) {
                    items(upcoming, key = { it.key }) { reminder ->
                        ReminderCard(reminder, now, Modifier.spotOn {
                            val started = now >= reminder.start
                            spotState.current = Spot(
                                kicker = if (started) "ON NOW - REMINDER" else "REMINDER - ${dayLabel(reminder.start, now)} ${hhmm(reminder.start)}",
                                title = reminder.title,
                                meta = "${reminder.channelName}  -  ${hhmm(reminder.start)} - ${hhmm(reminder.stop)}",
                                channel = state.channel(reminder.channelId),
                                live = started,
                            )
                        }) {
                            state.channel(reminder.channelId)?.let { onPlay(it.toPlayRequest()) }
                        }
                    }
                }
            }

            if (!prefs.hasIptv) {
                homeRow("start", "Get started", null, onOpen = { onTab(Tab.Options) }) {
                    item(key = "setup") {
                        ActionCard(Glyph.Options, "Add a playlist", "M3U or Xtream Codes", Modifier.spotOn {
                            spotState.current = Spot("SETUP", "Add your IPTV playlist", "Live channels, the guide and your favourites start here")
                        }) { onTab(Tab.Options) }
                    }
                    item(key = "yt") {
                        ActionCard(Glyph.Broadcast, "YouTube", "Search, browse and watch") { onTab(Tab.Broadcast) }
                    }
                    item(key = "wx") {
                        ActionCard(Glyph.Weather, "Weather", "Forecast and live radar") { onWeather() }
                    }
                }
            }
        }
    }

    if (categoriesOpen) {
        CategoryDialog(
            onDismiss = { categoriesOpen = false },
            onPick = { key ->
                categoriesOpen = false
                onOpenShelf(key)
            },
        )
    }

    pinnedMenu?.let { app ->
        DialogFrame(onDismiss = { pinnedMenu = null }, width = 440.dp) {
            Txt(app.label, display(22.sp), maxLines = 1)
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(
                    stringResource(R.string.action_open),
                    {
                        pinnedMenu = null
                        AppsRepository.launch(homeContext, app)
                    },
                    Modifier.fillMaxWidth(),
                    glyph = Glyph.Play,
                )
                GhostButton(
                    stringResource(R.string.tile_unpin_home),
                    {
                        AppShelfStore.update(homeContext) { AppShelfCodec.togglePinned(it, app.packageName) }
                        pinnedMenu = null
                    },
                    Modifier.fillMaxWidth(),
                    glyph = Glyph.Close,
                )
            }
        }
    }
}

/** The button on the billboard that opens the categories list. */
@Composable
private fun CategoryButton(onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Focusable(
        modifier = Modifier.height(34.dp),
        shape = RoundedCornerShape(Radii.sm),
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.onSurface,
        background = MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
        scaleTo = 1.05f,
        onFocus = { focused = it },
        onClick = onClick,
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlyphIcon(Glyph.Cinema, 13.dp, if (focused) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Txt(
                "Categories",
                cond(12.sp, if (focused) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant, 1.4.sp),
                maxLines = 1,
            )
            Spacer(Modifier.width(6.dp))
            GlyphIcon(Glyph.Down, 10.dp, if (focused) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.muted)
        }
    }
}

/** A TV row header as a real button: focusable title that opens the section. */
@Composable
private fun RowHeaderButton(
    title: String,
    count: String?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val tint = when {
        focused -> MaterialTheme.colorScheme.background
        else -> MaterialTheme.colorScheme.onSurface
    }
    val sub = when {
        focused -> MaterialTheme.colorScheme.background.copy(alpha = 0.72f)
        else -> MaterialTheme.colorScheme.muted
    }
    val body: @Composable () -> Unit = {
        Row(
            Modifier.height(26.dp).padding(end = if (onClick != null) 8.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .width(3.dp)
                    .height(12.dp)
                    .background(if (focused) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
            )
            Spacer(Modifier.width(8.dp))
            Txt(title.uppercase(), cond(13.sp, tint, 1.6.sp), maxLines = 1)
            if (count != null) {
                Spacer(Modifier.width(8.dp))
                Txt(
                    count.uppercase(),
                    slab(10.sp, sub, 1.4.sp),
                    maxLines = 1,
                    modifier = Modifier.padding(bottom = 1.dp),
                )
            }
            if (onClick != null) {
                Spacer(Modifier.width(8.dp))
                GlyphIcon(Glyph.ChevronRight, 11.dp, if (focused) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(4.dp))
                Txt("SEE ALL", slab(9.sp, if (focused) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.primary, 1.4.sp), maxLines = 1)
            }
        }
    }
    if (onClick == null) {
        Box(modifier) { body() }
    } else {
        Focusable(
            modifier = modifier,
            shape = RoundedCornerShape(Radii.sm),
            baseBorder = Color.Transparent,
            focusBorder = MaterialTheme.colorScheme.onSurface,
            background = if (focused) MaterialTheme.colorScheme.onSurface else Color.Transparent,
            scaleTo = 1.02f,
            onFocus = { focused = it },
            onClick = onClick,
        ) { body() }
    }
}

/**
 * The Home categories dropdown. It lists only the collections On Demand already
 * shows (Top Picks, channels, holidays, genres...), so a pick lands on that
 * collection's full grid. There are no addon lists here to clutter it.
 */
@Composable
private fun CategoryDialog(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var type by remember { mutableStateOf("movie") }
    val shelves = remember(type) { TmdbShelves.shelves(type) }
    DialogFrame(onDismiss = onDismiss, width = 760.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt("CATEGORIES", display(22.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp), maxLines = 1)
            Spacer(Modifier.weight(1f))
            SegmentBar(
                options = listOf("movies", "tv shows"),
                selected = if (type == "tv") "tv shows" else "movies",
                onSelect = { type = if (it == "tv shows") "tv" else "movie" },
            )
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
            shelves.groupBy { it.section }.forEach { (section, rows) ->
                if (section.isNotEmpty()) {
                    Txt(section.uppercase(), slab(11.sp, MaterialTheme.colorScheme.primary, 2.4.sp), maxLines = 1)
                    Spacer(Modifier.height(6.dp))
                }
                rows.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { shelf ->
                            CategoryItem(shelf.title, Modifier.weight(1f)) { onPick(shelf.key) }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(6.dp))
                }
                Spacer(Modifier.height(6.dp))
            }
        }
        Spacer(Modifier.height(10.dp))
        GhostButton("Close", onDismiss, glyph = Glyph.Close)
    }
}

@Composable
private fun CategoryItem(title: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Focusable(
        modifier = modifier.height(40.dp),
        shape = RoundedCornerShape(Radii.sm),
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = Color.Transparent,
        background = if (focused) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.background.copy(alpha = 0.5f),
        scaleTo = 1.02f,
        onFocus = { focused = it },
        onClick = onClick,
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt(
                title,
                cond(12.sp, if (focused) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface, 0.8.sp),
                Modifier.weight(1f),
                maxLines = 1,
            )
            GlyphIcon(Glyph.ChevronRight, 12.dp, if (focused) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.muted)
        }
    }
}

// ---- Layout helpers ------------------------------------------------------

/** Reports focus anywhere inside a card, without touching the card itself. */
private fun Modifier.spotOn(onSpot: () -> Unit): Modifier =
    onFocusChanged { if (it.hasFocus) onSpot() }

private fun LazyListScope.homeRow(
    key: String,
    title: String,
    count: String?,
    onOpen: (() -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    item(key = key) {
        Column {
            RowHeaderButton(
                title = title,
                count = count,
                onClick = onOpen,
                modifier = Modifier.padding(top = TvLayout.shelfTopPadding, bottom = TvLayout.shelfTopPadding),
            )
            LazyRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CARD_GAP),
                contentPadding = PaddingValues(top = TvLayout.shelfTopPadding, bottom = TvLayout.shelfBottomPadding),
                verticalAlignment = Alignment.Top,
                content = content,
            )
        }
    }
}

// ---- Spotlight -----------------------------------------------------------

@Composable
private fun Spotlight(spot: Spot, status: String?, onCategories: (() -> Unit)? = null) {
    // Stable billboard height so focus changes never shift rows vertically, and
    // CategoryButton sits outside Crossfade so idle updates never drop its focus.
    Box(
        Modifier
            .fillMaxWidth()
            .height(108.dp)
            .clip(RoundedCornerShape(Radii.lg))
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Crossfade(targetState = spot, animationSpec = tween(180), label = "spotlight") { s ->
            val hasArt = s.image != null || s.channel != null
            Box(Modifier.fillMaxSize()) {
                if (s.image != null) {
                    RemoteImage(s.image, s.title, Modifier.fillMaxSize(), ContentScale.Crop)
                } else if (s.channel != null) {
                    ChannelLogo(s.channel, Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
                } else {
                    // Idle state: a soft accent wash so the billboard feels grounded.
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.linearGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
                                    MaterialTheme.colorScheme.background.copy(alpha = 0.0f),
                                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.06f),
                                ),
                            ),
                        ),
                    )
                }
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = if (hasArt) 0.28f else 0.10f)))
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.horizontalGradient(
                            0f to MaterialTheme.colorScheme.background.copy(alpha = 0.92f),
                            0.45f to MaterialTheme.colorScheme.background.copy(alpha = 0.58f),
                            1f to MaterialTheme.colorScheme.background.copy(alpha = if (hasArt) 0.10f else 0.28f),
                        ),
                    ),
                )
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.40f to Color.Transparent,
                            1f to MaterialTheme.colorScheme.background.copy(alpha = 0.88f),
                        ),
                    ),
                )
                // The card already sits inside Root's safe frame, so its copy takes a
                // card inset. pagePadding() here was a second frame and put the copy
                // 64 dp in from the screen edge, while every row below starts at 32 dp.
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(if (onCategories != null) 0.78f else 1f),
                    ) {
                        if (s.live) {
                            GlyphIcon(Glyph.Sensors, 10.dp, MaterialTheme.colorScheme.secondary)
                            Spacer(Modifier.width(6.dp))
                        }
                        Txt(s.kicker, slab(9.sp, if (s.live) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary, 1.6.sp), maxLines = 1)
                    }
                    Spacer(Modifier.height(6.dp))
                    Txt(
                        s.title,
                        display(26.sp, MaterialTheme.colorScheme.onSurface, 0.2.sp),
                        maxLines = 1,
                        modifier = Modifier.fillMaxWidth(0.72f),
                    )
                    if (s.meta.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Txt(
                            s.meta,
                            cond(12.sp, MaterialTheme.colorScheme.onSurfaceVariant, 0.4.sp),
                            maxLines = 1,
                            modifier = Modifier.fillMaxWidth(0.72f),
                        )
                    }
                    if (s.body.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Txt(
                            s.body,
                            body(12.sp, MaterialTheme.colorScheme.muted),
                            maxLines = 1,
                            modifier = Modifier.fillMaxWidth(0.58f),
                        )
                    }
                    val progress = s.progress
                    if (progress != null) {
                        Spacer(Modifier.height(8.dp))
                        Box(Modifier.width(180.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.18f))) {
                            Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(if (s.live) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary))
                        }
                    }
                    if (status != null && !hasArt) {
                        Spacer(Modifier.height(6.dp))
                        Txt(status, slab(9.sp, MaterialTheme.colorScheme.primary, 1.6.sp), maxLines = 1)
                    }
                }
            }
        }
        if (onCategories != null) {
            Box(Modifier.align(Alignment.TopEnd).padding(14.dp)) {
                CategoryButton(onCategories)
            }
        }
    }
}

private val HOME_DATE_FMT = java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM", java.util.Locale.US)
private val HOME_DAY_FMT = java.time.format.DateTimeFormatter.ofPattern("EEE", java.util.Locale.US)

private fun idleSpot(state: AppState, liveGames: Int, reminders: Int, channels: Int): Spot {
    val nowZoned = java.time.ZonedDateTime.now()
    val hour = nowZoned.hour
    val greeting = when (hour) {
        in 5..11 -> "Good morning"
        in 12..17 -> "Good afternoon"
        else -> "Good evening"
    }
    val name = state.profile.name.trim().takeIf { it.isNotBlank() && !it.equals("main", true) }
    val weather = state.weather?.let { "${it.temp} C ${weatherText(it.code).lowercase()} in ${it.place}" }
    val facts = listOfNotNull(
        liveGames.takeIf { it > 0 }?.let { "$it live ${if (it == 1) "game" else "games"}" },
        reminders.takeIf { it > 0 }?.let { "$it ${if (it == 1) "reminder" else "reminders"} today" },
        channels.takeIf { it > 0 }?.let { "$it channels" },
    )
    return Spot(
        kicker = HOME_DATE_FMT.format(nowZoned).uppercase(java.util.Locale.US),
        title = if (name != null) "$greeting, $name" else greeting,
        meta = listOfNotNull(weather?.replaceFirstChar { it.uppercase() }, facts.joinToString("  -  ").ifBlank { null })
            .joinToString("  -  "),
    )
}

private fun channelSpot(channel: Channel, program: Program?, next: Program?, now: Long, kicker: String? = null): Spot {
    val progress = program?.let { ((now - it.start).toFloat() / (it.stop - it.start).coerceAtLeast(1)).coerceIn(0f, 1f) }
    val left = program?.let { ((it.stop - now) / 60_000L).coerceAtLeast(1L) }
    return Spot(
        kicker = (kicker ?: "LIVE") + " - " + channel.name.uppercase(),
        title = program?.title ?: channel.name,
        meta = listOfNotNull(
            program?.let { "${hhmm(it.start)} - ${hhmm(it.stop)}" },
            left?.let { "$it min left" },
            next?.let { "Next ${hhmm(it.start)} ${it.title}" },
            if (program == null) channel.group else null,
        ).joinToString("  -  "),
        body = program?.let { it.subTitle.ifBlank { it.description } }.orEmpty(),
        channel = channel,
        progress = progress,
        live = true,
    )
}

private fun scoreSpot(card: HomeScoreCard, now: Long): Spot {
    val live = card.state == HomeScoreCard.State.LIVE
    val title = if (card.away != null) "${card.home} v ${card.away}" else card.home
    val score = if (card.homeScore != null && card.awayScore != null) "${card.homeScore} - ${card.awayScore}" else null
    val stateLabel = when (card.state) {
        HomeScoreCard.State.LIVE -> "LIVE"
        HomeScoreCard.State.SOON -> "${dayLabel(card.start, now)} ${hhmm(card.start)}"
        HomeScoreCard.State.DONE -> "FULL TIME"
    }
    return Spot(
        kicker = "${card.league.uppercase()} - $stateLabel",
        title = title,
        meta = listOfNotNull(
            score,
            listOf(card.clock, card.phase).filter { it.isNotBlank() }.joinToString(" ").ifBlank { null },
            card.channel?.let { "On ${it.name}" } ?: "Open Sports hub",
        ).joinToString("  -  "),
        body = card.subtitle.orEmpty(),
        channel = card.channel,
        progress = if (live) liveProgress(card, now) else null,
        live = live,
    )
}

// ---- Cards ---------------------------------------------------------------

@Composable
private fun ChannelCard(
    channel: Channel,
    program: Program?,
    now: Long,
    modifier: Modifier = Modifier,
    badge: String? = null,
    favourite: Boolean = false,
    onClick: () -> Unit,
) {
    Focusable(
        modifier = modifier.width(CARD_W).height(CARD_H),
        shape = CARD_SHAPE,
        baseBorder = Color.White.copy(alpha = 0.08f),
        focusBorder = Color.White.copy(alpha = 0.92f),
        scaleTo = CARD_SCALE,
        onClick = onClick,
    ) {
        ChannelLogo(channel, Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to Color.Transparent, 0.5f to Color.Transparent, 1f to MaterialTheme.colorScheme.background.copy(alpha = 0.95f)),
            ),
        )
        Row(Modifier.align(Alignment.TopStart).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (badge != null) {
                Chip(badge, MaterialTheme.colorScheme.primary)
            } else {
                IconLabel(Glyph.Sensors, "LIVE", slab(10.sp, MaterialTheme.colorScheme.secondary, 1.6.sp), MaterialTheme.colorScheme.secondary, iconSize = 9.dp)
            }
            if (favourite) {
                Spacer(Modifier.width(6.dp))
                GlyphIcon(Glyph.Star, 11.dp, MaterialTheme.colorScheme.primary)
            }
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
            val bug = LocalLiveBugs.current[channel.id]
            if (bug != null) {
                BroadcastBug(bug, BugSize.Small, Modifier.fillMaxWidth().padding(horizontal = 6.dp), fill = true)
            } else {
                Txt(
                    program?.title ?: channel.name,
                    cond(13.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp),
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 9.dp),
                )
            }
            Spacer(Modifier.height(5.dp))
            val fraction = program?.let { ((now - it.start).toFloat() / (it.stop - it.start).coerceAtLeast(1)).coerceIn(0f, 1f) }
            Box(Modifier.fillMaxWidth().height(3.dp).background(MaterialTheme.colorScheme.background.copy(alpha = 0.5f))) {
                if (fraction != null) Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(MaterialTheme.colorScheme.secondary))
            }
        }
    }
}

@Composable
private fun ArtCard(
    image: String?,
    label: String,
    modifier: Modifier = Modifier,
    badge: String? = null,
    progress: Float? = null,
    onClick: () -> Unit,
) {
    Focusable(
        modifier = modifier.width(CARD_W).height(CARD_H),
        shape = CARD_SHAPE,
        baseBorder = Color.White.copy(alpha = 0.08f),
        focusBorder = Color.White.copy(alpha = 0.92f),
        scaleTo = CARD_SCALE,
        onClick = onClick,
    ) {
        RemoteImage(image, label, Modifier.fillMaxSize(), ContentScale.Crop)
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to Color.Transparent, 0.45f to Color.Transparent, 1f to MaterialTheme.colorScheme.background.copy(alpha = 0.95f)),
            ),
        )
        if (badge != null) {
            Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) { Chip(badge, MaterialTheme.colorScheme.primary) }
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
            Txt(label, cond(14.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 1, modifier = Modifier.padding(horizontal = 9.dp))
            Spacer(Modifier.height(if (progress != null) 5.dp else 8.dp))
            if (progress != null) {
                Box(Modifier.fillMaxWidth().height(3.dp).background(MaterialTheme.colorScheme.background.copy(alpha = 0.5f))) {
                    Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                }
            }
        }
    }
}

@Composable
private fun ReminderCard(reminder: Reminder, now: Long, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val started = now >= reminder.start
    Focusable(
        modifier = modifier.width(CARD_W).height(CARD_H),
        shape = CARD_SHAPE,
        background = MaterialTheme.colorScheme.surfaceContainer,
        baseBorder = Color.White.copy(alpha = 0.08f),
        focusBorder = Color.White.copy(alpha = 0.92f),
        scaleTo = CARD_SCALE,
        onClick = onClick,
    ) {
        Column(Modifier.fillMaxSize().padding(12.dp)) {
            Txt(
                if (started) "ON NOW" else "${dayLabel(reminder.start, now)} ${hhmm(reminder.start)}",
                slab(11.sp, if (started) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary, 1.8.sp),
                maxLines = 1,
            )
            Spacer(Modifier.height(5.dp))
            Txt(reminder.title, cond(16.sp, MaterialTheme.colorScheme.onSurface, 0.5.sp), maxLines = 2)
            Spacer(Modifier.weight(1f))
            Txt(reminder.channelName.uppercase(), slab(10.sp, MaterialTheme.colorScheme.muted, 1.4.sp), maxLines = 1)
        }
    }
}

/** End-of-row action button: clear CTA that fits the row without looking like content. */
@Composable
private fun ActionCard(
    glyph: Glyph,
    title: String,
    caption: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val bg = if (focused) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
    val border = if (focused) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    val titleColor = if (focused) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface
    val captionColor = if (focused) MaterialTheme.colorScheme.background.copy(alpha = 0.72f) else MaterialTheme.colorScheme.muted
    val iconTint = if (focused) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.primary
    val iconBg = if (focused) MaterialTheme.colorScheme.background.copy(alpha = 0.08f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)

    Focusable(
        modifier = modifier.width(CARD_W).height(CARD_H),
        shape = CARD_SHAPE,
        baseBorder = border,
        focusBorder = MaterialTheme.colorScheme.onSurface,
        background = bg,
        scaleTo = CARD_SCALE,
        onFocus = { focused = it },
        onClick = onClick,
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                Modifier
                    .width(38.dp)
                    .height(38.dp)
                    .clip(RoundedCornerShape(Radii.md))
                    .background(iconBg),
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(glyph, 20.dp, iconTint)
            }
            Spacer(Modifier.height(10.dp))
            Txt(title.uppercase(), cond(16.sp, titleColor, 1.2.sp), maxLines = 1)
            Spacer(Modifier.height(3.dp))
            Txt(caption, slab(10.sp, captionColor, 1.1.sp), maxLines = 2)
        }
    }
}

/** One slim line for a problem, instead of a panel that pushes Home off screen. */
@Composable
private fun NoticeBar(title: String, message: String, action: String, onAction: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .clip(RoundedCornerShape(Radii.lg))
            .background(MaterialTheme.colorScheme.error.copy(alpha = 0.14f))
            .border(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f), RoundedCornerShape(Radii.lg))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt(title.uppercase(), cond(15.sp, MaterialTheme.colorScheme.onSurface, 1.6.sp), maxLines = 1)
            Txt(message, body(11.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 1)
        }
        Spacer(Modifier.width(14.dp))
        GhostButton(action, onAction, Modifier.height(44.dp), glyph = Glyph.Refresh)
    }
}

/** "TODAY", "TOMORROW" or the weekday. */
private fun dayLabel(at: Long, now: Long): String {
    val zone = java.time.ZoneId.systemDefault()
    val targetDay = java.time.Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when (java.time.temporal.ChronoUnit.DAYS.between(today, targetDay)) {
        0L -> "TODAY"
        1L -> "TOMORROW"
        else -> HOME_DAY_FMT.format(targetDay).uppercase(java.util.Locale.US)
    }
}
