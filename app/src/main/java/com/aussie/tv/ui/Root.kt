package com.aussie.tv.ui

import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.aussie.tv.DebugSeed
import com.aussie.tv.data.AppSignals
import com.aussie.tv.data.AppState
import com.aussie.tv.data.AppsRepository
import com.aussie.tv.data.ConfigWatch
import com.aussie.tv.data.NetworkWatch
import com.aussie.tv.data.TraktSession
import com.aussie.tv.data.PlaybackStore
import com.aussie.tv.data.SearchAction
import com.aussie.tv.data.SettingsStore
import com.aussie.tv.data.clockLabel
import com.aussie.tv.data.toPlayRequest
import androidx.compose.ui.Alignment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Screen safe area (single owner: [TvLayout]). */
internal val SAFE_SIDE = TvLayout.safeH
internal val SAFE_TOP = TvLayout.safeV

/**
 * Runs a key event before Compose sees it. Compose delivers key events only to
 * a focused subtree, so once nothing is focused the remote would go dead: the
 * activity asks here first, and the root uses it to bring the ring back (V1).
 */
object RootKeyGate {
    @Volatile
    var offer: ((android.view.KeyEvent) -> Boolean)? = null
}

/** Direction pad keys, plus the diagonals and confirm keys some remotes send. */
private val MOVE_KEYCODES = intArrayOf(
    android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN,
    android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
    android.view.KeyEvent.KEYCODE_DPAD_UP_LEFT, android.view.KeyEvent.KEYCODE_DPAD_UP_RIGHT,
    android.view.KeyEvent.KEYCODE_DPAD_DOWN_LEFT, android.view.KeyEvent.KEYCODE_DPAD_DOWN_RIGHT,
    android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER,
)

/** The remote's Guide/EPG button: 172 on Android, 228 on some boxes. */
private fun isGuideKey(code: Int): Boolean = code == 172 || code == 228

/** KeyEvent.KEYCODE_LAST_CHANNEL. */
private const val KEYCODE_LAST_CHANNEL = 229

