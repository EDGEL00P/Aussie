package com.aussie.tv.ui

import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aussie.tv.BuildConfig
import com.aussie.tv.R
import com.aussie.tv.data.AccountCheck
import com.aussie.tv.data.AppState
import com.aussie.tv.data.AppUpdate
import com.aussie.tv.data.EpgRepository
import com.aussie.tv.data.GuideHealth
import com.aussie.tv.data.Health
import com.aussie.tv.data.HomeRole
import com.aussie.tv.data.IptvRepository
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.Profiles
import com.aussie.tv.data.QrCode
import com.aussie.tv.data.RemoteHub
import com.aussie.tv.data.SettingsStore
import com.aussie.tv.data.TorBoxAuth
import com.aussie.tv.data.TraktAuth
import com.aussie.tv.data.UpdateInfo
import com.aussie.tv.data.attempt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class FieldEdit(val title: String, val hint: String) {
    Playlist("PLAYLIST URL", "https://example.com/playlist.m3u"),
    EpgUrls("XMLTV EPG URLS", "one URL per line, added to the playlist guide"),
    Host("XTREAM SERVER", "http://panel.example.com:8080"),
    User("XTREAM USERNAME", "username"),
    Pass("XTREAM PASSWORD", "password"),
    StalkerUrl("STALKER PORTAL", "http://portal.example.com/c"),
    StalkerMac("STALKER MAC ADDRESS", "00:1A:79:00:00:00"),
    RealDebrid("REAL-DEBRID KEY", "API key"),
    TorBox("TORBOX KEY", "API key"),
    Premiumize("PREMIUMIZE KEY", "API key from premiumize.me/account"),
    OpenRouter("OPENROUTER API KEY", "sk-or-..."),
    Gemini("GOOGLE GEMINI API KEY", "from Google AI Studio"),
    FastCrw("FASTCRW API KEY", "crw_live_..."),
    Rpdb("RPDB API KEY", "rating posters"),
    TopPosters("TOP POSTERS API KEY", "TP-..."),
    Mdblist("MDBLIST API KEY", "API key from mdblist.com"),
    PublicMetaDb("PUBLICMETADB API KEY", "API key"),
    Tmdb("TMDB API KEY (v3)", "TMDB API key"),
    TmdbToken("TMDB READ ACCESS TOKEN", "TMDB read access token (v4)"),
    Fanart("FANART.TV KEY", "personal API key"),
    Tvdb("THETVDB KEY (v4)", "API key"),
    TraktId("TRAKT CLIENT ID", "client ID"),
    TraktSecret("TRAKT CLIENT SECRET", "client secret"),
    TraktToken("TRAKT ACCESS TOKEN", "access token"),
    SimklId("SIMKL CLIENT ID", "client ID from simkl.com/settings/developer"),
    LlmUrl("LLM BASE URL", "https://openrouter.ai/api/v1"),
    LlmKey("LLM API KEY", "sk-..."),
    LlmModel("LLM MODEL", "openai/gpt-4o-mini"),
    ScraperUrls("STREAM SOURCE TEMPLATES", "one per line, with {type} and {id}"),
    ProwlarrUrl("PROWLARR URL", "http://prowlarr:9696"),
    ProwlarrKey("PROWLARR API KEY", "API key"),
    UpdateUrl("UPDATE FILE ADDRESS", "https://example.com/aussie/update.json"),
    TubePoTokenUrl("YOUTUBE PO TOKEN PROVIDER (BGUTIL)", "http://192.168.x.x:4416"),
    SkipTimeout("SKIP BUTTON DURATION", "seconds (2-30)"),
    SeekStep("SEEK STEP", "seconds (2-60)"),
    AutoplayDelay("AUTOPLAY COUNTDOWN", "seconds (3-20)"),
    ScreensaverVideoUrl("SCREENSAVER VIDEO URL", "optional HLS or MP4 stream (blank = theme photos)"),
}

/** The settings categories, in rail order. */
private enum class Section(val title: String, @StringRes val titleRes: Int, val blurb: String, val glyph: Glyph) {
    General("General", R.string.settings_general, "Home screen, setup, device.", Glyph.Home),
    Profiles("Profiles", R.string.settings_profiles, "Favourites and reminders.", Glyph.Person),
    LiveTv("Live TV", R.string.settings_livetv, "Channels, Xtream, the guide.", Glyph.Live),
    Streaming("Streaming", R.string.settings_streaming, "Debrid services and sources.", Glyph.Cinema),
    Accounts("Accounts", R.string.settings_accounts, "Trakt, artwork, metadata.", Glyph.Key),
    Playback("Playback", R.string.settings_playback, "Skipping, resume, controls.", Glyph.Play),
    Appearance("Appearance", R.string.settings_appearance, "Seasons, glass, screensaver.", Glyph.Palette),
    Network("Network", R.string.settings_network, "Secure DNS, phone remote.", Glyph.Wifi),
}

