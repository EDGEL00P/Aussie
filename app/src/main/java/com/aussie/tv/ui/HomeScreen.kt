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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.aussie.tv.R
import com.aussie.tv.data.AppEntry
import com.aussie.tv.data.AppShelfCodec
import com.aussie.tv.data.AppShelfStore
import com.aussie.tv.data.AppState
import com.aussie.tv.data.AppsRepository
import com.aussie.tv.data.Channel
import com.aussie.tv.data.OnDemandStore
import com.aussie.tv.data.PlayRequest
import com.aussie.tv.data.PlaybackStore
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.Program
import com.aussie.tv.data.Reminder
import com.aussie.tv.data.Spoiler
import com.aussie.tv.data.SportsEngine
import com.aussie.tv.data.TmdbCard
import com.aussie.tv.data.TmdbShelves
import com.aussie.tv.data.attempt
import com.aussie.tv.data.hhmm
import com.aussie.tv.data.tempLabel
import com.aussie.tv.data.toPlayRequest
import com.aussie.tv.data.weatherText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Home follows the Android TV "immersive list" pattern: a spotlight at the top
 * describes whatever card has focus, and the rows below stay image-led and
 * uniform. Rows are ordered by how often they are the reason the TV is on:
 * pinned apps, resume, live sport, own channels, free movies, then reminders.
 */

/** Card size shared by every row, so the grid reads as one system. 16:9. */
private val CARD_W = TvLayout.shelfCardWidth
private val CARD_H = TvLayout.shelfCardHeight
private val CARD_GAP = TvLayout.shelfCardGap
private val CARD_SHAPE = RoundedCornerShape(Radii.lg)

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