@Composable
fun AppRoot(store: SettingsStore) {
    val prefs by store.state.collectAsState()
    val context = LocalContext.current
    val state = remember { AppState(context.applicationContext, store) }
    val playback = remember { PlaybackStore(context.applicationContext) }
    val scope = rememberCoroutineScope()

    DisposableEffect(state) {
        onDispose { state.release() }
    }
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { ConfigWatch.importIfPresent(context.applicationContext, store) }
    }
    // A debug launch names the pane of the merged tab, so a check does not
    // depend on the D-pad path to the switch. Release reads a null stub.
    var tabName by rememberSaveable {
        mutableStateOf(if (DebugSeed.appsPane != null) Tab.Apps.name else Tab.Home.name)
    }
    val tab = Tab.entries.firstOrNull { it.name == tabName } ?: Tab.Home
    var searchOpen by remember { mutableStateOf(false) }
    var recentsOpen by remember { mutableStateOf(false) }
    var miniPlayerOpen by remember { mutableStateOf(false) }
    var screensaverOpen by remember { mutableStateOf(false) }
    val nowPlaying by com.aussie.tv.data.MediaSessionBridge.nowPlaying.collectAsState()
    var finderSeed by remember { mutableStateOf<String?>(null) }

    var tmdbSeed by remember { mutableStateOf<String?>(null) }
    /** An On Demand collection to open, picked from Home's categories dropdown. */
    var shelfSeed by remember { mutableStateOf<String?>(null) }
    val navFocus = remember { FocusRequester() }
    var navFocusTick by remember { mutableIntStateOf(0) }
    var rootHasFocus by remember { mutableStateOf(true) }
    var launched by remember { mutableStateOf(false) }
    var guideOverVideo by remember { mutableStateOf(false) }
    /** The guide's own Back level, asked before the overlay closes. */
    val guideOverVideoBack = remember { GuideBack() }
    var playerFocusTick by remember { mutableIntStateOf(0) }
    /** True while the ring is on the tab bar, so a tab change never pulls it back. */
    var navBarFocused by remember { mutableStateOf(true) }
    /** The merged Apps tab shows the app grid or the weather forecast. */
    var appsPane by remember {
        mutableStateOf(
            if (DebugSeed.appsPane.equals("weather", true)) AppsPane.Weather else AppsPane.Apps,
        )
    }
    /**
     * Weather was opened from Home, not from the APPS | WEATHER switch, so Back
     * returns there. Cleared whenever the pane is opened or left another way.
     */
    var weatherFromHome by remember { mutableStateOf(false) }
    /** Bumped on a pane swap so the switch takes the ring back after the rebuild. */
    var paneTick by remember { mutableIntStateOf(0) }

    // The guide only exists over a live picture. Clear it when the player goes
    // away by any route (close button, a failed stream, Back), so the next
    // video never opens with the guide already on top.
    LaunchedEffect(state.player) {
        if (state.player == null) guideOverVideo = false
    }

    // Back to Home, or out of the Weather pane: the ring goes to the tab bar.
    FocusReturn(navFocusTick, navFocus, 80)

    // A tab change must leave the ring on the tab that is selected, not on Home.
    // Only move it while it is still on the bar: a viewer who presses Down into
    // the new screen inside this window must not be pulled back up.
    LaunchedEffect(tab) {
        if (!launched) {
            launched = true
            return@LaunchedEffect
        }
        delay(240)
        if (navBarFocused) runCatching { navFocus.requestFocus() }
    }

    // The theme itself is provided by AuTheme further down: one immutable
    // ColorScheme per preset, read from composition rather than a global.
    val logoSet = remember(prefs.channelLogos, state.epgIcons) {
        ChannelLogoSet(
            overrides = ChannelLogoStore.parse(prefs.channelLogos),
            guide = state.epgIcons,
        )
    }
    androidx.compose.runtime.SideEffect {
        ChannelLogoState.current = logoSet
    }

    // AUSSIE stays alive for days as home, so installs and uninstalls must
    // refresh the app list rather than wait for a process restart.
    var appsChanged by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        val launcherApps = context.getSystemService(LauncherApps::class.java)
        val callback = object : LauncherApps.Callback() {
            override fun onPackageAdded(packageName: String, user: UserHandle) { appsChanged++ }
            override fun onPackageRemoved(packageName: String, user: UserHandle) { appsChanged++ }
            override fun onPackageChanged(packageName: String, user: UserHandle) { appsChanged++ }
            override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) { appsChanged++ }
            override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) { appsChanged++ }
        }
        runCatching { launcherApps?.registerCallback(callback, Handler(Looper.getMainLooper())) }
        onDispose { runCatching { launcherApps?.unregisterCallback(callback) } }
    }
    LaunchedEffect(appsChanged) {
        if (appsChanged == 0) return@LaunchedEffect
        delay(1_000) // an update fires several callbacks in a row; reload once
        state.refreshApps()
    }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current

    LaunchedEffect(Unit) {
        state.loadApps()
    }

    // Leaving the multiview wall gives the ring back to the tabs.
    LaunchedEffect(state.multiviewOpen) {
        if (!state.multiviewOpen && launched && state.player == null) navFocusTick++
    }

    // Reminders: checked every 15 s ONLY while AUSSIE is in front so backgrounded
    // alarms stay armed for ReminderReceiver system notifications.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                com.aussie.tv.data.attempt { state.checkReminders() }
                delay(15_000)
            }
        }
    }

    // A tapped reminder notification tunes its channel once the playlist is in.
    val tuneChannel by AppSignals.tuneChannel.collectAsState()
    LaunchedEffect(tuneChannel, state.iptv) {
        val id = tuneChannel ?: return@LaunchedEffect
        if (state.iptv == null) return@LaunchedEffect
        val channel = state.channel(id)
        AppSignals.tuneChannel.value = null
        if (channel != null) state.play(channel.toPlayRequest())
    }

    // Remapped remote keys from AussieKeyService land here.
    val remoteCmd by AppSignals.remoteCommand.collectAsState()
    LaunchedEffect(remoteCmd) {
        val cmd = remoteCmd ?: return@LaunchedEffect
        AppSignals.remoteCommand.value = null
        when (cmd) {
            com.aussie.tv.data.KeyRemapRule.ACTION_HOME -> { tabName = Tab.Home.name; navFocusTick++ }
            com.aussie.tv.data.KeyRemapRule.ACTION_LIVE -> tabName = Tab.Live.name
            com.aussie.tv.data.KeyRemapRule.ACTION_SPORTS -> tabName = Tab.Sports.name
            com.aussie.tv.data.KeyRemapRule.ACTION_CINEMA -> tabName = Tab.Cinema.name
            com.aussie.tv.data.KeyRemapRule.ACTION_YOUTUBE -> tabName = Tab.Broadcast.name
            com.aussie.tv.data.KeyRemapRule.ACTION_APPS -> {
                tabName = Tab.Apps.name
                appsPane = AppsPane.Apps
                paneTick++
            }
            com.aussie.tv.data.KeyRemapRule.ACTION_WEATHER -> {
                tabName = Tab.Apps.name
                appsPane = AppsPane.Weather
                paneTick++
            }
            com.aussie.tv.data.KeyRemapRule.ACTION_OPTIONS -> tabName = Tab.Options.name
            com.aussie.tv.data.KeyRemapRule.ACTION_SEARCH -> searchOpen = true
            com.aussie.tv.data.KeyRemapRule.ACTION_RECENTS -> recentsOpen = true
            com.aussie.tv.data.KeyRemapRule.ACTION_SCREENSAVER -> screensaverOpen = true
            com.aussie.tv.data.KeyRemapRule.ACTION_MINIPLAYER -> miniPlayerOpen = true
        }
    }

    // Deep link from an Android TV Watch Next card.
    val watchNextKey by AppSignals.watchNextKey.collectAsState()
    LaunchedEffect(watchNextKey, state.iptv) {
        val key = watchNextKey ?: return@LaunchedEffect
        if (key.startsWith("ch:")) {
            if (state.iptv == null) return@LaunchedEffect
            val channel = state.channel(key.removePrefix("ch:"))
            AppSignals.watchNextKey.value = null
            if (channel != null) state.play(channel.toPlayRequest())
        } else {
            AppSignals.watchNextKey.value = null
            tmdbSeed = key
            tabName = Tab.Cinema.name
        }
    }

    // The playlist reloads only when its own settings change: a theme switch
    // must not re-download and re-parse a 200k-entry list.
    val freeTvPlace = if (prefs.usesFreeTv) prefs.placeName.ifBlank { prefs.autoPlaceName } else ""
    LaunchedEffect(
        prefs.m3uUrl, prefs.xtreamHost, prefs.xtreamUser, prefs.xtreamPass,
        prefs.stalkerUrl, prefs.stalkerMac, prefs.stalkerModel, prefs.freeTv, freeTvPlace,
    ) {
        state.loadIptv(prefs, force = true)
    }

    // A real-logo index for panels that publish a country flag instead of a
    // station mark. The wall paints first; the index is scoped to the markets
    // in the playlist and streamed, so it never competes with the channel load.
    LaunchedEffect(state.iptv) {
        val channels = state.iptv?.channels ?: return@LaunchedEffect
        if (channels.isEmpty()) return@LaunchedEffect
        delay(8_000)
        val markets = withContext(Dispatchers.Default) { channels.mapNotNull { it.market }.toSet() }
        TvLogos.ensure(context.applicationContext, markets)
    }

    // Each feed reloads only when its own settings change. Keyed on the whole
    // Prefs, a theme switch re-downloaded the debrid library and the forecast.
    // The refresh loop asks for the forecast at launch, so this effect skips its
    // first run: one fetch, not two. A place the viewer changes still reloads.
    var weatherPlaceSeen by remember { mutableStateOf(false) }
    LaunchedEffect(prefs.placeName, prefs.latitude, prefs.longitude) {
        if (!weatherPlaceSeen) {
            weatherPlaceSeen = true
            return@LaunchedEffect
        }
        state.loadWeather(store.current, force = true)
    }
    // The skip-first flag: the initial prefs emission re-runs loadGuide via the
    // iptv effect, so only later edits to the EPG urls force a reload here.
    var guidePrefsSeen by remember { mutableStateOf(false) }
    var appliedEpgUrls by remember { mutableStateOf(prefs.epgUrls) }
    LaunchedEffect(prefs.epgUrls, state.iptv) {
        val iptv = state.iptv
        if (!guidePrefsSeen) {
            guidePrefsSeen = true
            appliedEpgUrls = prefs.epgUrls
            return@LaunchedEffect
        }
        if (appliedEpgUrls == prefs.epgUrls) return@LaunchedEffect
        if (iptv == null || iptv.channels.isEmpty()) return@LaunchedEffect
        appliedEpgUrls = prefs.epgUrls
        state.loadGuide(store.current, iptv, iptv.channels, force = true)
    }
    LaunchedEffect(prefs.rdKey, prefs.tbKey, prefs.pmKey) {
        val current = store.current
        state.loadDebrid(current, force = true)
    }

    // Trakt tokens last 24 h: the session refreshes them and saves the pair here.
    DisposableEffect(store) {
        TraktSession.install(
            save = { tokens -> store.update { it.copy(traktAccessToken = tokens.access, traktRefreshToken = tokens.refresh) } },
            clear = { store.update { it.copy(traktAccessToken = "", traktRefreshToken = "") } },
        )
        // Simkl tokens last 7 days; the same refresh-and-save arrangement.
        com.aussie.tv.data.Simkl.install(
            save = { tokens -> store.update { it.copy(simklAccessToken = tokens.access, simklRefreshToken = tokens.refresh) } },
            clear = { store.update { it.copy(simklAccessToken = "", simklRefreshToken = "") } },
        )
        // Real-Debrid device-flow tokens: the repository refreshes the access
        // token when it nears expiry and the pair is saved here.
        com.aussie.tv.data.DebridRepository.installRdSave { tokens ->
            store.update {
                it.copy(
                    rdKey = tokens.access,
                    rdRefreshToken = tokens.refresh,
                    rdTokenAt = System.currentTimeMillis(),
                    rdTokenIn = tokens.expiresInSeconds,
                )
            }
        }
        onDispose {
            TraktSession.install(save = {}, clear = {})
            com.aussie.tv.data.Simkl.install(save = {}, clear = {})
            com.aussie.tv.data.DebridRepository.installRdSave {}
        }
    }

    // Background refresh. While AUSSIE is in front: on every return to it,
    // once a minute, and at once when the network comes back (a Shield boots
    // before its Wi-Fi is up, so the first loads often fail). Each pipeline's
    // Health decides whether a reload is actually due.
    val networkTick by NetworkWatch.tick.collectAsState()
    var handledNetworkTick by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        val handle = NetworkWatch.start(context.applicationContext)
        onDispose { handle.stop() }
    }
    LaunchedEffect(lifecycleOwner, networkTick) {
        if (networkTick <= handledNetworkTick) return@LaunchedEffect
        // Reset backoff BEFORE refreshDue runs so failed pipelines retry immediately.
        state.networkBack()
        lifecycleOwner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            if (networkTick > handledNetworkTick) {
                handledNetworkTick = networkTick
                state.refreshDue(store.current)
                val current = store.current
                if (!current.hasPlace) state.loadWeather(current, force = true)
            }
            kotlinx.coroutines.awaitCancellation()
        }
    }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                state.refreshDue(store.current)
                delay(60_000)
            }
        }
    }

    // Back returns a tab to Home. The player and the guide over it own their
    // own levels, and both compose after this handler, so they answer first.
    BackHandler(enabled = tab != Tab.Home) {
        when {
            // The merged Apps tab has two panes. Weather goes back to where it
            // was opened from: Home, or the app grid when the chip opened it.
            tab == Tab.Apps && appsPane == AppsPane.Weather -> {
                if (weatherFromHome) {
                    weatherFromHome = false
                    tabName = Tab.Home.name
                    navFocusTick++
                } else {
                    appsPane = AppsPane.Apps
                    paneTick++
                }
            }
            else -> {
                tabName = Tab.Home.name
                navFocusTick++
            }
        }
    }
    // Home is the root. AUSSIE is the TV's launcher, so finishing on Back would
    // only make Android restart it a moment later: Back stays here instead (V2).
    // Pages and dialogs opened over Home compose after this and answer first.
    BackHandler(enabled = tab == Tab.Home && state.player == null && !state.multiviewOpen) {
        navFocusTick++
    }

    /**
     * Safety net for a lost ring (a dialog closed, a row vanished): the first
     * press of the remote puts focus back on the tab bar. It runs from the
     * activity before Compose, because Compose shows no key event to a tree
     * that has nothing focused (V1).
     */
    fun recoverLostFocus(event: android.view.KeyEvent): Boolean {
        if (event.action != android.view.KeyEvent.ACTION_DOWN || event.keyCode !in MOVE_KEYCODES) return false
        if (rootHasFocus || state.player != null || state.multiviewOpen) return false
        runCatching { navFocus.requestFocus() }
        return true
    }

    DisposableEffect(Unit) {
        RootKeyGate.offer = { recoverLostFocus(it) }
        onDispose { RootKeyGate.offer = null }
    }

    AuTheme { androidx.compose.runtime.CompositionLocalProvider(
        LocalIntegrationPrefs provides prefs,
        LocalClickSounds provides prefs.uiClicks,
        LocalSpoilerFree provides prefs.spoilerFree,
    ) {
        ProvideLiveBugs(state, prefs.scorebug) {
        LiveScorePoller(state, state.player?.takeIf { it.isLive }?.channelId, prefs.scorebug)
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .onFocusChanged { rootHasFocus = it.hasFocus }
                .onPreviewKeyEvent { event ->
                    // A lost focus ring is recovered by recoverLostFocus, through
                    // RootKeyGate: this modifier never runs while nothing is focused (V1).
                    // The Guide button opens a see-through guide over live TV,
                    // and closes it again. Other keys fall through.
                    if (event.type == KeyEventType.KeyDown &&
                        isGuideKey(event.nativeKeyEvent.keyCode) &&
                        state.player != null
                    ) {
                        guideOverVideo = !guideOverVideo
                        if (!guideOverVideo) playerFocusTick++
                        true
                    } else if (event.type == KeyEventType.KeyDown &&
                        event.nativeKeyEvent.keyCode == KEYCODE_LAST_CHANNEL
                    ) {
                        // Last: flip between the two latest stations while watching,
                        // otherwise resume the station that was on last.
                        val target = if (state.player?.isLive == true) {
                            state.previousChannelRequest()
                        } else {
                            state.lastChannelRequest()
                        }
                        target?.let { state.play(it) }
                        target != null
                    } else false
                },
        ) {
            Backdrop()
            Column(
                // A lost focus ring is recovered by recoverLostFocus, through RootKeyGate (V1).
                Modifier
                    .fillMaxSize()
                    .pagePadding(),
            ) {
                Box(Modifier.onFocusChanged { navBarFocused = it.hasFocus }) {
                    TopNav(
                        current = tab,
                        clock24 = prefs.clock24,
                        weather = state.weather,
                        activeFocus = navFocus,
                        nowPlaying = nowPlaying,
                        onMiniPlayer = { miniPlayerOpen = true },
                        onRecents = { recentsOpen = true },
                        onSelect = {
                            weatherFromHome = false
                            tabName = it.name
                        },
                        onSearch = { searchOpen = true },
                        // The on-screen BACK runs the same handlers as the remote, so it
                        // closes a league or page first, then returns to Home.
                        onBack = if (tab != Tab.Home) ({ backDispatcher?.onBackPressed() }) else null,
                    )
                }
                // No gap here: the bar's own padding already separates the pills
                // from the first line, and every screen's bar adds its own height.
                // Tab popups and Back handlers step aside while the player is up.
                Box(Modifier.fillMaxSize()) {
                  androidx.compose.runtime.CompositionLocalProvider(LocalPlayerActive provides (state.player != null)) {
                    Crossfade(targetState = tab, animationSpec = tween(260), label = "tab") { current ->
                        when (current) {
                            Tab.Home -> HomeScreen(
                                state, prefs, playback,
                                onTab = { target ->
                                    if (target == Tab.Apps) {
                                        appsPane = AppsPane.Apps
                                        weatherFromHome = false
                                        paneTick++
                                    }
                                    tabName = target.name
                                },
                                onWeather = {
                                    // Opened from Home, so Back returns there.
                                    weatherFromHome = true
                                    tabName = Tab.Apps.name
                                    appsPane = AppsPane.Weather
                                    paneTick++
                                },
                                onOpenShelf = { key ->
                                    shelfSeed = key
                                    tabName = Tab.Cinema.name
                                },
                                onPlay = state::play,
                                onOpenTitle = { key ->
                                    tmdbSeed = key
                                    tabName = Tab.Cinema.name
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                            Tab.Live -> LiveScreen(
                                state, prefs, store,
                                onTab = { tabName = it.name },
                                onPlay = state::play,
                                modifier = Modifier.fillMaxSize(),
                            )
                            Tab.Sports -> SportsScreen(
                                state, prefs, store,
                                onTab = { tabName = it.name },
                                onPlay = state::play,
                                modifier = Modifier.fillMaxSize(),
                            )
                            Tab.Cinema -> CinemaScreen(
                                state, prefs,
                                onTab = { tabName = it.name },
                                onPlay = state::play,
                                modifier = Modifier.fillMaxSize(),
                                initialFinderQuery = finderSeed,
                                initialTmdbKey = tmdbSeed,
                                initialShelfKey = shelfSeed,
                                onBackHome = { tabName = Tab.Home.name },
                                onSeedConsumed = {
                                    finderSeed = null
                                    tmdbSeed = null
                                    shelfSeed = null
                                },
                            )
                            Tab.Broadcast -> BroadcastScreen(
                                state, prefs,
                                onTab = { tabName = it.name },
                                modifier = Modifier.fillMaxSize(),
                            )
                            // Weather is the second pane of Apps, not a tab of its own.
                            Tab.Apps -> if (appsPane == AppsPane.Weather) {
                                WeatherScreen(
                                    state, prefs, store,
                                    modifier = Modifier.fillMaxSize(),
                                    pane = appsPane,
                                    focusTick = paneTick,
                                ) {
                                    appsPane = it
                                    weatherFromHome = false
                                    paneTick++
                                }
                            } else {
                                AppsScreen(
                                    state,
                                    modifier = Modifier.fillMaxSize(),
                                    pane = appsPane,
                                    focusTick = paneTick,
                                    onOpenRecents = { recentsOpen = true },
                                ) {
                                    appsPane = it
                                    weatherFromHome = false
                                    paneTick++
                                }
                            }
                            Tab.Options -> OptionsScreen(
                                state, prefs, store, Modifier.fillMaxSize(),
                                onStartScreensaver = { screensaverOpen = true },
                            )
                        }
                    }
                  }
                }
            }

            state.player?.let { request ->
                PlayerScreen(
                    request = request,
                    prefs = prefs,
                    store = store,
                    playback = playback,
                    nextTitle = state.queue.firstOrNull()?.title ?: state.pendingNextLabel,
                    onPlayNext = { scope.launch { state.playNextEpisode(prefs) } },
                    onClose = {
                        // Leaving the picture also drops any source list over it.
                        state.closeSources()
                        state.closePlayer()
                        navFocusTick++
                    },
                    onSources = {
                        if (!state.openSources()) {
                            state.closePlayer()
                            navFocusTick++
                        }
                    },
                    hasSources = state.lastSources.size > 1,
                    notice = state.playerNotice,
                    onNoticeShown = { state.clearPlayerNotice() },
                    onStreamFailed = { expired ->
                        // The player stored the exact failure point just before calling this.
                        scope.launch {
                            state.handleStreamFailure(prefs, expired, playback.position(request.progressKey))
                        }
                    },
                    focusTick = playerFocusTick,
                    // Live: pause resumes from the archive. Timeshift: the next stretch.
                    onTimeshift = (request.channelId ?: request.timeshiftOf)
                        ?.takeIf { state.canTimeshift(it) }
                        ?.let { id -> { from: Long -> state.timeshift(id, from) } },
                    onGoLive = request.timeshiftOf?.let { id -> { state.goLive(id) } },
                    // Live: Up and Down walk the playlist's stations in order.
                    onZap = request.channelId?.let { id ->
                        { step: Int ->
                            val stations = state.iptv?.channels.orEmpty()
                            val index = stations.indexOfFirst { it.id == id }
                            val next = stations.getOrNull(index + step)
                            if (index < 0 || next == null) {
                                false
                            } else {
                                state.play(next.toPlayRequest())
                                true
                            }
                        }
                    },
                )
            }

            // The guide sits over the live picture. The player keeps the stream,
            // so there is never a second view of the same channel.
            if (guideOverVideo && state.player != null) {
                // Composed after the player, so this wins while the guide is up.
                BackHandler {
                    // The guide's window goes back to now first; only when it had
                    // nothing to do does Back close the guide over the picture.
                    if (!guideOverVideoBack.backToNow()) {
                        guideOverVideo = false
                        playerFocusTick++
                    }
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.62f))
                        .pagePadding(),
                ) {
                    GuideView(
                        state = state,
                        prefs = prefs,
                        store = store,
                        channels = state.iptv?.channels.orEmpty(),
                        modifier = Modifier.fillMaxSize(),
                        onPlay = { next ->
                            state.play(next)
                            guideOverVideo = false
                            playerFocusTick++
                        },
                        overlay = true,
                        // The safe frame leaves 492 dp over the picture; the header,
                        // ruler, gap and info strip take 100, so the list keeps 392.
                        // Five rows (5 x 68 + 4 x 3 = 352) fit whole; six do not.
                        maxRows = 5,
                        back = guideOverVideoBack,
                    )
                }
            }

            // Any YouTube resolve, wherever it started: a trailer from Cinema and
            // a video from the YouTube tab wear the same face.
            state.tubeResolving?.let { title ->
                ResolvingOverlay(title) { state.cancelTubeResolve() }
            }

            if (state.multiviewOpen && state.player == null) {
                MultiviewScreen(state, Modifier.fillMaxSize(), prefs = prefs)
            }

            state.dueReminder?.let { reminder ->
                BackHandler {
                    state.dismissReminder()
                    if (state.player != null) playerFocusTick++ else navFocusTick++
                }
                ReminderBanner(
                    reminder = reminder,
                    onWatch = {
                        state.dismissReminder()
                        val ch = state.channel(reminder.channelId)
                        if (ch != null) {
                            state.play(ch.toPlayRequest())
                            playerFocusTick++
                        } else if (state.player != null) {
                            playerFocusTick++
                        } else {
                            navFocusTick++
                        }
                    },
                    onDismiss = {
                        state.dismissReminder()
                        if (state.player != null) playerFocusTick++ else navFocusTick++
                    },
                    // Under the whole bar, not on it: the old 70 dp offset covered the tab row.
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = SAFE_TOP + TopNavHeight + Space.xxs, end = SAFE_SIDE),
                )
            }


            if (state.sourcesOpen && state.player != null) {
                SourcesDialog(
                    prefs = prefs,
                    title = state.player?.title.orEmpty(),
                    sources = state.lastSources,
                    busy = state.debridResolving,
                    onPlay = { index ->
                        scope.launch {
                            state.playSourceAt(prefs, index)
                            playerFocusTick++
                        }
                    },
                    onDismiss = {
                        state.closeSources()
                        playerFocusTick++
                    },
                )
            }

            if (miniPlayerOpen) {
                androidx.compose.runtime.CompositionLocalProvider(LocalPlayerActive provides (state.player != null)) {
                    MiniPlayerDialog(
                        nowPlaying = nowPlaying,
                        lastPlayed = state.lastPlayed,
                        onOpenFullScreen = { req -> state.play(req) },
                        onDismiss = {
                            miniPlayerOpen = false
                            navFocusTick++
                        },
                        seekStepSec = prefs.seekStepSec,
                    )
                }
            }

            if (recentsOpen) {
                androidx.compose.runtime.CompositionLocalProvider(LocalPlayerActive provides (state.player != null)) {
                    RecentsDialog(
                        installedApps = state.apps,
                        onDismiss = {
                            recentsOpen = false
                            navFocusTick++
                        },
                    )
                }
            }

            if (screensaverOpen && state.player == null) {
                ScreensaverOverlay(
                    onDismiss = {
                        screensaverOpen = false
                        navFocusTick++
                    },
                )
            }

            if (searchOpen) {
                androidx.compose.runtime.CompositionLocalProvider(LocalPlayerActive provides (state.player != null)) {
                UniversalSearchDialog(
                    prefs = prefs,
                    state = state,
                    onDismiss = {
                        searchOpen = false
                        navFocusTick++
                    },
                    onAction = { action ->
                        searchOpen = false
                        when (action) {
                            is SearchAction.LaunchApp -> AppsRepository.launch(
                                context,
                                com.aussie.tv.data.AppEntry(
                                    label = action.packageName,
                                    packageName = action.packageName,
                                    activity = action.activity,
                                    icon = null,
                                ),
                            )
                            is SearchAction.Play -> state.play(action.request)
                            is SearchAction.OpenTab -> {
                                // "Weather" is a pane of Apps now; send it there.
                                if (action.tab.equals("weather", true)) {
                                    tabName = Tab.Apps.name
                                    appsPane = AppsPane.Weather
                                    weatherFromHome = false
                                    paneTick++
                                } else {
                                    Tab.entries.firstOrNull { it.name.equals(action.tab, true) }
                                        ?.let { tabName = it.name }
                                }
                            }
                            is SearchAction.YouTube -> {
                                tabName = Tab.Broadcast.name
                                navFocusTick++
                                scope.launch { state.submitTubeQuery(action.query) }
                            }
                            is SearchAction.Streams -> {
                                tabName = Tab.Cinema.name
                                finderSeed = action.query
                            }
                            is SearchAction.Weather -> {
                                tabName = Tab.Apps.name
                                appsPane = AppsPane.Weather
                                weatherFromHome = false
                                paneTick++
                            }
                            is SearchAction.Web -> runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, action.url.toUri())
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        }
                    },
                )
                }
            }
        }
    } } }
}