@Composable
fun OptionsScreen(
    state: AppState,
    prefs: Prefs,
    store: SettingsStore,
    modifier: Modifier = Modifier,
    onStartScreensaver: () -> Unit = {},
) {
    var sectionName by rememberSaveable { mutableStateOf(Section.General.name) }
    val section = Section.entries.firstOrNull { it.name == sectionName } ?: Section.General
    var edit by remember { mutableStateOf<FieldEdit?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var setupOpen by remember { mutableStateOf(false) }
    var remoteOn by remember { mutableStateOf(RemoteHub.running) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var profileEdit by remember { mutableStateOf<ProfileEdit?>(null) }
    var profileTick by remember { mutableStateOf(0) }
    var isHome by remember { mutableStateOf(HomeRole.isDefault(context)) }
    var testingXtream by remember { mutableStateOf(false) }
    var installingUpdate by remember { mutableStateOf(false) }
    var pairingJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val railFocus = remember { Section.entries.associateWith { FocusRequester() } }
    // Bumped by "Check again": every live check below re-runs.
    var checkTick by remember { mutableStateOf(0) }
    var placeOpen by remember { mutableStateOf(false) }
    var creditsOpen by remember { mutableStateOf(false) }
    var remoteMapperOpen by remember { mutableStateOf(false) }
    var modelChoices by remember { mutableStateOf<List<String>?>(null) }
    var loadingModels by remember { mutableStateOf(false) }

    // Three panes: the categories, the list, and a detail pane for the focused row.
    // Either side pane collapses, so the list can take the whole frame.
    var railOpen by rememberSaveable { mutableStateOf(true) }
    var detailOpen by rememberSaveable { mutableStateOf(true) }
    var rowDetail by remember { mutableStateOf<RowDetail?>(null) }
    // UP from any row lands on the pane buttons, so both panes stay reachable.
    val paneFocus = remember { FocusRequester() }
    val railWidth by animateDpAsState(if (railOpen) 180.dp else 0.dp, tween(180), label = "rail-width")
    val detailWidth by animateDpAsState(if (detailOpen) 224.dp else 0.dp, tween(180), label = "detail-width")
    // A new category starts with nothing chosen, so the pane shows what the category is for.
    LaunchedEffect(sectionName) { rowDetail = null }

    // The guide comes from the panel's own XMLTV (xmltv.php or the playlist's
    // url-tvg). Read what is stored so the status shows real numbers even when
    // the guide screen has not been opened yet.
    LaunchedEffect(state.iptv) {
        val iptv = state.iptv
        if (iptv != null && iptv.channels.isNotEmpty() && state.guide.isEmpty() && !state.guideLoading) {
            state.loadGuide(prefs, iptv, iptv.channels)
        }
    }

    fun pickModel() {
        if (loadingModels) return
        if (prefs.llmEndpoint.isBlank()) {
            note = "Add an endpoint, then choose a model."
            return
        }
        loadingModels = true
        scope.launch {
            try {
                val list = attempt { AccountCheck.models(prefs.llmEndpoint, prefs.llmSecret) }.getOrDefault(emptyList())
                // No list from the server: fall back to typing the model id.
                if (list.isEmpty()) edit = FieldEdit.LlmModel else modelChoices = list
            } finally {
                loadingModels = false
            }
        }
    }

    // An overview tile opens its category and parks focus on it in the rail,
    // so the rail (which follows focus) does not snap back to General.
    fun jump(target: Section) {
        sectionName = target.name
        runCatching { railFocus.getValue(target).requestFocus() }
    }

    val homeRequest = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        isHome = HomeRole.isDefault(context)
        if (!isHome) note = "AUSSIE isn't your home screen yet. Choose it when Android asks."
    }

    if (setupOpen) {
        BackHandler(enabled = !LocalPlayerActive.current) { setupOpen = false }
        SetupScreen(store, onBack = { setupOpen = false }, modifier)
        return
    }

    fun current(field: FieldEdit): String = when (field) {
        FieldEdit.Playlist -> prefs.m3uUrl
        FieldEdit.EpgUrls -> prefs.epgUrls
        FieldEdit.Host -> prefs.xtreamHost
        FieldEdit.User -> prefs.xtreamUser
        FieldEdit.Pass -> prefs.xtreamPass
        FieldEdit.StalkerUrl -> prefs.stalkerUrl
        FieldEdit.StalkerMac -> prefs.stalkerMac
        FieldEdit.RealDebrid -> prefs.rdKey
        FieldEdit.TorBox -> prefs.tbKey
        FieldEdit.Premiumize -> prefs.pmKey
        FieldEdit.OpenRouter -> prefs.openRouterKey
        FieldEdit.Gemini -> prefs.geminiKey
        FieldEdit.FastCrw -> prefs.fastCrwKey
        FieldEdit.Rpdb -> prefs.rpdbKey
        FieldEdit.TopPosters -> prefs.topPostersKey
        FieldEdit.Mdblist -> prefs.mdblistKey
        FieldEdit.PublicMetaDb -> prefs.publicMetaDbKey
        FieldEdit.Tmdb -> prefs.tmdbKey
        FieldEdit.TmdbToken -> prefs.tmdbToken
        FieldEdit.Fanart -> prefs.fanartKey
        FieldEdit.Tvdb -> prefs.tvdbKey
        FieldEdit.TraktId -> prefs.traktClientId
        FieldEdit.SimklId -> prefs.simklClientId
        FieldEdit.TraktSecret -> prefs.traktClientSecret
        FieldEdit.TraktToken -> prefs.traktAccessToken
        FieldEdit.LlmUrl -> prefs.llmUrl
        FieldEdit.LlmKey -> prefs.llmKey
        FieldEdit.LlmModel -> prefs.llmModel
        FieldEdit.ScraperUrls -> prefs.scraperUrls
        FieldEdit.ProwlarrUrl -> prefs.prowlarrUrl
        FieldEdit.ProwlarrKey -> prefs.prowlarrKey
        FieldEdit.UpdateUrl -> prefs.updateUrl
        FieldEdit.TubePoTokenUrl -> prefs.tubePoTokenUrl
        FieldEdit.SkipTimeout -> prefs.skipButtonSec.toString()
        FieldEdit.SeekStep -> prefs.seekStepSec.toString()
        FieldEdit.AutoplayDelay -> prefs.autoplayCountdownSec.toString()
        FieldEdit.ScreensaverVideoUrl -> prefs.screensaverVideoUrl
    }

    fun save(field: FieldEdit, value: String) {
        store.update { current ->
            when (field) {
                FieldEdit.Playlist -> current.copy(m3uUrl = value)
                FieldEdit.EpgUrls -> current.copy(epgUrls = value)
                FieldEdit.Host -> current.copy(xtreamHost = value)
                FieldEdit.User -> current.copy(xtreamUser = value)
                FieldEdit.Pass -> current.copy(xtreamPass = value)
                FieldEdit.StalkerUrl -> current.copy(stalkerUrl = value.trim())
                FieldEdit.StalkerMac -> current.copy(stalkerMac = value.trim())
                FieldEdit.RealDebrid -> current.copy(rdKey = value)
                FieldEdit.TorBox -> current.copy(tbKey = value)
                FieldEdit.Premiumize -> current.copy(pmKey = value)
                FieldEdit.OpenRouter -> current.copy(openRouterKey = value)
                FieldEdit.Gemini -> current.copy(geminiKey = value)
                FieldEdit.FastCrw -> current.copy(fastCrwKey = value)
                FieldEdit.Rpdb -> current.copy(rpdbKey = value)
                FieldEdit.TopPosters -> current.copy(topPostersKey = value)
                FieldEdit.Mdblist -> current.copy(mdblistKey = value)
                FieldEdit.PublicMetaDb -> current.copy(publicMetaDbKey = value)
                FieldEdit.Tmdb -> current.copy(tmdbKey = value)
                FieldEdit.TmdbToken -> current.copy(tmdbToken = value)
                FieldEdit.Fanart -> current.copy(fanartKey = value)
                FieldEdit.Tvdb -> current.copy(tvdbKey = value)
                FieldEdit.TraktId -> current.copy(traktClientId = value)
                FieldEdit.SimklId -> current.copy(simklClientId = value, simklAccessToken = if (value == current.simklClientId) current.simklAccessToken else "", simklRefreshToken = if (value == current.simklClientId) current.simklRefreshToken else "")
                FieldEdit.TraktSecret -> current.copy(traktClientSecret = value)
                FieldEdit.TraktToken -> current.copy(traktAccessToken = value)
                FieldEdit.LlmUrl -> current.copy(llmUrl = value)
                FieldEdit.LlmKey -> current.copy(llmKey = value)
                FieldEdit.LlmModel -> current.copy(llmModel = value)
                FieldEdit.ScraperUrls -> current.copy(scraperUrls = value)
                FieldEdit.ProwlarrUrl -> current.copy(prowlarrUrl = value)
                FieldEdit.ProwlarrKey -> current.copy(prowlarrKey = value)
                FieldEdit.UpdateUrl -> current.copy(updateUrl = value.trim())
                FieldEdit.TubePoTokenUrl -> current.copy(tubePoTokenUrl = value.trim())
                FieldEdit.SkipTimeout -> current.copy(
                    skipButtonSec = value.toIntOrNull()?.coerceIn(2, 30) ?: current.skipButtonSec,
                )
                FieldEdit.SeekStep -> current.copy(
                    seekStepSec = value.toIntOrNull()?.coerceIn(2, 60) ?: current.seekStepSec,
                )
                FieldEdit.AutoplayDelay -> current.copy(
                    autoplayCountdownSec = value.toIntOrNull()?.coerceIn(3, 20) ?: current.autoplayCountdownSec,
                )
                FieldEdit.ScreensaverVideoUrl -> current.copy(screensaverVideoUrl = value.trim())
            }
        }
    }

    fun makeHome() {
        val request = HomeRole.requestIntent(context)
        when {
            request != null -> runCatching { homeRequest.launch(request) }
                .onFailure { if (!HomeRole.openSystemPicker(context)) note = HOME_HELP }
            HomeRole.isDefault(context) -> isHome = true
            !HomeRole.openSystemPicker(context) -> note = HOME_HELP
        }
    }

    fun testXtream() {
        if (prefs.xtreamHost.isBlank() || prefs.xtreamUser.isBlank() || prefs.xtreamPass.isBlank()) {
            note = "Enter the Xtream server, username and password."
            return
        }
        testingXtream = true
        scope.launch {
            note = attempt { IptvRepository.testXtream(prefs) }
                .getOrElse { "Can't reach the Xtream server. Check the server, username and password." }
            testingXtream = false
        }
    }

    /**
     * Download, check, then open the installer. The file never reaches Android
     * unless it is this app, newer, and signed with the same key.
     */
    fun installUpdate(info: UpdateInfo) {
        if (installingUpdate) return
        installingUpdate = true
        scope.launch {
            try {
                AppUpdate.message = "Downloading ${info.name}..."
                val file = attempt { AppUpdate.download(context, info) }.getOrElse {
                    AppUpdate.message = it.message ?: "The download failed."
                    return@launch
                }
                val problem = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    AppUpdate.problem(context, file, info)
                }
                if (problem != null) {
                    file.delete()
                    AppUpdate.message = problem
                    return@launch
                }
                if (!AppUpdate.canInstall(context)) {
                    AppUpdate.message = "Allow AUSSIE to install apps, then press Install again."
                    AppUpdate.askToAllowInstall(context)
                    return@launch
                }
                AppUpdate.message = null
                runCatching { AppUpdate.install(context, file) }
                    .onFailure { AppUpdate.message = "Android did not open the installer." }
            } finally {
                installingUpdate = false
            }
        }
    }

    fun connectTorBox() {
        pairingJob?.cancel()
        pairingJob = scope.launch {
            val device = attempt { TorBoxAuth.start() }.getOrElse {
                note = it.message ?: "TorBox isn't responding. Try again."
                return@launch
            }
            note = "On your phone, open ${device.friendlyUrl} and enter code ${device.userCode}"
            repeat(device.expiresInSeconds / device.intervalSeconds.coerceAtLeast(1)) {
                delay(device.intervalSeconds * 1000L)
                val key = attempt { TorBoxAuth.poll(device.deviceCode) }.getOrNull()
                if (key != null) {
                    store.update { it.copy(tbKey = key) }
                    note = "TorBox connected."
                    return@launch
                }
            }
            note = "TorBox code expired. Try again."
        }
    }

    fun connectTrakt() {
        val cid = prefs.traktClientId
        val secret = prefs.traktClientSecret
        if (cid.isBlank()) {
            note = "Enter the Trakt client ID first."
            return
        }
        pairingJob?.cancel()
        pairingJob = scope.launch {
            val device = attempt { TraktAuth.requestDeviceCode(cid) }.getOrElse {
                note = if (AccountCheck.isRejected(it)) "Trakt rejected that client ID."
                else it.message ?: "Pairing didn't start. Try again."
                return@launch
            }
            note = "On your phone, open ${device.verificationUrl} and enter code ${device.userCode}"
            repeat(device.expiresIn / device.interval.coerceAtLeast(1) + 1) {
                delay(device.interval * 1000L)
                val polled = attempt { TraktAuth.pollTokens(cid, secret, device.deviceCode) }
                polled.onFailure { err ->
                    val code = (err as? com.aussie.tv.data.HttpStatusException)?.code
                    if (code == 429) {
                        // Trakt asks for a slower poll: wait as long as it says to.
                        delay((err as? com.aussie.tv.data.HttpStatusException)?.retryAfterMs ?: (device.interval * 1000L))
                    }
                    if (code in setOf(401, 403, 404, 409, 410, 418)) {
                        note = when (code) {
                            418 -> "Trakt sign-in was declined on your phone."
                            410 -> "Trakt code expired. Try again."
                            else -> "Trakt rejected the client ID or secret. Check both and try again."
                        }
                        return@launch
                    }
                }
                val tokens = polled.getOrNull()
                if (tokens != null) {
                    store.update { it.copy(traktAccessToken = tokens.access, traktRefreshToken = tokens.refresh, scrobbleEnabled = true) }
                    checkTick++
                    note = "Trakt connected. Your viewing will sync."
                    return@launch
                }
            }
            note = "Trakt code expired. Try again."
        }
    }

    fun connectSimkl() {
        val clientId = prefs.simklClientId
        if (clientId.isBlank()) {
            note = "Add a Simkl client ID. Create one free at simkl.com/settings/developer."
            return
        }
        pairingJob?.cancel()
        pairingJob = scope.launch {
            val device = attempt { com.aussie.tv.data.Simkl.requestDeviceCode(clientId) }.getOrElse {
                note = if (AccountCheck.isRejected(it)) "Simkl didn't accept that client ID. Use an AUTH V2 app."
                else it.message ?: "Pairing didn't start. Try again."
                return@launch
            }
            note = "On your phone, open ${device.verificationUrl} and approve code ${device.userCode}"
            var interval = device.interval
            val deadline = System.currentTimeMillis() + device.expiresIn * 1000L
            while (System.currentTimeMillis() < deadline) {
                delay(interval * 1000L)
                val polled = attempt {
                    com.aussie.tv.data.Simkl.pollTokens(clientId, device.deviceCode) { interval += 5 }
                }
                polled.onFailure { err ->
                    if (AccountCheck.isRejected(err)) {
                        note = "Simkl rejected the client ID or code. Check it and try again."
                        return@launch
                    }
                }
                val tokens = polled.getOrNull()
                if (tokens != null) {
                    store.update { it.copy(simklAccessToken = tokens.access, simklRefreshToken = tokens.refresh, scrobbleEnabled = true) }
                    checkTick++
                    note = "Simkl connected. Your viewing will sync."
                    return@launch
                }
            }
            note = "Simkl code expired. Try again."
        }
    }

    Row(modifier.padding(bottom = 8.dp)) {
        // Pane 1: the categories. Coming back from the list lands on the open category.
        if (railWidth > 0.dp) {
            Box(
                Modifier
                    .width(railWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(Radii.xl))
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.58f))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(Radii.xl)),
            ) {
                Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 12.dp)) {
                    Txt(
                        "SETTINGS",
                        slab(11.sp, MaterialTheme.colorScheme.primary, 2.4.sp),
                        Modifier.padding(start = 12.dp, bottom = 8.dp),
                        maxLines = 1,
                    )
                    // Entering the rail (LEFT from the list, DOWN from the nav bar) always lands
                    // on the open category. Without this the nearest row takes focus and, as the
                    // rail follows focus, switches the list away. The category list scrolls, so
                    // the last one is never cut off at a large font scale.
                    Column(
                        Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .focusProperties {
                                onEnter = {
                                    val target = Section.entries.firstOrNull { it.name == sectionName } ?: Section.General
                                    runCatching { railFocus.getValue(target).requestFocus() }
                                }
                            }
                            .focusGroup(),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Section.entries.forEachIndexed { index, item ->
                            RailItem(index + 1, item, item == section, railFocus.getValue(item)) {
                                sectionName = item.name
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
        }

        // The weight sits on the Crossfade, not on the Column inside it: a modifier
        // inside the crossfade never reaches the Row, so the list would take the
        // whole row and push the detail pane off the screen.
        Crossfade(
            targetState = section,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            animationSpec = tween(180),
            label = "settings-section",
        ) { section ->
            Column(
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(Radii.xl))
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.78f))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(Radii.xl)),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp, top = 14.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(36.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f), RoundedCornerShape(Radii.lg)),
                        contentAlignment = Alignment.Center,
                    ) { GlyphIcon(section.glyph, 18.dp, MaterialTheme.colorScheme.primary) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Txt(stringResource(section.titleRes), cond(23.sp, MaterialTheme.colorScheme.onSurface, 1.2.sp), maxLines = 1)
                        Spacer(Modifier.height(1.dp))
                        Txt(section.blurb, body(12.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                    }
                    Spacer(Modifier.width(8.dp))
                    // Both side panes open and close from here, so the list can take the frame.
                    PaneToggle(Glyph.Layers, railOpen, Modifier.focusRequester(paneFocus)) { railOpen = !railOpen }
                    Spacer(Modifier.width(4.dp))
                    PaneToggle(Glyph.Info, detailOpen) { detailOpen = !detailOpen }
                }
                Hairline(Modifier.padding(horizontal = 20.dp))
                Column(
                    Modifier
                        .weight(1f)
                        .focusGroup()
                        .focusRestorer()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 20.dp),
                ) {
                    CompositionLocalProvider(LocalRowDetail provides { rowDetail = it }) {
                    when (section) {
                        Section.General -> {
                            val hasSource = prefs.hasIptv
                            val debrid = listOfNotNull(
                                "Real-Debrid".takeIf { prefs.rdKey.isNotBlank() },
                                "TorBox".takeIf { prefs.tbKey.isNotBlank() },
                                "Premiumize".takeIf { prefs.pmKey.isNotBlank() },
                            )
                            GroupTitle("Overview")
                            val rd = rememberHealth("rd", prefs.rdKey, checkTick) { AccountCheck.realDebrid(prefs.rdKey) }
                            val tb = rememberHealth("tb", prefs.tbKey, checkTick) { AccountCheck.torBox(prefs.tbKey) }
                            val pm = rememberHealth("pm", prefs.pmKey, checkTick) { AccountCheck.premiumize(prefs.pmKey) }
                            val working = listOfNotNull(
                                "Real-Debrid".takeIf { rd.state == Health.State.Ok || rd.state == Health.State.Warn },
                                "TorBox".takeIf { tb.state == Health.State.Ok || tb.state == Health.State.Warn },
                                "Premiumize".takeIf { pm.state == Health.State.Ok || pm.state == Health.State.Warn },
                            )
                            val trakt = rememberHealth("trakt", prefs.traktClientId, prefs.traktAccessToken, checkTick) {
                                AccountCheck.traktUser(prefs)
                            }
                            // Two tiles to a row: the list pane is narrow, so four across
                            // would squeeze every value to a few letters.
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OverviewTile(
                                        "Live TV",
                                        when {
                                            !hasSource -> "Not configured"
                                            state.iptv == null -> "Loading..."
                                            else -> plural(state.iptv?.channels?.size ?: 0, "channel")
                                        },
                                        hasSource && state.iptv != null,
                                        Modifier.weight(1f),
                                    ) { jump(Section.LiveTv) }
                                    OverviewTile(
                                        "Guide",
                                        when {
                                            state.guideLoading -> "Loading..."
                                            state.guide.isEmpty() -> "No listings yet"
                                            else -> plural(state.guide.size, "channel")
                                        },
                                        state.guide.isNotEmpty(),
                                        Modifier.weight(1f),
                                    ) { jump(Section.LiveTv) }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OverviewTile(
                                        "Debrid",
                                        when {
                                            debrid.isEmpty() -> "Not connected"
                                            working.isNotEmpty() -> working.joinToString(" + ")
                                            rd.state == Health.State.Checking || tb.state == Health.State.Checking -> "Checking..."
                                            else -> "Key not accepted"
                                        },
                                        working.isNotEmpty(),
                                        Modifier.weight(1f),
                                    ) { jump(Section.Streaming) }
                                    OverviewTile(
                                        "Trakt",
                                        when (trakt.state) {
                                            Health.State.Ok -> trakt.summary.substringBefore(" \u00B7")
                                            Health.State.Bad -> "Pair again"
                                            else -> trakt.summary
                                        },
                                        trakt.state == Health.State.Ok,
                                        Modifier.weight(1f),
                                    ) { jump(Section.Accounts) }
                                }
                            }
                            Card("Home screen") {
                                ToggleRow(
                                    "Categories dropdown",
                                    "Adds a categories button to Home. It opens an On Demand collection in its full grid.",
                                    prefs.homeCategories,
                                ) { store.update { it.copy(homeCategories = !it.homeCategories) } }
                                if (isHome) {
                                    StatusRow(
                                        "AUSSIE is your home screen",
                                        "The Home button always opens AUSSIE.",
                                        "Default",
                                        MaterialTheme.colorScheme.success,
                                    )
                                } else {
                                    SettingRow(
                                        "Make AUSSIE your home screen",
                                        "Android will ask once. Choose AUSSIE.",
                                        "Set default",
                                        onClick = ::makeHome,
                                    )
                                }
                            }
                            Card("Quick setup") {
                                SettingRow(
                                    "Set up from your phone",
                                    "Add playlists and keys from your phone on the same Wi-Fi.",
                                    null,
                                ) { setupOpen = true }
                                val remapCount = remember(remoteMapperOpen) {
                                    com.aussie.tv.data.RemoteRemapStore.ensureLoaded(context).size
                                }
                                SettingRow(
                                    stringResource(R.string.remote_mapper_title),
                                    "Map physical remote buttons to AUSSIE tabs, overlays, or apps (Tap / Double-tap / Hold).",
                                    if (remapCount == 0) "Not set" else "$remapCount mapped",
                                ) { remoteMapperOpen = true }
                            }
                            Card("About") {
                                SettingRow(
                                    "Weather location",
                                    if (prefs.hasPlace) "Search for a city to change it."
                                    else "Set automatically from this device and your internet connection.",
                                    state.weather?.place ?: prefs.placeName.ifBlank { "Automatic" },
                                ) { placeOpen = true }
                                if (prefs.hasPlace) {
                                    SettingRow("Use automatic location", "Find the city from this device and your internet connection.", null) {
                                        store.update { it.copy(placeName = "", latitude = 0.0, longitude = 0.0) }
                                    }
                                }
                                val photoCount = remember { photoCredits(context).size }
                                SettingRow(
                                    "Photo credits",
                                    "Every artwork author and licence is listed.",
                                    "$photoCount photos",
                                ) { creditsOpen = true }
                                StatusRow("Version", null, "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                                val found = AppUpdate.available
                                SettingRow(
                                    "App updates",
                                    AppUpdate.message ?: when {
                                        prefs.updateUrl.isBlank() ->
                                            "Set the address of the update file to check for a newer AUSSIE."
                                        found != null -> "Version ${found.name} is ready to install."
                                        else -> "Reads the update file you set below."
                                    },
                                    when {
                                        AppUpdate.busy -> "Checking..."
                                        found != null -> "Check again"
                                        else -> "Check now"
                                    },
                                ) { scope.launch { AppUpdate.refresh(prefs.updateUrl) } }
                                SettingRow(
                                    "Update file address",
                                    "The update.json address. Empty turns the check off.",
                                    prefs.updateUrl.ifBlank { "Not set" },
                                ) { edit = FieldEdit.UpdateUrl }
                                if (found != null) {
                                    SettingRow(
                                        "Install ${found.name}",
                                        found.notes.ifBlank {
                                            "Downloads the APK, checks it, then opens the installer."
                                        },
                                        "Install",
                                    ) { installUpdate(found) }
                                }
                                StatusRow("Privacy", "Your keys and sign-ins stay private to this device.", null)
                            }
                        }

                        Section.Profiles -> {
                            val profiles = remember(state.profile, profileTick) { Profiles.all(context) }
                            val reminderCount = remember(state.profile, profileTick) { state.reminders.all().size }
                            // Disambiguate duplicate display names so every profile remains selectable by id (L15).
                            val counts = HashMap<String, Int>()
                            val labelled = profiles.map { p ->
                                val base = p.name.uppercase()
                                val n = (counts[base] ?: 0) + 1
                                counts[base] = n
                                p to if (n == 1) base else "$base ($n)"
                            }
                            val activeLabel = labelled.firstOrNull { it.first.id == state.profile.id }?.second
                                ?: state.profile.name.uppercase()
                            GroupTitle("Who's watching?")
                            SegmentBar(labelled.map { it.second }, activeLabel) { label ->
                                labelled.firstOrNull { it.second == label }?.first?.let { state.switchProfile(it.id) }
                            }
                            Card(null) {
                                StatusRow(
                                    state.profile.name,
                                    "${plural(state.favouriteChannels.size, "favourite channel")} - " +
                                        plural(reminderCount, "reminder"),
                                    "Active",
                                    MaterialTheme.colorScheme.success,
                                )
                            }
                            Card("Manage") {
                                SettingRow("Add a profile", null, null) { profileEdit = ProfileEdit.Add }
                                SettingRow("Rename this profile", null, state.profile.name) {
                                    profileEdit = ProfileEdit.Rename
                                }
                                if (state.profile.id != Profiles.MAIN) {
                                    SettingRow(
                                        "Remove this profile",
                                        "Deletes its favourites, watch history and reminders.",
                                        null,
                                        danger = true,
                                    ) {
                                        Profiles.remove(context, state.profile.id)
                                        state.switchProfile(Profiles.MAIN)
                                        profileTick++
                                    }
                                }
                                SettingRow(
                                    "Import from another AUSSIE device",
                                    "Turn on its phone remote, then enter its address and PIN.",
                                    null,
                                ) { profileEdit = ProfileEdit.Pull }
                            }
                        }

                        Section.LiveTv -> {
                            val xtream = rememberHealth("xtream", prefs.xtreamHost, prefs.xtreamUser, prefs.xtreamPass, checkTick) {
                                AccountCheck.xtream(prefs)
                            }
                            Card("Playlist") {
                                SettingRow(
                                    "Playlist URL",
                                    when {
                                        prefs.m3uUrl.isBlank() -> "The M3U address from your provider."
                                        state.iptv == null -> "Loading playlist..."
                                        else -> "Loaded ${plural(state.iptv?.channels?.size ?: 0, "channel")}."
                                    },
                                    show(prefs.m3uUrl),
                                ) { edit = FieldEdit.Playlist }
                                SettingRow(
                                    "Additional guide sources",
                                    "Extra XMLTV guides, merged with the playlist guide.",
                                    count(prefs.epgUrls),
                                ) { edit = FieldEdit.EpgUrls }
                            }
                            Card("Xtream Codes") {
                                SettingRow("Server", "Your provider's address, including the port.", show(prefs.xtreamHost)) { edit = FieldEdit.Host }
                                SettingRow("Username", null, show(prefs.xtreamUser)) { edit = FieldEdit.User }
                                SettingRow("Password", null, mask(prefs.xtreamPass)) { edit = FieldEdit.Pass }
                                SettingRow("Account", "Signs in with the details above. Select to check again.", null, health = xtream) {
                                    checkTick++
                                }
                            }
                            Card("Stalker portal") {
                                SettingRow(
                                    "Portal address",
                                    "The address your provider gave, with the MAC address below.",
                                    show(prefs.stalkerUrl),
                                ) { edit = FieldEdit.StalkerUrl }
                                SettingRow(
                                    "MAC address",
                                    "The MAC the provider tied to your box. A portal wins over the sources above.",
                                    show(prefs.stalkerMac),
                                ) { edit = FieldEdit.StalkerMac }
                            }
                            Card("Status") {
                                StatusRow("Source", null, state.iptv?.sourceLabel ?: "Not loaded")
                                StatusRow(
                                    "Channels",
                                    state.iptv?.let {
                                        listOfNotNull(
                                            it.hiddenChannels.takeIf { n -> n > 0 }?.let { n -> "$n from other regions hidden" },
                                            it.unresolvedChannels.takeIf { n -> n > 0 }?.let { n -> "$n with no region" },
                                        ).joinToString(" - ").ifBlank { null }
                                    },
                                    state.iptv?.let { "${it.channels.size} live - ${it.movies.size} films" } ?: "Not loaded",
                                )
                                StatusRow(
                                    "Programme guide",
                                    state.epgSources.joinToString(", ").ifBlank { null },
                                    when {
                                        state.guideLoading -> "Loading..."
                                        state.guide.isEmpty() -> "No listings yet"
                                        else -> plural(state.guide.size, "channel")
                                    },
                                )
                                val health = state.epgHealth
                                StatusRow(
                                    "Guide health",
                                    when {
                                        health == null -> "Shown after the next guide load."
                                        else -> guideGaps(health)
                                    },
                                    health?.let(::guideCoverage),
                                    health = health?.takeIf { it.dropped }?.let {
                                        Health.warn(
                                            "Limit reached: " + thousands(EpgRepository.MAX_LOADED_PROGRAMMES) +
                                                " programmes loaded, so some channels have no listings.",
                                        )
                                    },
                                )
                                StatusRow(
                                    "Matched automatically",
                                    null,
                                    plural(state.epgMatches.count { it.autoApply && it.type != "id" }, "channel"),
                                )
                                StatusRow("Sports events", null, "${state.sportsEvents.size} found")
                            }
                        }

                        Section.Streaming -> {
                            val rd = rememberHealth("rd", prefs.rdKey, checkTick) { AccountCheck.realDebrid(prefs.rdKey) }
                            val tb = rememberHealth("tb", prefs.tbKey, checkTick) { AccountCheck.torBox(prefs.tbKey) }
                            val scrapers = rememberHealth("scrapers", prefs.scraperUrls, checkTick) { AccountCheck.scrapers(prefs.scraperUrls) }
                            val prowlarr = rememberHealth("prowlarr", prefs.prowlarrUrl, prefs.prowlarrKey, checkTick) {
                                AccountCheck.prowlarr(prefs.prowlarrUrl, prefs.prowlarrKey)
                            }
val pm = rememberHealth("pm", prefs.pmKey, checkTick) { AccountCheck.premiumize(prefs.pmKey) }
                            Card("Debrid") {
                                SettingRow("Real-Debrid", "API key from real-debrid.com/apitoken", null, health = rd) {
                                    edit = FieldEdit.RealDebrid
                                }
                                SettingRow("TorBox", "API key from torbox.app/settings, or pair below.", null, health = tb) {
                                    edit = FieldEdit.TorBox
                                }
SettingRow("Premiumize", "API key from premiumize.me/account.", null, health = pm) {
    edit = FieldEdit.Premiumize
}
                                if (prefs.tbKey.isBlank()) {
                                    SettingRow("Pair TorBox", "Get a code to enter on your phone.", null, onClick = ::connectTorBox)
                                }
                                StatusRow("Cloud library", "Everything saved to your debrid accounts.", plural(state.debrid.size, "title"))
                            }
                            Card("Sources") {
                                SettingRow(
                                    "Stream add-ons",
                                    "Torrentio or AIOStreams manifest URLs, one per line.",
                                    null,
                                    health = scrapers,
                                ) { edit = FieldEdit.ScraperUrls }
                                SettingRow("Prowlarr server", show(prefs.prowlarrUrl).takeIf { prefs.prowlarrUrl.isNotBlank() }, null, health = prowlarr) {
                                    edit = FieldEdit.ProwlarrUrl
                                }
                                SettingRow("Prowlarr API key", "Found under Settings > General in Prowlarr.", mask(prefs.prowlarrKey)) {
                                    edit = FieldEdit.ProwlarrKey
                                }
                            }
                            Card("More integrations") {
                                val tp = rememberHealth("topposters", prefs.topPostersKey, checkTick) { AccountCheck.topPosters(prefs.topPostersKey) }
                                val rp = rememberHealth("rpdb", prefs.rpdbKey, checkTick) { AccountCheck.rpdb(prefs.rpdbKey) }
                                val ml = rememberHealth("mdblist", prefs.mdblistKey, checkTick) { AccountCheck.mdblist(prefs.mdblistKey) }
                                val fc = rememberHealth("fastcrw", prefs.fastCrwKey, checkTick) { AccountCheck.fastCrw(prefs.fastCrwKey) }
                                val pd = rememberHealth("publicmetadb", prefs.publicMetaDbKey, checkTick) { AccountCheck.publicMetaDb(prefs.publicMetaDbKey) }
                                SettingRow("fastCRW", "Web results behind the AI answer in search.", null, health = fc) { edit = FieldEdit.FastCrw }
                                SettingRow("RPDB", "Rating posters on every title card.", null, health = rp) { edit = FieldEdit.Rpdb }
                                SettingRow("TOP Posters", "Rating posters. Chosen ahead of RPDB when both keys are saved.", null, health = tp) {
                                    edit = FieldEdit.TopPosters
                                }
                                SettingRow("MDBList", "Adds its Trending and Most Popular charts to On Demand.", null, health = ml) {
                                    edit = FieldEdit.Mdblist
                                }
                                SettingRow("PublicMetaDB", "Community intro and credits times for the player.", null, health = pd) {
                                    edit = FieldEdit.PublicMetaDb
                                }
                                StatusRow(
                                    "AI answer",
                                    null,
                                    if (prefs.llmEndpoint.isBlank() || prefs.llmSecret.isBlank()) "Needs an endpoint and a key under Accounts" else "On in search",
                                )
                            }
                        }
                        Section.Accounts -> {
                            val client = rememberHealth("trakt-client", prefs.traktClientId, checkTick) { AccountCheck.traktClient(prefs.traktClientId) }
                            val simkl = rememberHealth("simkl", prefs.simklClientId, prefs.simklAccessToken, checkTick) { AccountCheck.simklUser(prefs) }
                            val user = rememberHealth("trakt", prefs.traktClientId, prefs.traktAccessToken, checkTick) {
                                AccountCheck.traktUser(prefs)
                            }
                            val tmdb = rememberHealth("tmdb", prefs.tmdbKey, checkTick) { AccountCheck.tmdb(prefs.tmdbKey) }
                            val tmdbToken = rememberHealth("tmdb-token", prefs.tmdbToken, checkTick) { AccountCheck.tmdbToken(prefs.tmdbToken) }
                            val fanart = rememberHealth("fanart", prefs.fanartKey, checkTick) { AccountCheck.fanart(prefs.fanartKey) }
                            val or = rememberHealth("openrouter", prefs.openRouterKey, checkTick) { AccountCheck.openRouter(prefs.openRouterKey) }
                            val gm = rememberHealth("gemini", prefs.geminiKey, checkTick) { AccountCheck.gemini(prefs.geminiKey) }
                            val tvdb = rememberHealth("tvdb", prefs.tvdbKey, checkTick) { AccountCheck.tvdb(prefs.tvdbKey) }
                            val llm = rememberHealth("llm", prefs.llmEndpoint, prefs.llmSecret, prefs.llmModel, checkTick) {
                                AccountCheck.llm(prefs.llmEndpoint, prefs.llmSecret, prefs.llmModel)
                            }
                            Card("Trakt") {
                                SettingRow("Client ID", "Create an app at trakt.tv/oauth/applications", null, health = client) {
                                    edit = FieldEdit.TraktId
                                }
                                SettingRow("Client secret", null, mask(prefs.traktClientSecret)) { edit = FieldEdit.TraktSecret }
                                SettingRow(
                                    "Signed in as",
                                    if (user.state == Health.State.Ok) "Select to pair again." else "Select to pair with a code on your phone.",
                                    null,
                                    health = user,
                                    onClick = ::connectTrakt,
                                )
                                SettingRow("Access token", "Enter a token instead of pairing.", mask(prefs.traktAccessToken)) {
                                    edit = FieldEdit.TraktToken
                                }
                            }
                            Card("Simkl") {
                                SettingRow("Client ID", "Create an AUTH V2 app at simkl.com/settings/developer", show(prefs.simklClientId)) {
                                    edit = FieldEdit.SimklId
                                }
                                SettingRow(
                                    "Signed in as",
                                    if (simkl.state == Health.State.Ok) "Select to pair again." else "Select to pair with a code on your phone.",
                                    null,
                                    health = simkl,
                                    onClick = ::connectSimkl,
                                )
                            }
                            Card("Artwork and metadata") {
                                SettingRow("TMDB API key", "From themoviedb.org/settings/api", null, health = tmdb) {
                                    edit = FieldEdit.Tmdb
                                }
                                SettingRow("TMDB read access token", "Used instead of the API key when both are set.", null, health = tmdbToken) {
                                    edit = FieldEdit.TmdbToken
                                }
                                SettingRow("fanart.tv", "Personal key from fanart.tv/get-an-api-key", null, health = fanart) {
                                    edit = FieldEdit.Fanart
                                }
                                SettingRow("TheTVDB", "v4 API key from thetvdb.com/api-information", null, health = tvdb) {
                                    edit = FieldEdit.Tvdb
                                }
                            }
                            Card("AI assistant") {
                                SettingRow("Endpoint", "Any OpenAI-compatible service, such as OpenRouter.", show(prefs.llmUrl)) {
                                    edit = FieldEdit.LlmUrl
                                }
                                SettingRow("API key", null, mask(prefs.llmKey)) { edit = FieldEdit.LlmKey }
                                SettingRow("OpenRouter key", "Stands in when the endpoint and key above are blank.", null, health = or) { edit = FieldEdit.OpenRouter }
                                SettingRow("Gemini key", "Stands in the same way, through its OpenAI-compatible endpoint.", null, health = gm) { edit = FieldEdit.Gemini }
                                SettingRow(
                                    "Model",
                                    if (loadingModels) "Loading models..." else "Choose from this service's models.",
                                    show(prefs.llmModel),
                                    onClick = ::pickModel,
                                )
                                StatusRow("Connection", null, null, health = llm)
                            }
                        }

                        Section.Playback -> {
                            Card("Skip behaviour") {
                                ToggleRow("Skip intros automatically", null, prefs.autoSkipIntro) {
                                    store.update { it.copy(autoSkipIntro = !it.autoSkipIntro) }
                                }
                                ToggleRow("Skip credits automatically", null, prefs.autoSkipOutro) {
                                    store.update { it.copy(autoSkipOutro = !it.autoSkipOutro) }
                                }
                                ToggleRow("AniSkip lookups", "Finds intro and credits times for anime.", prefs.aniskipEnabled) {
                                    store.update { it.copy(aniskipEnabled = !it.aniskipEnabled) }
                                }
                                StepperRow(
                                    "Skip button time",
                                    "How long the skip button stays on screen.",
                                    prefs.skipButtonSec,
                                    2..30,
                                ) { v -> store.update { it.copy(skipButtonSec = v) } }
                            }
                            Card("Continue watching") {
                                ToggleRow("Resume where you left off", null, prefs.resumeEnabled) {
                                    store.update { it.copy(resumeEnabled = !it.resumeEnabled) }
                                }
                                ToggleRow("Autoplay next episode", null, prefs.autoplayNext) {
                                    store.update { it.copy(autoplayNext = !it.autoplayNext) }
                                }
                                StepperRow(
                                    "Autoplay countdown",
                                    "Time before the next episode starts.",
                                    prefs.autoplayCountdownSec,
                                    3..20,
                                ) { v -> store.update { it.copy(autoplayCountdownSec = v) } }
                                ToggleRow("Sync what you watch", "Shares your progress with Trakt and Simkl once paired.", prefs.scrobbleEnabled) {
                                    store.update { it.copy(scrobbleEnabled = !it.scrobbleEnabled) }
                                }
                                ToggleRow(
                                    "Publish to Android TV Watch Next",
                                    "Syncs in-progress movies and episodes to the system Watch Next channel.",
                                    prefs.watchNext,
                                ) {
                                    store.update { it.copy(watchNext = !it.watchNext) }
                                }
                            }
                            Card("Connections") {
                                StepperRow(
                                    "Streams at once",
                                    "Streams your provider allows. Auto uses the count the account reports. Multiview needs 2 or more.",
                                    prefs.streamLimit,
                                    0..4,
                                    format = { v -> if (v == 0) "Auto" else "$v" },
                                ) { v -> store.update { it.copy(streamLimit = v) } }
                            }
                            Card("Live sports") {
                                ToggleRow(
                                    "Live scorebug",
                                    "Shows the score and clock over live matches and on channel cards.",
                                    prefs.scorebug,
                                ) {
                                    store.update { it.copy(scorebug = !it.scorebug) }
                                }
                            }
                            Card("Controls") {
                                StepperRow(
                                    "Seek step",
                                    "How far left and right jump during playback.",
                                    prefs.seekStepSec,
                                    2..60,
                                ) { v -> store.update { it.copy(seekStepSec = v) } }
                            }
                        }

                        Section.Appearance -> {
                            val active = Presets.resolve(prefs.theme)
                            val seasonSelection = when {
                                prefs.theme == Presets.AUTO -> "AUTO"
                                active.kind == PresetKind.SEASON -> active.label.uppercase()
                                else -> ""
                            }
                            val holidaySelection = if (active.kind == PresetKind.HOLIDAY) active.label.uppercase() else ""
                            // HolidayIcons uses the On Demand shelf keys for two of the holidays.
                            fun iconFor(p: ThemePreset) = HolidayIcons.forKey(
                                when (p) {
                                    ThemePreset.LabourDay -> "labour"
                                    ThemePreset.KingsBirthday -> "kings"
                                    else -> p.key
                                }
                            )
                            val holidayIcons = Presets.holidays.mapNotNull { p -> iconFor(p)?.let { p.label.uppercase() to it } }.toMap()
                            // Three chips per row fits cleanly inside the middle pane with both side panes open (V4).
                            val holidayRows = Presets.holidays.chunked(3)

                            fun setPreset(label: String) {
                                val chosen = if (label == "AUTO") {
                                    Presets.AUTO
                                } else {
                                    ThemePreset.entries.firstOrNull { it.label.uppercase() == label }?.key ?: Presets.AUTO
                                }
                                store.update { it.copy(theme = chosen) }
                            }

                            // The chosen theme's own photograph, so the theme is picked
                            // on the art rather than on a word.
                            Card(null) {
                                Row(
                                    Modifier.fillMaxWidth().padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        Modifier
                                            .width(196.dp)
                                            .height(110.dp)
                                            .clip(CardShape)
                                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CardShape),
                                    ) {
                                        Image(
                                            painter = painterResource(active.art),
                                            contentDescription = null,
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop,
                                        )
                                    }
                                    Spacer(Modifier.width(16.dp))
                                    Column(Modifier.weight(1f)) {
                                        Txt("CURRENT THEME", cond(11.sp, MaterialTheme.colorScheme.muted, 2.2.sp), maxLines = 1)
                                        Spacer(Modifier.height(4.dp))
                                        Txt(active.label, display(20.sp), maxLines = 1)
                                        Spacer(Modifier.height(3.dp))
                                        Txt(active.scene, body(14.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 2)
                                        Spacer(Modifier.height(5.dp))
                                        Txt(
                                            if (prefs.theme == Presets.AUTO) {
                                                "Picked from the calendar"
                                            } else {
                                                "Picked by hand"
                                            },
                                            cond(12.sp, MaterialTheme.colorScheme.muted, 1.6.sp),
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                            GroupTitle("Surf season")
                            SegmentBar(listOf("AUTO") + Presets.seasons.map { it.label.uppercase() }, seasonSelection) {
                                setPreset(it)
                            }
                            GroupTitle("Queensland holiday")
                            holidayRows.forEachIndexed { index, row ->
                                if (index > 0) Spacer(Modifier.height(10.dp))
                                SegmentBar(
                                    row.map { it.label.uppercase() },
                                    holidaySelection,
                                    icons = holidayIcons,
                                ) { setPreset(it) }
                            }
                            GroupTitle("Wallpaper")
                            ToggleRow(
                                "Sofadrop backdrops",
                                "Rotates movie and TV stills from Sofadrop over the theme photograph while that app is installed.",
                                prefs.sofaBackdrop,
                            ) {
                                store.update { it.copy(sofaBackdrop = !it.sofaBackdrop) }
                            }
                            GroupTitle("Glass & feedback")
                            val glassSelected = GlassStyle.fromKey(prefs.glassStyle).label
                            SegmentBar(
                                GlassStyle.entries.map { it.label },
                                glassSelected,
                            ) { pick ->
                                val chosen = GlassStyle.entries.firstOrNull { it.label == pick } ?: GlassStyle.Frosted
                                store.update { it.copy(glassStyle = chosen.key) }
                            }
                            Spacer(Modifier.height(10.dp))
                            ToggleRow(
                                "UI click sounds",
                                "Plays soft navigation ticks and selection clicks on remote presses.",
                                prefs.uiClicks,
                            ) {
                                store.update { it.copy(uiClicks = !it.uiClicks) }
                            }
                            Card("Ambient screensaver") {
                                SettingRow(
                                    stringResource(R.string.screensaver_start),
                                    "Shows clock, local weather, active playback and rotating theme scenes with OLED drift.",
                                    "Launch",
                                ) { onStartScreensaver() }
                                SettingRow(
                                    stringResource(R.string.screensaver_system),
                                    "Select AUSSIE Ambient as your Android TV system screensaver.",
                                    "Open",
                                ) { com.aussie.tv.screensaver.AussieDreamService.openDreamSettings(context) }
                                SettingRow(
                                    "Video backdrop URL",
                                    "Optional slow-motion MP4/HLS video stream for the screensaver (blank = seasonal photos).",
                                    prefs.screensaverVideoUrl.ifBlank { "Theme photos" },
                                ) { edit = FieldEdit.ScreensaverVideoUrl }
                            }
                            GroupTitle("Clock")
                            SegmentBar(
                                listOf("24 HOUR", "12 HOUR"),
                                if (prefs.clock24) "24 HOUR" else "12 HOUR",
                            ) { pick ->
                                store.update { it.copy(clock24 = pick == "24 HOUR") }
                            }
                        }

                        Section.Network -> {
                            Card("Privacy") {
                                ToggleRow(
                                    "Secure DNS",
                                    "Looks up addresses over HTTPS to keep them private.",
                                    prefs.secureDns,
                                ) { store.update { it.copy(secureDns = !it.secureDns) } }
                            }
                            Card("YouTube") {
                                SettingRow(
                                    "PO token provider",
                                    "Optional local/external token endpoint for YouTube playback (blank = off).",
                                    prefs.tubePoTokenUrl.ifBlank { "Not set" },
                                ) { edit = FieldEdit.TubePoTokenUrl }
                            }
                            Card("Phone remote") {
                                ToggleRow(
                                    "Phone remote",
                                    if (remoteOn) "On - PIN ${RemoteHub.pin}" else "Control AUSSIE from a phone on the same Wi-Fi.",
                                    remoteOn,
                                ) {
                                    remoteOn = if (remoteOn) {
                                        RemoteHub.stop()
                                        false
                                    } else {
                                        val started = runCatching { RemoteHub.start(context) }.getOrDefault(false)
                                        if (!started) note = "The phone remote couldn't start. Try again."
                                        started
                                    }
                                }
                                if (remoteOn) RemotePanel()
                            }
                        }
                    }
                    }
                }
            }
        }

        // Pane 3: what the focused row means, with its value and what pressing OK does.
        if (detailWidth > 0.dp) {
            Spacer(Modifier.width(12.dp))
            Box(
                Modifier
                    .width(detailWidth)
                    .fillMaxHeight()
                    .glassPanel(
                        shape = RoundedCornerShape(Radii.xl),
                        fallbackFill = MaterialTheme.colorScheme.background.copy(alpha = 0.58f),
                        borderColor = MaterialTheme.colorScheme.outlineVariant,
                        elevated = false,
                    ),
            ) { DetailPane(rowDetail, section) }
        }
    }

    edit?.let { field ->
        TextInputDialog(
            title = field.title,
            hint = field.hint,
            initial = current(field),
            onDismiss = { edit = null },
            multiline = field == FieldEdit.EpgUrls || field == FieldEdit.ScraperUrls,
        ) { value ->
            save(field, value.trim())
            edit = null
        }
    }

    profileEdit?.let { kind ->
        TextInputDialog(
            title = when (kind) {
                ProfileEdit.Add -> "NEW PROFILE"
                ProfileEdit.Rename -> "RENAME PROFILE"
                ProfileEdit.Pull -> "IMPORT PROFILES"
            },
            hint = when (kind) {
                ProfileEdit.Pull -> "Device address and PIN, e.g. 192.168.8.50 4821 (phone remote on)"
                else -> "Name"
            },
            initial = if (kind == ProfileEdit.Rename) state.profile.name else "",
            onDismiss = { profileEdit = null },
        ) { value ->
            profileEdit = null
            if (value.isBlank()) return@TextInputDialog
            when (kind) {
                ProfileEdit.Add -> {
                    val made = Profiles.add(context, value.trim())
                    state.switchProfile(made.id)
                }
                ProfileEdit.Rename -> {
                    Profiles.rename(context, state.profile.id, value.trim())
                    state.reloadProfiles()
                }
                ProfileEdit.Pull -> scope.launch {
                    note = attempt { Profiles.pull(context, value) }
                        .map { count ->
                            state.reloadProfiles()
                            "Imported $count profiles with their favourites, history and reminders."
                        }
                        .getOrElse { it.message ?: "That device isn't responding." }
                    profileTick++
                }
            }
            profileTick++
        }
    }

    if (placeOpen) {
        PlaceSearchDialog(store, onDismiss = { placeOpen = false })
    }

    if (creditsOpen) {
        CreditsDialog(onDismiss = { creditsOpen = false })
    }

    if (remoteMapperOpen) {
        RemoteMapperDialog(
            installedApps = state.apps,
            onDismiss = { remoteMapperOpen = false },
        )
    }

    modelChoices?.let { list ->
        ChoiceDialog(
            title = "CHOOSE A MODEL",
            options = list,
            selected = prefs.llmModel,
            onDismiss = { modelChoices = null },
        ) { picked ->
            store.update { it.copy(llmModel = picked) }
            modelChoices = null
        }
    }

    note?.let { message ->
        MessageDialog("Settings", message, "Close", {
            pairingJob?.cancel()
            pairingJob = null
            note = null
        })
    }
}