@Composable
fun HomeScreen(
    state: AppState,
    prefs: Prefs,
    playback: PlaybackStore,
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

    // One foreground-only ticker for the whole screen so every card shares the same minute
    // without waking the launcher while another app is in front.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(20_000)
            }
        }
    }
    // Scores need no playlist, so the row shows on a bare install.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                attempt { state.loadHomeFixtures() }
                delay(180_000)
            }
        }
    }
    // New guide leagues get their scoreboards now, not at the next poll.
    val guideLeagueKeys = remember(state.sportsEvents) {
        state.sportsEvents.mapNotNull { it.info.leagueKey }.toSet()
    }
    var lastGuideLeagues by remember { mutableStateOf(guideLeagueKeys) }
    LaunchedEffect(guideLeagueKeys) {
        if (guideLeagueKeys.isNotEmpty() && guideLeagueKeys != lastGuideLeagues) {
            lastGuideLeagues = guideLeagueKeys
            attempt { state.loadHomeFixtures() }
        }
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
    // The free catalogue needs no playlist: load it once for the session.
    LaunchedEffect(Unit) {
        if (state.freeTitles.isEmpty() && !state.freeLoading) state.loadFree(prefs)
    }

    val guideById = remember(state.guide) { state.guide.associate { it.channel.id to it.programs } }
    fun nowOn(channel: Channel): Program? =
        guideById[channel.id]?.firstOrNull { now >= it.start && now < it.stop }
    fun nextOn(channel: Channel): Program? =
        guideById[channel.id]?.firstOrNull { it.start >= now }

    val odStore = remember { OnDemandStore(context.applicationContext) }
    val playerOpen = state.player != null
    var resumeTitles by remember { mutableStateOf<List<ResumeTitle>>(emptyList()) }
    LaunchedEffect(odStore.version, playerOpen) {
        resumeTitles = withContext(Dispatchers.IO) {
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

    // Re-evaluate scorecards once per minute (not every 20 s tick); channel indexes are cached per playlist.
    val scoreMinute = now / 60_000L
    val channelsLoading = state.iptvLoading && channels.isEmpty()
    var scores by remember { mutableStateOf<List<HomeScoreCard>>(emptyList()) }
    var scoresReady by remember { mutableStateOf(false) }
    LaunchedEffect(
        state.liveFixtures, state.homeFixtures, state.sportsEvents,
        channels, channelsLoading, prefs.clock24, scoreMinute,
    ) {
        // Fresh 30 s liveFixtures go first so distinctBy keeps live updates over stale homeFixtures.
        val fixtures = state.liveFixtures.values.flatten() + state.homeFixtures
        val events = state.sportsEvents
        val at = System.currentTimeMillis()
        scores = withContext(Dispatchers.Default) {
            homeScoreCards(fixtures, events, now = at, limit = 24, channels = channels, channelsLoading = channelsLoading)
        }
        scoresReady = true
    }
    val liveScores = remember(scores) { scores.filter { it.state == HomeScoreCard.State.LIVE } }
    val nextScores = remember(scores) { scores.filter { it.state != HomeScoreCard.State.LIVE } }
    val sportsChannels = state.sportsChannels
    val distinctSportsChannels = remember(sportsChannels) { sportsChannels.distinctBy { it.id }.take(14) }
    val heroScore = liveScores.firstOrNull { it.channel != null && it.isMatch }
        ?: liveScores.firstOrNull { it.isMatch }
        ?: nextScores.firstOrNull { it.channel != null && it.isMatch }
        ?: nextScores.firstOrNull { it.isMatch }
    val heroBoard = heroScore?.leagueKey?.let { state.sportBoards[it] }
    val heroMatch = heroBoard?.featured
    LaunchedEffect(heroScore?.leagueKey) {
        val league = heroScore?.leagueKey?.let { SportsEngine.league(it) } ?: return@LaunchedEffect
        attempt { state.loadSportBoard(league) }
    }

    val favourites = remember(channels, state.favouriteChannels) {
        val byId = channels.associateBy { it.id }
        state.favouriteChannels.sorted().mapNotNull { byId[it] }
    }
    // With no favourites yet, prefer channels actually on now; if the guide has no current
    // programme yet, fall back to channels it knows something about rather than a random slice.
    val onNow = remember(channels, guideById, favourites, now / 60_000L) {
        if (favourites.isNotEmpty()) emptyList()
        else channels.filter { nowOn(it) != null }.take(16)
            .ifEmpty { channels.filter { guideById[it.id]?.isNotEmpty() == true }.take(16) }
            .ifEmpty { channels.take(12) }
    }
    val onNowIsCurrent = remember(onNow, guideById, now / 60_000L) {
        favourites.isEmpty() && onNow.isNotEmpty() && onNow.any { nowOn(it) != null }
    }
    val distinctMine = remember(favourites, onNow) { favourites.ifEmpty { onNow }.distinctBy { it.id }.take(20) }
    val distinctFree = remember(state.freeTitles) { state.freeTitles.distinctBy { it.imdbId }.take(14) }

    val reminderVersion by state.reminders.version.collectAsState()
    // The SQLite read must not key on `now`: that re-queries the database on the main
    // thread every 20-second tick. Filter the cached list in composition instead.
    val allReminders = remember(reminderVersion, state.profile) { state.reminders.all() }
    val upcoming = allReminders.filter { it.stop > now }.take(12)

    val spot = remember { mutableStateOf<Spot?>(null) }
    var categoriesOpen by remember { mutableStateOf(false) }
    val liveGames = liveScores.size
    val todayReminders = upcoming.count { it.start - now < 12 * 3_600_000L }
    // Labels for spots built inside focus callbacks, which run outside composition:
    // resolved here and captured by the callbacks below.
    val strKickerApp = stringResource(R.string.home_kicker_app)
    val strKickerApps = stringResource(R.string.home_kicker_apps)
    val strKickerLastWatched = stringResource(R.string.home_kicker_last_watched)
    val strBadgeResume = stringResource(R.string.home_badge_resume)
    val strKickerSeriesResume = stringResource(R.string.home_kicker_series_resume)
    val strKickerFilmResume = stringResource(R.string.home_kicker_film_resume)
    val strKickerSports = stringResource(R.string.home_kicker_sports)
    val strKickerLiveTv = stringResource(R.string.home_kicker_live_tv)
    val strKickerFreeMovie = stringResource(R.string.home_kicker_free_movie)
    val strKickerFreeMovieKey = stringResource(R.string.home_kicker_free_movie_key)
    val strKickerSettings = stringResource(R.string.home_kicker_settings)
    val strKickerSetup = stringResource(R.string.home_kicker_setup)
    val strKickerYoutube = stringResource(R.string.home_kicker_youtube)
    val strKickerWeather = stringResource(R.string.home_kicker_weather)
    val strSpotPinned = stringResource(R.string.home_spot_pinned)
    val strSportsHubSpotText = stringResource(R.string.home_sports_hub_spot)
    val strSpotPinCaption = stringResource(R.string.home_spot_pin_caption)
    val strSpotGuideCaption = stringResource(R.string.home_spot_guide_caption)
    val strSpotPinHint = stringResource(R.string.home_spot_pin_hint)
    val strSpotGuideBody = stringResource(R.string.home_spot_guide_body)
    val strSpotSetupBody = stringResource(R.string.home_spot_setup_body)
    val strLiveKicker = stringResource(R.string.sports_live_title)
    val spoilerScores = LocalSpoilerFree.current
    val strFullTime = stringResource(R.string.sports_full_time)
    val strMinutesLeft = stringResource(R.string.home_minutes_left)
    val strNextProgram = stringResource(R.string.home_next_program)
    val strOnChannel = stringResource(R.string.home_score_on_channel)
    val strScheduledOn = stringResource(R.string.home_score_scheduled_on)
    val strOpenHub = stringResource(R.string.home_score_open_hub)
    val strReminderOnNow = stringResource(R.string.home_reminder_on_now)
    val strReminderKicker = stringResource(R.string.home_reminder_kicker)
    val strLiveCount = stringResource(R.string.home_row_live_count, liveGames)
    val strFixturesCount = stringResource(R.string.home_row_fixtures, nextScores.size)
    val strFavCount = stringResource(R.string.home_row_favourites, favourites.size)
    val strChannelsCount = stringResource(R.string.home_row_channels, channels.size)
    val strRemindersCount = stringResource(R.string.home_row_reminders, upcoming.size)
    val strTitlesCount = stringResource(R.string.home_row_titles, distinctFree.size)
    val strMorning = stringResource(R.string.home_greeting_morning)
    val strAfternoon = stringResource(R.string.home_greeting_afternoon)
    val strEvening = stringResource(R.string.home_greeting_evening)
    val idleFacts = listOfNotNull(
        liveGames.takeIf { it > 0 }?.let {
            stringResource(if (it == 1) R.string.home_fact_game_one else R.string.home_fact_game_many, it)
        },
        todayReminders.takeIf { it > 0 }?.let {
            stringResource(if (it == 1) R.string.home_fact_reminder_one else R.string.home_fact_reminder_many, it)
        },
        channels.size.takeIf { it > 0 }?.let { stringResource(R.string.home_fact_channels, it) },
    )
    val idleWeather = state.weather?.let {
        stringResource(R.string.home_weather_line, tempLabel(it.temp), weatherText(it.code).lowercase(), it.place)
    }
    val idle = remember(state.profile, state.weather, liveGames, todayReminders, channels.size, now / 3_600_000L) {
        idleSpot(state, strMorning, strAfternoon, strEvening, idleFacts, idleWeather)
    }
    val resolvingTitle = state.debridResolving
    val resolvingStatus = resolvingTitle?.let { title ->
        if (state.debridCaching) {
            stringResource(R.string.home_caching_stream, title)
        } else {
            stringResource(R.string.home_resolving_stream, title)
        }.uppercase(Locale.US)
    }
    val status: String? = when {
        !prefs.hasIptv -> null
        state.iptvLoading && state.iptv == null -> stringResource(R.string.home_loading_channels).uppercase(Locale.US)
        state.guideLoading && state.guide.isEmpty() && channels.isNotEmpty() -> stringResource(R.string.home_loading_guide).uppercase(Locale.US)
        else -> null
    }

    // Off by default: the toggle in Options > General adds the button to the billboard.
    val openCategories: (() -> Unit)? = if (prefs.homeCategories) {
        { categoriesOpen = true }
    } else {
        null
    }
    val shelf by AppShelfStore.state.collectAsState()
    LaunchedEffect(Unit) { AppShelfStore.ensureLoaded(context) }
    val pinnedApps = remember(state.apps, shelf) { shelf.pinnedEntries(state.apps) }
    var pinnedMenu by remember { mutableStateOf<AppEntry?>(null) }

    val strPinnedApps = stringResource(R.string.apps_pinned_row)
    val strAllApps = stringResource(R.string.home_all_apps)
    val strAllAppsCaption = stringResource(R.string.home_all_apps_caption)
    val strContinue = stringResource(R.string.home_continue)
    val strLiveSport = stringResource(R.string.home_live_sport)
    val strSport = stringResource(R.string.home_sport)
    val strSportsChannels = stringResource(R.string.home_sports_channels)
    val strSportsHub = stringResource(R.string.home_sports_hub)
    val strSportsHubCaption = stringResource(R.string.home_sports_hub_caption)
    val strFavChannels = stringResource(R.string.home_fav_channels)
    val strOnNow = stringResource(R.string.home_on_now)
    val strLiveTv = stringResource(R.string.tab_live)
    val strFreeMovies = stringResource(R.string.home_free_movies)
    val strAddDebrid = stringResource(R.string.home_add_debrid_key)
    val strAddDebridCaption = stringResource(R.string.home_add_debrid_caption)
    val strDebridRequired = stringResource(R.string.home_debrid_required)
    val strComingUp = stringResource(R.string.home_coming_up)
    val strGetStarted = stringResource(R.string.home_get_started)
    val strAddPlaylist = stringResource(R.string.home_add_playlist)
    val strAddPlaylistCaption = stringResource(R.string.home_add_playlist_caption)
    val strYouTube = stringResource(R.string.tab_broadcast)
    val strYouTubeCaption = stringResource(R.string.home_youtube_caption)
    val strWeather = stringResource(R.string.apps_pane_weather)
    val strWeatherCaption = stringResource(R.string.home_weather_caption)
    val strPlaylistUnavailable = stringResource(R.string.home_playlist_unavailable)
    val strTryAgain = stringResource(R.string.home_try_again)
    val strDismiss = stringResource(R.string.home_dismiss)

    // One construction serves the same end-of-row card in all three sport rows.
    val sportsHubSpot = Spot(strKickerSports, strSportsHub, strSportsHubSpotText)

    Column(modifier) {
        Spotlight(
            spot = { spot.value ?: idle },
            status = status,
            busyStatus = resolvingStatus,
            onCategories = openCategories,
        )

        LazyColumn(
            Modifier.fillMaxSize(),
            // No gap between items: each row's own header padding is the separation.
            contentPadding = PaddingValues(bottom = TvLayout.shelfEndPadding),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            val playlistFailed = prefs.hasIptv && state.iptvError != null && channels.isEmpty() && !state.iptvLoading
            if (playlistFailed) {
                item(key = "notice") {
                    NoticeBar(
                        title = strPlaylistUnavailable,
                        message = state.iptvError.orEmpty(),
                        action = strTryAgain,
                        modifier = Modifier.spotOn { spot.value = null },
                        onAction = { scope.launch { state.loadIptv(prefs, force = true) } },
                    )
                }
            }

            if (pinnedApps.isNotEmpty()) {
                homeRow("pinned-apps", strPinnedApps, "${pinnedApps.size}", onOpen = { onTab(Tab.Apps) }, onHeaderFocus = { spot.value = null }) {
                    items(pinnedApps, key = { "pin:" + it.packageName }) { app ->
                        AppTile(
                            entry = app,
                            modifier = Modifier
                                .width(156.dp)
                                .spotOn {
                                    spot.value = Spot(strKickerApp, app.label, strSpotPinned)
                                },
                            onLongClick = { pinnedMenu = app },
                        ) {
                            AppsRepository.launch(context, app)
                        }
                    }
                    item(key = "all-apps") {
                        ActionCard(Glyph.Apps, strAllApps, strAllAppsCaption, Modifier.spotOn {
                            spot.value = Spot(strKickerApps, strAllApps, strAllAppsCaption)
                        }) { onTab(Tab.Apps) }
                    }
                }
            }

            if (lastChannel != null || resumeTitles.isNotEmpty()) {
                val continueTab = if (resumeTitles.isNotEmpty()) Tab.Cinema else Tab.Live
                homeRow("continue", strContinue, null, onOpen = { onTab(continueTab) }, onHeaderFocus = { spot.value = null }) {
                    if (lastChannel != null) {
                        item(key = "last") {
                            val program = nowOn(lastChannel)
                            ChannelCard(
                                lastChannel, program, now, badge = strBadgeResume,
                                modifier = Modifier.spotOn { spot.value = channelSpot(lastChannel, program, nextOn(lastChannel), now, strMinutesLeft, strNextProgram, strKickerLastWatched) },
                            ) { onPlay(lastChannel.toPlayRequest()) }
                        }
                    }
                    items(resumeTitles, key = { it.card.key }) { title ->
                        val pctText = title.progress?.let { stringResource(R.string.home_pct_watched, (it * 100).toInt()) }
                        val resumeKicker = if (title.card.type == "tv") strKickerSeriesResume else strKickerFilmResume
                        ArtCard(
                            image = title.card.backdrop ?: title.card.poster,
                            label = title.card.title,
                            badge = title.note,
                            progress = title.progress,
                            modifier = Modifier.spotOn {
                                spot.value = Spot(
                                    kicker = resumeKicker,
                                    title = title.card.title,
                                    meta = listOfNotNull(
                                        title.note,
                                        title.card.year.takeIf { it.isNotBlank() },
                                        title.card.ratingLabel,
                                        pctText,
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
                homeRow("sport-live", strLiveSport, strLiveCount, onOpen = { onTab(Tab.Sports) }, onHeaderFocus = { spot.value = null }) {
                    items(liveScores, key = { it.key }) { card ->
                        Box(Modifier.spotOn { spot.value = scoreSpot(card, now, strLiveKicker, strFullTime, strOnChannel, strScheduledOn, strOpenHub, spoilerScores) }) {
                            ScoreBug(card, now, Modifier.width(CARD_W), height = CARD_H) {
                                val channel = card.channel
                                if (channel != null) onPlay(channel.toPlayRequest()) else onTab(Tab.Sports)
                            }
                        }
                    }
                    if (nextScores.isEmpty()) {
                        item(key = "sports-hub") {
                            ActionCard(Glyph.Trophy, strSportsHub, strSportsHubCaption, Modifier.spotOn {
                                spot.value = sportsHubSpot
                            }) { onTab(Tab.Sports) }
                        }
                    }
                }
            }
            if (nextScores.isNotEmpty()) {
                homeRow("sport", strSport, strFixturesCount, onOpen = { onTab(Tab.Sports) }, onHeaderFocus = { spot.value = null }) {
                    items(nextScores, key = { it.key }) { card ->
                        Box(Modifier.spotOn { spot.value = scoreSpot(card, now, strLiveKicker, strFullTime, strOnChannel, strScheduledOn, strOpenHub, spoilerScores) }) {
                            // Future and finished matches open the Sports hub rather than tuning whatever is currently airing.
                            ScoreBug(card, now, Modifier.width(CARD_W), height = CARD_H) {
                                onTab(Tab.Sports)
                            }
                        }
                    }
                    item(key = "sports-hub") {
                        ActionCard(Glyph.Trophy, strSportsHub, strSportsHubCaption, Modifier.spotOn {
                            spot.value = sportsHubSpot
                        }) { onTab(Tab.Sports) }
                    }
                }
            } else if (scoresReady && liveScores.isEmpty() && distinctSportsChannels.isNotEmpty()) {
                homeRow("sport", strSportsChannels, "${sportsChannels.size}", onOpen = { onTab(Tab.Sports) }, onHeaderFocus = { spot.value = null }) {
                    items(distinctSportsChannels, key = { "s:" + it.id }) { channel ->
                        val program = nowOn(channel)
                        ChannelCard(channel, program, now, modifier = Modifier.spotOn {
                            spot.value = channelSpot(channel, program, nextOn(channel), now, strMinutesLeft, strNextProgram, strLiveKicker)
                        }) { onPlay(channel.toPlayRequest()) }
                    }
                    item(key = "sports-hub") {
                        ActionCard(Glyph.Trophy, strSportsHub, strSportsHubCaption, Modifier.spotOn {
                            spot.value = sportsHubSpot
                        }) { onTab(Tab.Sports) }
                    }
                }
            }

            if (distinctMine.isNotEmpty()) {
                homeRow(
                    "channels",
                    if (favourites.isNotEmpty()) strFavChannels else if (onNowIsCurrent) strOnNow else strLiveTv,
                    if (favourites.isNotEmpty()) strFavCount else strChannelsCount,
                    onOpen = { onTab(Tab.Live) },
                    onHeaderFocus = { spot.value = null },
                ) {
                    items(distinctMine, key = { "c:" + it.id }) { channel ->
                        val program = nowOn(channel)
                        ChannelCard(channel, program, now, favourite = channel.id in state.favouriteChannels, modifier = Modifier.spotOn {
                            spot.value = channelSpot(channel, program, nextOn(channel), now, strMinutesLeft, strNextProgram, strLiveKicker)
                        }) { onPlay(channel.toPlayRequest()) }
                    }
                    item(key = "guide") {
                        ActionCard(Glyph.Live, strLiveTv, if (favourites.isEmpty()) strSpotPinCaption else strSpotGuideCaption, Modifier.spotOn {
                            spot.value = Spot(
                                strKickerLiveTv, strSpotGuideCaption,
                                if (favourites.isEmpty()) strSpotPinHint else strSpotGuideBody,
                            )
                        }) { onTab(Tab.Live) }
                    }
                }
            }

            // A failed catalogue or resolve stays visible until retried or dismissed.
            val freeError = state.freeError
            if (freeError != null) {
                item(key = "free-notice") {
                    val catalogEmpty = distinctFree.isEmpty()
                    NoticeBar(
                        title = strFreeMovies,
                        message = freeError,
                        action = if (catalogEmpty) strTryAgain else strDismiss,
                        glyph = if (catalogEmpty) Glyph.Refresh else Glyph.Close,
                        modifier = Modifier.spotOn { spot.value = null },
                        onAction = {
                            if (catalogEmpty) scope.launch { state.loadFree(prefs, force = true) }
                            else state.clearFreeError()
                        },
                    )
                }
            }
            if (distinctFree.isNotEmpty()) {
                homeRow(
                    "free",
                    strFreeMovies,
                    strTitlesCount,
                    onOpen = null,
                    onHeaderFocus = { spot.value = null },
                ) {
                    items(distinctFree, key = { "free:" + it.imdbId }) { title ->
                        ArtCard(
                            image = title.backdropUrl ?: title.posterUrl,
                            label = title.title,
                            badge = title.quality,
                            modifier = Modifier.spotOn {
                                spot.value = Spot(
                                    kicker = if (prefs.hasDebrid) strKickerFreeMovie else strKickerFreeMovieKey,
                                    title = title.title,
                                    meta = listOfNotNull(
                                        title.year.takeIf { it > 0 }?.toString(),
                                        title.genreLine.takeIf { it.isNotBlank() },
                                        title.ratingLine,
                                        if (!prefs.hasDebrid) strDebridRequired else null,
                                    ).joinToString("  -  "),
                                    body = title.overview,
                                    image = title.backdropUrl ?: title.posterUrl,
                                )
                            },
                        ) {
                            // A debrid key resolves the magnet; without one, point at Options.
                            if (prefs.hasDebrid) {
                                scope.launch { state.playDebrid(prefs, title) }
                            } else {
                                onTab(Tab.Options)
                            }
                        }
                    }
                    if (!prefs.hasDebrid) {
                        item(key = "free-key") {
                            ActionCard(Glyph.Options, strAddDebrid, strAddDebridCaption, Modifier.spotOn {
                                spot.value = Spot(strKickerSettings, strAddDebrid, strDebridRequired)
                            }) { onTab(Tab.Options) }
                        }
                    }
                }
            }

            if (upcoming.isNotEmpty()) {
                homeRow("reminders", strComingUp, strRemindersCount, onOpen = { onTab(Tab.Live) }, onHeaderFocus = { spot.value = null }) {
                    items(upcoming, key = { it.key }) { reminder ->
                        ReminderCard(reminder, now, Modifier.spotOn {
                            val started = now >= reminder.start
                            spot.value = Spot(
                                kicker = if (started) strReminderOnNow else String.format(strReminderKicker, sportDay(reminder.start, now), hhmm(reminder.start)),
                                title = reminder.title,
                                meta = "${reminder.channelName}  -  ${hhmm(reminder.start)} - ${hhmm(reminder.stop)}",
                                channel = state.channel(reminder.channelId),
                                live = started,
                            )
                        }) {
                            val ch = state.channel(reminder.channelId)
                            if (ch != null) onPlay(ch.toPlayRequest()) else onTab(Tab.Live)
                        }
                    }
                }
            }

            if (!prefs.hasIptv) {
                homeRow("start", strGetStarted, null, onOpen = { onTab(Tab.Options) }, onHeaderFocus = { spot.value = null }) {
                    item(key = "setup") {
                        ActionCard(Glyph.Options, strAddPlaylist, strAddPlaylistCaption, Modifier.spotOn {
                            spot.value = Spot(strKickerSetup, strAddPlaylist, strSpotSetupBody)
                        }) { onTab(Tab.Options) }
                    }
                    item(key = "yt") {
                        ActionCard(Glyph.Broadcast, strYouTube, strYouTubeCaption, Modifier.spotOn {
                            spot.value = Spot(strKickerYoutube, strYouTube, strYouTubeCaption)
                        }) { onTab(Tab.Broadcast) }
                    }
                    item(key = "wx") {
                        ActionCard(Glyph.Weather, strWeather, strWeatherCaption, Modifier.spotOn {
                            spot.value = Spot(strKickerWeather, strWeather, strWeatherCaption)
                        }) { onWeather() }
                    }
                }
            }
        }
    }

    if (categoriesOpen) {
        CategoryDialog(
            prefs = prefs,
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
                        AppsRepository.launch(context, app)
                    },
                    Modifier.fillMaxWidth(),
                    glyph = Glyph.Play,
                )
                GhostButton(
                    stringResource(R.string.tile_unpin_home),
                    {
                        AppShelfStore.update(context) { AppShelfCodec.togglePinned(it, app.packageName) }
                        pinnedMenu = null
                    },
                    Modifier.fillMaxWidth(),
                    glyph = Glyph.Close,
                )
            }
        }
    }
}

@Composable
private fun CategoryButton(onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Focusable(
        modifier = Modifier.height(34.dp),
        shape = RoundedCornerShape(Radii.sm),
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        background = MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
        scaleTo = FocusScale.chip,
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
                stringResource(R.string.home_categories),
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
    onHeaderFocus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val tint = if (focused) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface
    val sub = if (focused) MaterialTheme.colorScheme.background.copy(alpha = 0.72f) else MaterialTheme.colorScheme.muted
    val seeAllLabel = stringResource(R.string.home_see_all).uppercase(Locale.US)
    val body: @Composable () -> Unit = {
        Row(
            Modifier.height(26.dp).padding(horizontal = if (onClick != null) Space.xs else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .width(3.dp)
                    .height(12.dp)
                    .background(if (focused) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.primary, RoundedCornerShape(Radii.pill)),
            )
            Spacer(Modifier.width(8.dp))
            Txt(title.uppercase(Locale.US), cond(13.sp, tint, 1.6.sp), maxLines = 1)
            if (count != null) {
                Spacer(Modifier.width(8.dp))
                Txt(
                    count.uppercase(Locale.US),
                    labelCaps(11.sp, sub, 1.4.sp),
                    maxLines = 1,
                    modifier = Modifier.padding(bottom = 1.dp),
                )
            }
            if (onClick != null) {
                Spacer(Modifier.width(8.dp))
                GlyphIcon(Glyph.ChevronRight, 11.dp, if (focused) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(4.dp))
                Txt(seeAllLabel, labelCaps(11.sp, if (focused) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.primary, 1.4.sp), maxLines = 1)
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
            focusBorder = Color.Transparent,
            background = if (focused) MaterialTheme.colorScheme.focus else Color.Transparent,
            scaleTo = FocusScale.row,
            onFocus = {
                focused = it
                if (it) onHeaderFocus()
            },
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
private fun CategoryDialog(prefs: Prefs, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var type by remember { mutableStateOf("movie") }
    val sections = remember(type, prefs.mdblistKey) { TmdbShelves.sections(type, prefs) }
    DialogFrame(onDismiss = onDismiss, width = 760.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(stringResource(R.string.home_categories).uppercase(Locale.US), display(22.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp), maxLines = 1)
            Spacer(Modifier.weight(1f))
            SegmentBar(
                options = listOf("movies", "tv shows"),
                selected = if (type == "tv") "tv shows" else "movies",
                onSelect = { type = if (it == "tv shows") "tv" else "movie" },
            )
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()).padding(horizontal = Space.xs, vertical = Space.xxs)) {
            sections.forEach { section ->
                val rows = section.shelves
                if (rows.isEmpty()) return@forEach
                if (section.title.isNotEmpty()) {
                    Txt(section.title.uppercase(Locale.US), labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.4.sp), maxLines = 1)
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
        GhostButton(stringResource(R.string.action_close), onDismiss, glyph = Glyph.Close)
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
        background = if (focused) MaterialTheme.colorScheme.focus else MaterialTheme.colorScheme.background.copy(alpha = 0.5f),
        scaleTo = FocusScale.row,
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

/** Reports focus anywhere inside a card, without touching the card itself. */
private fun Modifier.spotOn(onSpot: () -> Unit): Modifier =
    onFocusChanged { if (it.hasFocus) onSpot() }

private fun LazyListScope.homeRow(
    key: String,
    title: String,
    count: String?,
    onOpen: (() -> Unit)? = null,
    onHeaderFocus: () -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    item(key = key) {
        Column {
            RowHeaderButton(
                title = title,
                count = count,
                onClick = onOpen,
                onHeaderFocus = onHeaderFocus,
                modifier = Modifier.padding(top = TvLayout.shelfTopPadding, bottom = TvLayout.shelfTopPadding),
            )
            LazyRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CARD_GAP),
                contentPadding = PaddingValues(horizontal = Space.xs, vertical = Space.xs),
                verticalAlignment = Alignment.Top,
                content = content,
            )
        }
    }
}

@Composable
private fun Spotlight(
    spot: () -> Spot,
    status: String?,
    busyStatus: String? = null,
    onCategories: (() -> Unit)? = null,
) {
    // Stable billboard height so focus changes never shift rows vertically, and
    // CategoryButton sits outside Crossfade so idle updates never drop its focus.
    // Reading [spot] here isolates focus recomposition from the rows below.
    Box(
        Modifier
            .fillMaxWidth()
            .height(108.dp)
            .clip(RoundedCornerShape(Radii.lg))
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Crossfade(targetState = spot(), animationSpec = tween(180), label = "spotlight") { s ->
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
                // The card already sits inside Root's safe frame, so its copy takes only a card inset.
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = Space.gutter, vertical = Space.xs),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(if (onCategories != null) 0.78f else 1f),
                    ) {
                        if (busyStatus != null) {
                            Txt(busyStatus, labelCaps(11.sp, MaterialTheme.colorScheme.accentStrong, 1.6.sp), maxLines = 1)
                        } else {
                            if (s.live) {
                                GlyphIcon(Glyph.Sensors, 10.dp, MaterialTheme.colorScheme.secondary)
                                Spacer(Modifier.width(6.dp))
                            }
                            Txt(s.kicker, labelCaps(11.sp, if (s.live) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary, 1.6.sp), maxLines = 1)
                        }
                    }
                    Spacer(Modifier.height(Space.xxs))
                    Txt(
                        s.title,
                        display(26.sp, MaterialTheme.colorScheme.onSurface, 0.2.sp),
                        maxLines = 1,
                        modifier = Modifier.fillMaxWidth(0.72f),
                    )
                    if (s.meta.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Txt(
                            s.meta,
                            cond(12.sp, MaterialTheme.colorScheme.onSurfaceVariant, 0.4.sp),
                            maxLines = 1,
                            modifier = Modifier.fillMaxWidth(0.72f),
                        )
                    }
                    if (s.body.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Txt(
                            s.body,
                            body(12.sp, MaterialTheme.colorScheme.muted),
                            maxLines = 1,
                            modifier = Modifier.fillMaxWidth(0.58f),
                        )
                    }
                    val progress = s.progress
                    if (progress != null) {
                        Spacer(Modifier.height(Space.xxs))
                        Box(Modifier.width(180.dp).height(3.dp).clip(RoundedCornerShape(Radii.pill)).background(MaterialTheme.colorScheme.outline)) {
                            Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(if (s.live) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary))
                        }
                    }
                    if (status != null && !hasArt && busyStatus == null) {
                        Spacer(Modifier.height(Space.xxs))
                        Txt(status, labelCaps(11.sp, MaterialTheme.colorScheme.primary, 1.6.sp), maxLines = 1)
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

private val HOME_DATE_FMT = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.US)

private fun idleSpot(
    state: AppState,
    morning: String,
    afternoon: String,
    evening: String,
    facts: List<String>,
    weatherLine: String?,
): Spot {
    val nowZoned = ZonedDateTime.now()
    val hour = nowZoned.hour
    val greeting = when (hour) {
        in 5..11 -> morning
        in 12..17 -> afternoon
        else -> evening
    }
    val name = state.profile.name.trim().takeIf { it.isNotBlank() && !it.equals("main", true) }
    return Spot(
        kicker = HOME_DATE_FMT.format(nowZoned).uppercase(Locale.US),
        title = if (name != null) "$greeting, $name" else greeting,
        meta = listOfNotNull(
            weatherLine?.replaceFirstChar { it.uppercase() },
            facts.joinToString("  -  ").ifBlank { null },
        ).joinToString("  -  "),
    )
}

private fun channelSpot(
    channel: Channel,
    program: Program?,
    next: Program?,
    now: Long,
    minLeftFmt: String,
    nextFmt: String,
    kicker: String,
): Spot {
    val progress = program?.let { ((now - it.start).toFloat() / (it.stop - it.start).coerceAtLeast(1)).coerceIn(0f, 1f) }
    val left = program?.let { ((it.stop - now) / 60_000L).coerceAtLeast(1L) }
    return Spot(
        kicker = "$kicker - ${channel.name.uppercase(Locale.US)}",
        title = program?.title ?: channel.name,
        meta = listOfNotNull(
            program?.let { "${hhmm(it.start)} - ${hhmm(it.stop)}" },
            left?.let { String.format(minLeftFmt, it) },
            next?.let { String.format(nextFmt, hhmm(it.start), it.title) },
            if (program == null) channel.group else null,
        ).joinToString("  -  "),
        body = program?.let { it.subTitle.ifBlank { it.description } }.orEmpty(),
        channel = channel,
        progress = progress,
        live = true,
    )
}

private fun scoreSpot(
    card: HomeScoreCard,
    now: Long,
    liveLabel: String,
    fullTimeLabel: String,
    onChannelFmt: String,
    scheduledOnFmt: String,
    openHub: String,
    spoilerFree: Boolean,
): Spot {
    val live = card.state == HomeScoreCard.State.LIVE
    val title = if (card.away != null) "${card.home} v ${card.away}" else card.home
    val score = Spoiler.mask(
        if (card.homeScore != null && card.awayScore != null) "${card.homeScore} - ${card.awayScore}" else null,
        spoilerFree,
    )
    val stateLabel = when (card.state) {
        HomeScoreCard.State.LIVE -> liveLabel
        HomeScoreCard.State.SOON -> "${sportDay(card.start, now)} ${hhmm(card.start)}"
        HomeScoreCard.State.DONE -> fullTimeLabel
    }
    val channelMeta = when (card.state) {
        HomeScoreCard.State.LIVE -> card.channel?.let { String.format(onChannelFmt, it.name) } ?: openHub
        HomeScoreCard.State.SOON -> card.channel?.let { String.format(scheduledOnFmt, it.name) } ?: openHub
        HomeScoreCard.State.DONE -> openHub
    }
    return Spot(
        kicker = "${card.league.uppercase(Locale.US)} - $stateLabel",
        title = title,
        meta = listOfNotNull(
            score,
            listOf(card.clock, card.phase).filter { it.isNotBlank() }.joinToString(" ").ifBlank { null },
            channelMeta,
        ).joinToString("  -  "),
        body = card.subtitle.orEmpty(),
        channel = card.channel,
        progress = if (live) liveProgress(card, now) else null,
        live = live,
    )
}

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
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.card,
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
                IconLabel(Glyph.Sensors, stringResource(R.string.sports_live_title), labelCaps(11.sp, MaterialTheme.colorScheme.secondary, 1.6.sp), MaterialTheme.colorScheme.secondary, iconSize = 10.dp)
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
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.card,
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
                    Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(MaterialTheme.colorScheme.accentStrong))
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
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.card,
        onClick = onClick,
    ) {
        Column(Modifier.fillMaxSize().padding(12.dp)) {
            Txt(
                if (started) stringResource(R.string.home_on_now).uppercase(Locale.US) else "${sportDay(reminder.start, now)} ${hhmm(reminder.start)}",
                labelCaps(11.sp, if (started) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary, 1.8.sp),
                maxLines = 1,
            )
            Spacer(Modifier.height(5.dp))
            Txt(reminder.title, cond(16.sp, MaterialTheme.colorScheme.onSurface, 0.5.sp), maxLines = 2)
            Spacer(Modifier.weight(1f))
            Txt(reminder.channelName.uppercase(Locale.US), labelCaps(11.sp, MaterialTheme.colorScheme.muted, 1.4.sp), maxLines = 1)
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
    val bg = if (focused) MaterialTheme.colorScheme.focus else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
    val titleColor = if (focused) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface
    val captionColor = if (focused) MaterialTheme.colorScheme.background.copy(alpha = 0.72f) else MaterialTheme.colorScheme.muted
    val iconTint = if (focused) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.primary
    val iconBg = if (focused) MaterialTheme.colorScheme.background.copy(alpha = 0.08f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)

    Focusable(
        modifier = modifier.width(CARD_W).height(CARD_H),
        shape = CARD_SHAPE,
        baseBorder = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
        focusBorder = Color.Transparent,
        background = bg,
        scaleTo = FocusScale.card,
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
            Txt(title.uppercase(Locale.US), cond(16.sp, titleColor, 1.2.sp), maxLines = 1)
            Spacer(Modifier.height(3.dp))
            Txt(caption, labelCaps(11.sp, captionColor, 1.1.sp), maxLines = 2)
        }
    }
}

/** One slim line for a problem, instead of a panel that pushes Home off screen. */
@Composable
private fun NoticeBar(
    title: String,
    message: String,
    action: String,
    modifier: Modifier = Modifier,
    glyph: Glyph = Glyph.Refresh,
    onAction: () -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .clip(RoundedCornerShape(Radii.lg))
            .background(MaterialTheme.colorScheme.error.copy(alpha = 0.14f))
            .border(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f), RoundedCornerShape(Radii.lg))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt(title.uppercase(Locale.US), cond(15.sp, MaterialTheme.colorScheme.onSurface, 1.6.sp), maxLines = 1)
            Txt(message, body(11.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 1)
        }
        Spacer(Modifier.width(14.dp))
        GhostButton(action, onAction, Modifier.height(44.dp), glyph = glyph)
    }
}