private const val HOME_HELP =
    "Android couldn't open the home screen picker. Go to Settings > Apps > Default apps > Home app and choose AUSSIE."

private val CardShape = RoundedCornerShape(Radii.xl)

@Composable
private fun RemotePanel() {
    val url = remember { RemoteHub.address() }
    val qr = remember(url) { QrCode.toBitmap(url) }
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (qr != null) {
            Box(Modifier.size(104.dp).background(Color.White, RoundedCornerShape(Radii.lg)).padding(6.dp)) {
                Image(qr.asImageBitmap(), contentDescription = "phone remote code", Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(18.dp))
        }
        Column {
            Txt("Scan the code or visit", body(14.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
            Spacer(Modifier.height(3.dp))
            Txt(url, cond(18.sp, MaterialTheme.colorScheme.onSurface, 1.sp), maxLines = 1)
            Spacer(Modifier.height(8.dp))
            Txt("Then enter PIN ${RemoteHub.pin}", body(14.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 1)
        }
    }
}

/** What the detail pane shows for the row that has focus. */
private data class RowDetail(
    val label: String,
    val text: String?,
    val value: String?,
    val action: String?,
)

/** Rows hand their text to the open category's detail pane through this. */
private val LocalRowDetail = staticCompositionLocalOf<((RowDetail) -> Unit)?> { null }

/** One small control that opens or closes a side pane. */
@Composable
private fun PaneToggle(
    glyph: Glyph,
    on: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Focusable(
        modifier = modifier.size(36.dp),
        shape = RoundedCornerShape(Radii.md),
        baseBorder = if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.primary,
        background = if (focused) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
        scaleTo = 1.06f,
        onFocus = { focused = it },
        onClick = onClick,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            GlyphIcon(glyph, 16.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.muted)
        }
    }
}

/**
 * Pane 3. With nothing focused it says what the category covers; with a row
 * focused it repeats the row in full, so the list can keep short labels.
 */
@Composable
private fun DetailPane(detail: RowDetail?, section: Section) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 16.dp)) {
        Txt("DETAIL", slab(10.sp, MaterialTheme.colorScheme.primary, 2.4.sp), maxLines = 1)
        Spacer(Modifier.height(12.dp))
        if (detail == null) {
            Txt(stringResource(section.titleRes), cond(20.sp, MaterialTheme.colorScheme.onSurface, 1.2.sp), maxLines = 2)
            Spacer(Modifier.height(6.dp))
            Txt(section.blurb, body(13.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 4)
            Spacer(Modifier.weight(1f))
            Hairline()
            Spacer(Modifier.height(10.dp))
            Txt(
                "Move through the list. The row you focus shows here.",
                body(12.sp, MaterialTheme.colorScheme.muted),
                maxLines = 3,
            )
        } else {
            Txt(detail.label, cond(20.sp, MaterialTheme.colorScheme.onSurface, 1.2.sp), maxLines = 3)
            if (detail.text != null) {
                Spacer(Modifier.height(6.dp))
                Txt(detail.text, body(13.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 6)
            }
            Spacer(Modifier.weight(1f))
            Hairline()
            Spacer(Modifier.height(10.dp))
            if (detail.value != null) {
                Txt("CURRENT", slab(10.sp, MaterialTheme.colorScheme.muted, 2.2.sp), maxLines = 1)
                Spacer(Modifier.height(3.dp))
                Txt(detail.value, body(14.sp, MaterialTheme.colorScheme.onSurface), maxLines = 3)
                Spacer(Modifier.height(8.dp))
            }
            if (detail.action != null) {
                Txt(detail.action, body(12.sp, MaterialTheme.colorScheme.muted), maxLines = 2)
            }
        }
    }
}

@Composable
private fun RailItem(
    number: Int,
    item: Section,
    selected: Boolean,
    requester: FocusRequester,
    onSelect: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Focusable(
        modifier = Modifier.fillMaxWidth().height(38.dp).focusRequester(requester),
        shape = RoundedCornerShape(Radii.lg),
        baseBorder = Color.Transparent,
        focusBorder = MaterialTheme.colorScheme.primary,
        background = when {
            focused -> MaterialTheme.colorScheme.surfaceContainerHigh
            selected -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.70f)
            else -> Color.Transparent
        },
        scaleTo = 1f,
        // TV settings follow focus: moving through the rail opens each category.
        onFocus = {
            focused = it
            if (it) onSelect()
        },
        onClick = onSelect,
    ) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            // The open category keeps a gold rule at its edge, the way a list marks a place.
            Box(
                Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .padding(vertical = 8.dp)
                    .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(Radii.xs)),
            )
            Row(
                Modifier.fillMaxHeight().padding(start = 9.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt(
                    number.toString().padStart(2, '0'),
                    digits(11.sp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.muted, 1.2.sp),
                    maxLines = 1,
                )
                Spacer(Modifier.width(9.dp))
                GlyphIcon(item.glyph, 17.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.muted)
                Spacer(Modifier.width(10.dp))
                Txt(stringResource(item.titleRes), body(15.sp, if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 1)
            }
        }
    }
}

@Composable
private fun GroupTitle(text: String) {
    Spacer(Modifier.height(10.dp))
    Txt(text.uppercase(), cond(12.sp, MaterialTheme.colorScheme.muted, 2.2.sp), maxLines = 1)
    Spacer(Modifier.height(6.dp))
}

/**
 * One group of rows, set on the night tone so the 2 dp gaps between the rows
 * read as dividers. Each row draws no border of its own, so the focus ring
 * never touches its neighbour.
 */
@Composable
private fun Card(title: String?, content: @Composable ColumnScope.() -> Unit) {
    if (title != null) GroupTitle(title) else Spacer(Modifier.height(10.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.45f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CardShape)
            .padding(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        content = content,
    )
}

@Composable
private fun RowBody(
    label: String,
    detail: String?,
    focused: Boolean,
    danger: Boolean = false,
    status: Health? = null,
    value: String? = null,
    action: String? = null,
    trailing: @Composable () -> Unit,
) {
    // The detail pane follows the ring: whatever row has focus explains itself there.
    val report = LocalRowDetail.current
    LaunchedEffect(focused, value, status) {
        if (focused && report != null) {
            val text = if (status != null && status.state != Health.State.Off) status.summary else detail
            report(RowDetail(label, text, value, action))
        }
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
        // Focus reads as a gold edge on the left, the way TV settings mark the current row.
        Box(
            Modifier
                .width(3.dp)
                .height(38.dp)
                .background(if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(Radii.xs)),
        )
        Column(
            Modifier.weight(1f).padding(start = 17.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
        ) {
            Txt(label, body(18.sp, if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface), maxLines = 1)
            // A live result takes the second line; the help text shows only when nothing is set.
            if (status != null && status.state != Health.State.Off) {
                Spacer(Modifier.height(3.dp))
                HealthValue(status)
            } else if (detail != null) {
                Spacer(Modifier.height(2.dp))
                Txt(detail, body(13.sp, MaterialTheme.colorScheme.muted), maxLines = 2)
            }
        }
        Box(Modifier.padding(end = 14.dp)) { trailing() }
    }
}

@Composable
private fun FocusRow(onClick: () -> Unit, content: @Composable (Boolean) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Focusable(
        modifier = Modifier.fillMaxWidth(),
        shape = RectangleShape,
        baseBorder = Color.Transparent,
        focusBorder = Color.Transparent,
        background = if (focused) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
        scaleTo = 1f,
        onFocus = { focused = it },
        onClick = onClick,
    ) { content(focused) }
}

/** A row that opens something: an editor, a pairing flow or a sub-screen. */
@Composable
private fun SettingRow(
    label: String,
    detail: String?,
    value: String?,
    danger: Boolean = false,
    health: Health? = null,
    onClick: () -> Unit,
) {
    // With a live result the right side holds only a short word: what pressing OK does.
    val side = when {
        health == null -> value
        health.state == Health.State.Off -> health.summary
        health.state == Health.State.Bad -> "Fix"
        else -> value
    }
    FocusRow(onClick) { focused ->
        RowBody(
            label,
            detail,
            focused,
            danger,
            status = health,
            value = side,
            action = if (health == null) "Select to change it." else "Select to check it again.",
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (side != null) {
                    Txt(side, body(16.sp, MaterialTheme.colorScheme.onSurfaceVariant), Modifier.widthIn(max = 140.dp), maxLines = 1)
                    Spacer(Modifier.width(12.dp))
                }
                GlyphIcon(Glyph.Arrow, 15.dp, if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.muted)
            }
        }
    }
}

/** Read-only information. Takes no focus, so it is never a dead end. */
@Composable
private fun StatusRow(label: String, detail: String?, value: String?, accent: Color? = null, health: Health? = null) {
    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)) {
        RowBody(label, detail, focused = false, status = health, value = value) {
            when {
                health?.state == Health.State.Off -> Txt(health.summary, body(16.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                value == null -> Unit
                accent != null -> Chip(value, accent)
                else -> Txt(value, body(16.sp, MaterialTheme.colorScheme.onSurfaceVariant), Modifier.widthIn(max = 200.dp), maxLines = 1)
            }
        }
    }
}

/** A live check result: coloured icon plus what the service said. */
@Composable
private fun HealthValue(health: Health) {
    val (icon, tint, text) = when (health.state) {
        Health.State.Ok -> Triple(Glyph.CheckCircle, MaterialTheme.colorScheme.success, MaterialTheme.colorScheme.onSurface)
        Health.State.Warn -> Triple(Glyph.Warning, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onSurface)
        Health.State.Bad -> Triple(Glyph.Error, MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.error)
        Health.State.Checking -> Triple(Glyph.Refresh, MaterialTheme.colorScheme.muted, MaterialTheme.colorScheme.muted)
        Health.State.Off -> Triple(null, Color.Transparent, MaterialTheme.colorScheme.muted)
    }
    Row(Modifier.widthIn(max = 200.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            GlyphIcon(icon, 15.dp, tint)
            Spacer(Modifier.width(10.dp))
        }
        Txt(health.summary, body(15.sp, text), maxLines = 1)
    }
}

private val healthCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Health>>()
private const val HEALTH_CACHE_MS = 60_000L

/**
 * Runs [check] when any key changes and caches its result for 60 s so scrolling
 * past Settings categories does not spam every external API on each visit (M35).
 */
@Composable
private fun rememberHealth(vararg keys: Any?, check: suspend () -> Health): Health {
    val cacheKey = remember(*keys) { keys.joinToString("|") { it?.toString().orEmpty() } }
    val cached = remember(cacheKey) {
        healthCache[cacheKey]?.takeIf { System.currentTimeMillis() - it.first < HEALTH_CACHE_MS }?.second
    }
    var health by remember(cacheKey) { mutableStateOf(cached ?: Health.Checking) }
    LaunchedEffect(cacheKey) {
        if (cached != null) {
            health = cached
            return@LaunchedEffect
        }
        val fresh = check()
        healthCache[cacheKey] = System.currentTimeMillis() to fresh
        health = fresh
    }
    return health
}

/** Pick one entry from a server-provided list, such as the LLM models. */
@Composable
private fun ChoiceDialog(
    title: String,
    options: List<String>,
    selected: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val first = remember { FocusRequester() }
    DialogFrame(onDismiss = onDismiss) {
        Column {
            Txt(title, display(26.sp), maxLines = 1)
            Spacer(Modifier.height(4.dp))
            Txt("${options.size} models available", body(16.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
            Spacer(Modifier.height(10.dp))
            Column(
                Modifier.heightIn(max = 420.dp).clip(CardShape).background(MaterialTheme.colorScheme.outlineVariant).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                // The current model comes first so OK on open keeps it.
                val ordered = options.sortedByDescending { it == selected }
                ordered.forEachIndexed { i, option ->
                    Box(if (i == 0) Modifier.focusRequester(first) else Modifier) {
                        FocusRow({ onPick(option) }) { focused ->
                            RowBody(
                                option,
                                null,
                                focused,
                                value = if (option == selected) "In use" else null,
                                action = "Select to use this model.",
                            ) {
                                if (option == selected) HealthValue(Health.ok("In use"))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            BackButton(onDismiss)
        }
    }
    LaunchedEffect(Unit) {
        delay(120)
        runCatching { first.requestFocus() }
    }
}

/**
 * The photograph credits for the theme backdrops and the weather skies. The rows
 * come from res/raw/art_photos.tsv, the same file scripts/PhotoArt.java cuts the
 * images from, so there is one list to keep. Two columns hold all of them, and
 * only the Back button takes focus.
 */
@Composable
private fun CreditsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var credits by remember { mutableStateOf<List<PhotoCredit>>(emptyList()) }
    LaunchedEffect(Unit) {
        credits = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { photoCredits(context) }
    }
    val back = remember { FocusRequester() }
    DialogFrame(onDismiss = onDismiss, width = 840.dp, scroll = true) {
        Column {
            Txt("PHOTO CREDITS", display(26.sp), maxLines = 1)
            Spacer(Modifier.height(4.dp))
            Txt(
                "The theme backdrops and the weather skies are photographs from Wikimedia Commons. " +
                    "Each licence allows reuse when the author is named.",
                body(16.sp, MaterialTheme.colorScheme.muted),
                maxLines = 2,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                credits.chunked(((credits.size + 1) / 2).coerceAtLeast(1)).forEach { column ->
                    Column(
                        Modifier.weight(1f).clip(CardShape).background(MaterialTheme.colorScheme.outlineVariant),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        column.forEach { CreditBody(it) }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.focusRequester(back)) { BackButton(onDismiss) }
        }
    }
    LaunchedEffect(Unit) {
        delay(120)
        runCatching { back.requestFocus() }
    }
}

/** One credit row: the place and photo, then the author and the licence. */
@Composable
private fun CreditBody(credit: PhotoCredit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Txt("${credit.place}  \u00B7  ${credit.photo}", body(17.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 1)
        Spacer(Modifier.height(3.dp))
        Txt("${credit.author}  \u00B7  ${credit.licence}", cond(13.sp, MaterialTheme.colorScheme.muted, 1.2.sp), maxLines = 1)
    }
}

/** One row of res/raw/art_photos.tsv: src, out, fx, fy, kind, place, photo, author, licence, page. */
private data class PhotoCredit(
    val place: String,
    val photo: String,
    val author: String,
    val licence: String,
)

private fun photoCredits(context: android.content.Context): List<PhotoCredit> =
    runCatching {
        context.resources.openRawResource(R.raw.art_photos).bufferedReader().useLines { lines ->
            lines.mapNotNull { line ->
                val cells = line.split('\t')
                if (line.startsWith("#") || cells.size < 9) null
                else PhotoCredit(cells[5], cells[6], cells[7], cells[8])
            }.toList()
        }
    }.getOrDefault(emptyList())

/** At-a-glance health of one area. Selecting it opens that category. */
@Composable
private fun OverviewTile(
    label: String,
    value: String,
    ok: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val report = LocalRowDetail.current
    Focusable(
        modifier = modifier.heightIn(min = 84.dp),
        shape = CardShape,
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.primary,
        background = if (focused) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
        scaleTo = 1.02f,
        onFocus = {
            focused = it
            if (it) report?.invoke(RowDetail(label, "Opens the $label settings.", value, "Select to open."))
        },
        onClick = onClick,
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 13.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(if (ok) Glyph.CheckCircle else Glyph.Warning, 12.dp, if (ok) MaterialTheme.colorScheme.success else MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(7.dp))
                Txt(label.uppercase(), cond(11.sp, MaterialTheme.colorScheme.muted, 2.2.sp), maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
            Txt(value, body(15.sp, if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 2)
        }
    }
}

/**
 * A number changed in place: left and right step it, OK steps up and wraps.
 * The row keeps left and right while focused, like a TV settings slider.
 */
@Composable
private fun StepperRow(
    label: String,
    detail: String?,
    value: Int,
    range: IntRange,
    unit: String = "s",
    /** Overrides the "value unit" text, for a step that means a word, like Auto. */
    format: ((Int) -> String)? = null,
    onChange: (Int) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Focusable(
        modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.DirectionLeft -> {
                    // Let Left escape back to the Settings rail once at the minimum value.
                    if (value > range.first) {
                        onChange(value - 1)
                        true
                    } else false
                }
                Key.DirectionRight -> {
                    if (value < range.last) onChange(value + 1)
                    true
                }
                else -> false
            }
        },
        shape = RectangleShape,
        baseBorder = Color.Transparent,
        focusBorder = Color.Transparent,
        background = if (focused) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
        scaleTo = 1f,
        onFocus = { focused = it },
        onClick = { onChange(if (value >= range.last) range.first else value + 1) },
    ) {
        RowBody(
            label,
            detail,
            focused,
            value = format?.invoke(value) ?: "$value $unit",
            action = "Left and right change it.",
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val canDown = focused && value > range.first
                val canUp = focused && value < range.last
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    GlyphIcon(Glyph.ChevronLeft, 24.dp, if (canDown) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.muted.copy(alpha = 0.35f))
                }
                Box(
                    Modifier
                        .width(64.dp)
                        .height(36.dp)
                        .background(if (focused) MaterialTheme.colorScheme.background.copy(alpha = 0.6f) else Color.Transparent, RoundedCornerShape(Radii.md)),
                    contentAlignment = Alignment.Center,
                ) {
                    Txt(
                        format?.invoke(value) ?: "$value $unit",
                        body(17.sp, if (focused) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant),
                        maxLines = 1,
                    )
                }
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    GlyphIcon(Glyph.ChevronRight, 22.dp, if (canUp) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.muted.copy(alpha = 0.35f))
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, detail: String?, value: Boolean, onToggle: () -> Unit) {
    FocusRow(onToggle) { focused ->
        RowBody(
            label,
            detail,
            focused,
            value = if (value) "On" else "Off",
            action = "Select to switch it.",
        ) { Switch(value) }
    }
}

@Composable
private fun Switch(on: Boolean) {
    GlyphIcon(if (on) Glyph.ToggleOn else Glyph.ToggleOff, 30.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun show(value: String): String = value.ifBlank { "Not configured" }

private fun mask(value: String): String = if (value.isBlank()) "Not configured" else "Saved"

private fun count(value: String): String {
    val lines = value.lines().count { it.isNotBlank() }
    return when (lines) {
        0 -> "Not configured"
        1 -> value.trim()
        else -> "$lines saved"
    }
}

private fun plural(n: Int, word: String): String = "$n $word" + if (n == 1) "" else "s"

/** "1,835 of 8,243 filled - 60.1 MB": the guide's coverage and its size on disk. */
private fun guideCoverage(health: GuideHealth): String =
    thousands(health.filled) + " of " + thousands(health.channels) + " filled - " + guideSize(health.bytes)

/**
 * "Sources: xtream, free-us" then "Gaps: US 258 - UK 74". Two lines, the most
 * channels first, so the markets that still need a guide read first.
 */
private fun guideGaps(health: GuideHealth): String {
    val lines = ArrayList<String>(2)
    if (health.sources.isNotEmpty()) lines.add("Sources: " + health.sources.joinToString(", "))
    val worst = health.gaps.entries.sortedByDescending { it.value }.take(5)
    lines.add(
        if (worst.isEmpty()) "No gaps: every channel has listings."
        else "Gaps: " + worst.joinToString(" - ") { (market, n) -> market.uppercase() + " " + thousands(n) }
    )
    return lines.joinToString("\n")
}

private fun thousands(n: Int): String =
    String.format(java.util.Locale.US, "%,d", n)

private fun guideSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0)
    bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes bytes"
}

private enum class ProfileEdit { Add, Rename, Pull }




