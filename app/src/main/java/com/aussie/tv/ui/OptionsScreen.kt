package com.aussie.tv.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aussie.tv.BuildConfig
import com.aussie.tv.R
import com.aussie.tv.data.AccountCheck
import com.aussie.tv.data.AppState
import com.aussie.tv.data.AppUpdate
import com.aussie.tv.data.BackupStore
import com.aussie.tv.data.CrashNote
import com.aussie.tv.data.EpgRepository
import com.aussie.tv.data.ExternalPlayerBridge
import com.aussie.tv.data.GuideHealth
import com.aussie.tv.data.Health
import com.aussie.tv.data.HomeRole
import com.aussie.tv.data.HttpStatusException
import com.aussie.tv.data.PrefBounds
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.Profiles
import com.aussie.tv.data.QrCode
import com.aussie.tv.data.RdAuth
import com.aussie.tv.data.RdCredentials
import com.aussie.tv.data.RemoteHub
import com.aussie.tv.data.RemoteRemapStore
import com.aussie.tv.data.SelfUpdate
import com.aussie.tv.data.SettingsStore
import com.aussie.tv.data.Simkl
import com.aussie.tv.data.SpeedTest
import com.aussie.tv.data.TorBoxAuth
import com.aussie.tv.data.TraktAuth
import com.aussie.tv.data.UpdateInfo
import com.aussie.tv.data.attempt
import com.aussie.tv.screensaver.AussieDreamService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

private const val PAIR_POLL_BACKOFF_STEP_MS = 5_000L
private const val PAIR_POLL_MAX_MS = 30_000L
private const val PAIR_MIN_EXPIRES_S = 60
private const val PAIR_MAX_EXPIRES_S = 3600
private const val PAIR_MAX_CONSECUTIVE_ERRORS = 5
private enum class FieldEdit(@StringRes val titleRes: Int, @StringRes val hintRes: Int) {
    Playlist(R.string.settings_field_playlist_title, R.string.settings_field_playlist_hint),
    EpgUrls(R.string.settings_field_epg_urls_title, R.string.settings_field_epg_urls_hint),
    Host(R.string.settings_field_host_title, R.string.settings_field_host_hint),
    User(R.string.settings_field_user_title, R.string.settings_field_user_hint),
    Pass(R.string.settings_field_pass_title, R.string.settings_field_pass_hint),
    StalkerUrl(R.string.settings_field_stalker_url_title, R.string.settings_field_stalker_url_hint),
    StalkerMac(R.string.settings_field_stalker_mac_title, R.string.settings_field_stalker_mac_hint),
    StalkerModel(R.string.settings_field_stalker_model_title, R.string.settings_field_stalker_model_hint),
    RealDebrid(R.string.settings_field_real_debrid_title, R.string.settings_field_real_debrid_hint),
    TorBox(R.string.settings_field_tor_box_title, R.string.settings_field_tor_box_hint),
    Premiumize(R.string.settings_field_premiumize_title, R.string.settings_field_premiumize_hint),
    OpenRouter(R.string.settings_field_open_router_title, R.string.settings_field_open_router_hint),
    Gemini(R.string.settings_field_gemini_title, R.string.settings_field_gemini_hint),
    FastCrw(R.string.settings_field_fast_crw_title, R.string.settings_field_fast_crw_hint),
    Rpdb(R.string.settings_field_rpdb_title, R.string.settings_field_rpdb_hint),
    TopPosters(R.string.settings_field_top_posters_title, R.string.settings_field_top_posters_hint),
    Mdblist(R.string.settings_field_mdblist_title, R.string.settings_field_mdblist_hint),
    PublicMetaDb(R.string.settings_field_public_meta_db_title, R.string.settings_field_public_meta_db_hint),
    Tmdb(R.string.settings_field_tmdb_title, R.string.settings_field_tmdb_hint),
    TmdbToken(R.string.settings_field_tmdb_token_title, R.string.settings_field_tmdb_token_hint),
    Fanart(R.string.settings_field_fanart_title, R.string.settings_field_fanart_hint),
    Tvdb(R.string.settings_field_tvdb_title, R.string.settings_field_tvdb_hint),
    TraktId(R.string.settings_field_trakt_id_title, R.string.settings_field_trakt_id_hint),
    TraktSecret(R.string.settings_field_trakt_secret_title, R.string.settings_field_trakt_secret_hint),
    TraktToken(R.string.settings_field_trakt_token_title, R.string.settings_field_trakt_token_hint),
    SimklId(R.string.settings_field_simkl_id_title, R.string.settings_field_simkl_id_hint),
    LlmUrl(R.string.settings_field_llm_url_title, R.string.settings_field_llm_url_hint),
    LlmKey(R.string.settings_field_llm_key_title, R.string.settings_field_llm_key_hint),
    LlmModel(R.string.settings_field_llm_model_title, R.string.settings_field_llm_model_hint),
    ScraperUrls(R.string.settings_field_scraper_urls_title, R.string.settings_field_scraper_urls_hint),
    ProwlarrUrl(R.string.settings_field_prowlarr_url_title, R.string.settings_field_prowlarr_url_hint),
    ProwlarrKey(R.string.settings_field_prowlarr_key_title, R.string.settings_field_prowlarr_key_hint),
    UpdateUrl(R.string.settings_field_update_url_title, R.string.settings_field_update_url_hint),
    TubePoTokenUrl(R.string.settings_field_tube_po_token_url_title, R.string.settings_field_tube_po_token_url_hint),
    ScreensaverVideoUrl(R.string.settings_field_screensaver_video_url_title, R.string.settings_field_screensaver_video_url_hint),
}

/** The settings categories, in rail order. */
private enum class Section(@StringRes val titleRes: Int, @StringRes val blurbRes: Int, val glyph: Glyph) {
    General(R.string.settings_general, R.string.settings_general_blurb, Glyph.Home),
    Profiles(R.string.settings_profiles, R.string.settings_profiles_blurb, Glyph.Person),
    LiveTv(R.string.settings_livetv, R.string.settings_livetv_blurb, Glyph.Live),
    Streaming(R.string.settings_streaming, R.string.settings_streaming_blurb, Glyph.Cinema),
    Accounts(R.string.settings_accounts, R.string.settings_accounts_blurb, Glyph.Key),
    Playback(R.string.settings_playback, R.string.settings_playback_blurb, Glyph.Play),
    Appearance(R.string.settings_appearance, R.string.settings_appearance_blurb, Glyph.Palette),
    Network(R.string.settings_network, R.string.settings_network_blurb, Glyph.Wifi),
}

@SuppressLint("LocalContextGetResourceValueCall")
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
    var remoteBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val restoreFailedMsg = stringResource(R.string.settings_restore_failed)
    val backupFailedMsg = stringResource(R.string.settings_backup_failed)
    val torboxRejectedMsg = stringResource(R.string.settings_torbox_rejected)
    val backupNoneFoundMsg = stringResource(R.string.settings_backup_none_found)
    val traktNeedClientIdMsg = stringResource(R.string.settings_trakt_need_client_id)
    val simklNeedClientIdMsg = stringResource(R.string.settings_simkl_need_client_id)
    val traktCodeInvalidMsg = stringResource(R.string.settings_trakt_code_invalid)
    val traktRejectedIdCheckMsg = stringResource(R.string.settings_trakt_rejected_id_check)
    val simklRejectedMsg = stringResource(R.string.settings_simkl_rejected)
    val pairStartFailedMsg = stringResource(R.string.settings_pair_start_failed)
    val torboxNoResponseMsg = stringResource(R.string.settings_pair_no_response, "TorBox")
    val realDebridNoResponseMsg = stringResource(R.string.settings_pair_no_response, "Real-Debrid")
    val torboxLostMsg = stringResource(R.string.settings_pair_lost, "TorBox")
    val realDebridLostMsg = stringResource(R.string.settings_pair_lost, "Real-Debrid")
    val traktLostMsg = stringResource(R.string.settings_pair_lost, "Trakt")
    val simklLostMsg = stringResource(R.string.settings_pair_lost, "Simkl")
    val torboxConnectedMsg = stringResource(R.string.settings_pair_connected, "TorBox")
    val realDebridConnectedMsg = stringResource(R.string.settings_pair_connected, "Real-Debrid")
    val traktConnectedMsg = stringResource(R.string.settings_pair_connected_sync, "Trakt")
    val simklConnectedMsg = stringResource(R.string.settings_pair_connected_sync, "Simkl")
    val torboxExpiredMsg = stringResource(R.string.settings_pair_expired, "TorBox")
    val realDebridExpiredMsg = stringResource(R.string.settings_pair_expired, "Real-Debrid")
    val traktExpiredMsg = stringResource(R.string.settings_pair_expired, "Trakt")
    val simklExpiredMsg = stringResource(R.string.settings_pair_expired, "Simkl")
    val torboxDeclinedMsg = stringResource(R.string.settings_pair_declined, "TorBox")
    val traktDeclinedMsg = stringResource(R.string.settings_pair_declined, "Trakt")
    val simklDeclinedMsg = stringResource(R.string.settings_pair_declined, "Simkl")
    val traktRejectedIdMsg = stringResource(R.string.settings_trakt_rejected_id)
    val simklRejectedIdMsg = stringResource(R.string.settings_simkl_rejected_id)
    val addEndpointFirstMsg = stringResource(R.string.settings_add_endpoint_first)
    val homeNotSetMsg = stringResource(R.string.settings_home_not_set_msg)
    val allowInstallMsg = stringResource(R.string.settings_allow_install_msg)
    val noExternalPlayersMsg = stringResource(R.string.settings_no_external_players)
    val homeHelpMsg = stringResource(R.string.settings_home_help)
    var profileEdit by remember { mutableStateOf<ProfileEdit?>(null) }
    var profileTick by remember { mutableIntStateOf(0) }
    var isHome by remember { mutableStateOf(HomeRole.isDefault(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isHome = HomeRole.isDefault(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var installingUpdate by remember { mutableStateOf(false) }
    var backupBusy by remember { mutableStateOf(false) }
    var crashReportOpen by remember { mutableStateOf(false) }
    var lastCrash by remember { mutableStateOf<String?>(null) }
    var lastUpdateFail by remember { mutableStateOf<String?>(null) }
    var pairingJob by remember { mutableStateOf<Job?>(null) }
    val railFocus = remember { Section.entries.associateWith { FocusRequester() } }
    // Bumped by "Check again": every live check below re-runs.
    var checkTick by remember { mutableIntStateOf(0) }
    var placeOpen by remember { mutableStateOf(false) }
    var remoteMapperOpen by remember { mutableStateOf(false) }
    var modelChoices by remember { mutableStateOf<List<String>?>(null) }
    var loadingModels by remember { mutableStateOf(false) }
    val remapRules by RemoteRemapStore.rules.collectAsState()

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            RemoteRemapStore.ensureLoaded(context)
            lastCrash = CrashNote.lastSummary(context)
            lastUpdateFail = SelfUpdate.failedNote(context, BuildConfig.VERSION_CODE)
        }
    }

    // Three panes: the categories, the list, and a detail pane for the focused row.
    // Either side pane collapses, so the list can take the whole frame.
    var railOpen by rememberSaveable { mutableStateOf(true) }
    var detailOpen by rememberSaveable { mutableStateOf(true) }
    var rowDetail by remember { mutableStateOf<RowDetail?>(null) }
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
            note = addEndpointFirstMsg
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
        if (!isHome) note = homeNotSetMsg
    }

    val backupPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || backupBusy) return@rememberLauncherForActivityResult
        backupBusy = true
        scope.launch {
            try {
                attempt { BackupStore.restoreFromUri(context, uri, store) }
                    .onSuccess { name ->
                        state.reloadProfiles()
                        profileTick++
                        checkTick++
                        note = context.resources.getString(R.string.settings_restore_done, name)
                    }
                    .onFailure { err -> note = err.message ?: restoreFailedMsg }
            } finally {
                backupBusy = false
            }
        }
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
        FieldEdit.StalkerModel -> prefs.stalkerModel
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
                FieldEdit.StalkerModel -> current.copy(stalkerModel = value.trim())
                FieldEdit.RealDebrid -> {
                    val manualChange = value != current.rdKey
                    if (manualChange) com.aussie.tv.data.DebridRepository.clearRdSession()
                    current.copy(
                        rdKey = value,
                        // A hand-typed key replaces a paired sign-in entirely.
                        rdClientId = if (manualChange) "" else current.rdClientId,
                        rdClientSecret = if (manualChange) "" else current.rdClientSecret,
                        rdRefreshToken = if (manualChange) "" else current.rdRefreshToken,
                        rdTokenAt = if (manualChange) 0L else current.rdTokenAt,
                        rdTokenIn = if (manualChange) 0L else current.rdTokenIn,
                    )
                }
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
                FieldEdit.TraktId -> current.copy(
                    traktClientId = value,
                    traktAccessToken = if (value == current.traktClientId) current.traktAccessToken else "",
                    traktRefreshToken = if (value == current.traktClientId) current.traktRefreshToken else "",
                )
                FieldEdit.SimklId -> current.copy(
                    simklClientId = value,
                    simklAccessToken = if (value == current.simklClientId) current.simklAccessToken else "",
                    simklRefreshToken = if (value == current.simklClientId) current.simklRefreshToken else "",
                )
                FieldEdit.TraktSecret -> current.copy(traktClientSecret = value)
                FieldEdit.TraktToken -> current.copy(
                    traktAccessToken = value,
                    traktRefreshToken = if (value == current.traktAccessToken) current.traktRefreshToken else "",
                )
                FieldEdit.LlmUrl -> current.copy(llmUrl = value)
                FieldEdit.LlmKey -> current.copy(llmKey = value)
                FieldEdit.LlmModel -> current.copy(llmModel = value)
                FieldEdit.ScraperUrls -> current.copy(scraperUrls = value)
                FieldEdit.ProwlarrUrl -> current.copy(prowlarrUrl = value)
                FieldEdit.ProwlarrKey -> current.copy(prowlarrKey = value)
                FieldEdit.UpdateUrl -> current.copy(updateUrl = value.trim())
                FieldEdit.TubePoTokenUrl -> current.copy(tubePoTokenUrl = value.trim())
                FieldEdit.ScreensaverVideoUrl -> current.copy(screensaverVideoUrl = value.trim())
            }
        }
    }

    fun makeHome() {
        val request = HomeRole.requestIntent(context)
        when {
            request != null -> runCatching { homeRequest.launch(request) }
                .onFailure { if (!HomeRole.openSystemPicker(context)) note = homeHelpMsg }
            HomeRole.isDefault(context) -> isHome = true
            !HomeRole.openSystemPicker(context) -> note = homeHelpMsg
        }
    }

    /**
     * Download, check, then open the installer. The file never reaches Android
     * unless it is this app, newer, and signed with the same key.
     */
    fun installUpdate(info: UpdateInfo) {
        if (installingUpdate) return
        if (!AppUpdate.canInstall(context)) {
            AppUpdate.message = allowInstallMsg
            AppUpdate.askToAllowInstall(context)
            return
        }
        installingUpdate = true
        scope.launch {
            val downloadingMsg = context.resources.getString(R.string.settings_downloading_update, info.name)
            try {
                AppUpdate.message = downloadingMsg
                val file = attempt { AppUpdate.download(context, info) }.getOrElse {
                    AppUpdate.message = it.message ?: context.resources.getString(R.string.settings_download_failed)
                    return@launch
                }
                val problem = withContext(Dispatchers.IO) {
                    AppUpdate.problem(context, file, info)
                }
                if (problem != null) {
                    file.delete()
                    AppUpdate.message = problem
                    return@launch
                }
                AppUpdate.message = null
                runCatching { AppUpdate.install(context, file) }
                    .onFailure { AppUpdate.message = context.resources.getString(R.string.settings_installer_not_opened) }
            } finally {
                if (AppUpdate.message == downloadingMsg) {
                    AppUpdate.message = null
                }
                installingUpdate = false
            }
        }
    }

    fun connectTorBox() {
        pairingJob?.cancel()
        pairingJob = scope.launch {
            val device = attempt { TorBoxAuth.start() }.getOrElse {
                note = it.message ?: torboxNoResponseMsg
                return@launch
            }
            note = context.resources.getString(R.string.settings_pair_phone_enter, device.friendlyUrl, device.userCode)
            var intervalMs = device.intervalSeconds.coerceAtLeast(1) * 1000L
            val deadline = System.currentTimeMillis() + device.expiresInSeconds.coerceIn(PAIR_MIN_EXPIRES_S, PAIR_MAX_EXPIRES_S) * 1000L
            var consecutiveErrors = 0
            while (System.currentTimeMillis() < deadline) {
                delay(intervalMs)
                val polled = attempt { TorBoxAuth.poll(device.deviceCode) }
                polled.onFailure { err ->
                    val status = err as? HttpStatusException
                    val detail = status?.detail?.lowercase().orEmpty()
                    if (status?.code == 429 || "slow_down" in detail) {
                        intervalMs = (intervalMs + PAIR_POLL_BACKOFF_STEP_MS).coerceAtMost(PAIR_POLL_MAX_MS)
                        status?.retryAfterMs?.let { delay(it) }
                        return@onFailure
                    }
                    val isTerminal = status != null && (
                        status.code in setOf(400, 401, 403, 404) ||
                            "denied" in detail || "expired" in detail || "device_code_used" in detail
                        )
                    if (isTerminal) {
                        note = when {
                            "denied" in detail -> torboxDeclinedMsg
                            "expired" in detail || "device_code_used" in detail -> torboxExpiredMsg
                            else -> err.message ?: torboxRejectedMsg
                        }
                        return@launch
                    }
                    if (++consecutiveErrors >= PAIR_MAX_CONSECUTIVE_ERRORS) {
                        note = torboxLostMsg
                        return@launch
                    }
                }
                if (polled.isSuccess) consecutiveErrors = 0
                val key = polled.getOrNull()
                if (key != null) {
                    store.update { it.copy(tbKey = key) }
                    checkTick++
                    note = torboxConnectedMsg
                    return@launch
                }
            }
            note = torboxExpiredMsg
        }
    }

    /**
     * Real-Debrid device pairing. The client credentials only exist once the
     * code has been approved, so they are fetched lazily inside the poll loop.
     */
    fun connectRealDebrid() {
        pairingJob?.cancel()
        pairingJob = scope.launch {
            val device = attempt { RdAuth.start() }.getOrElse {
                note = it.message ?: realDebridNoResponseMsg
                return@launch
            }
            note = context.resources.getString(R.string.settings_pair_phone_enter, device.verificationUrl, device.userCode)
            var intervalMs = device.intervalSeconds.coerceAtLeast(1) * 1000L
            val deadline = System.currentTimeMillis() + device.expiresInSeconds.coerceIn(PAIR_MIN_EXPIRES_S, PAIR_MAX_EXPIRES_S) * 1000L
            var consecutiveErrors = 0
            var creds: RdCredentials? = null
            while (System.currentTimeMillis() < deadline) {
                delay(intervalMs)
                val polled = attempt {
                    val known = creds ?: RdAuth.credentials(device.deviceCode).also { creds = it }
                    RdAuth.poll(device.deviceCode, known)
                }
                polled.onFailure { err ->
                    val status = err as? HttpStatusException
                    val detail = status?.detail?.lowercase().orEmpty()
                    if (status?.code == 429 || "slow_down" in detail) {
                        intervalMs = (intervalMs + PAIR_POLL_BACKOFF_STEP_MS).coerceAtMost(PAIR_POLL_MAX_MS)
                        status?.retryAfterMs?.let { delay(it) }
                        return@onFailure
                    }
                    // Before approval there is nothing to poll with: the
                    // credentials endpoint answers 403/404 until then.
                    if ((status?.code == 403 || status?.code == 404) && creds == null) return@onFailure
                    if (++consecutiveErrors >= PAIR_MAX_CONSECUTIVE_ERRORS) {
                        note = realDebridLostMsg
                        return@launch
                    }
                }
                if (polled.isSuccess) consecutiveErrors = 0
                val tokens = polled.getOrNull()
                if (tokens != null) {
                    val known = creds ?: continue
                    com.aussie.tv.data.DebridRepository.clearRdSession()
                    store.update {
                        it.copy(
                            rdKey = tokens.access,
                            rdRefreshToken = tokens.refresh,
                            rdClientId = known.clientId,
                            rdClientSecret = known.clientSecret,
                            rdTokenAt = System.currentTimeMillis(),
                            rdTokenIn = tokens.expiresInSeconds,
                        )
                    }
                    checkTick++
                    note = realDebridConnectedMsg
                    return@launch
                }
            }
            note = realDebridExpiredMsg
        }
    }

    fun connectTrakt() {
        val cid = prefs.traktClientId
        if (cid.isBlank()) {
            note = traktNeedClientIdMsg
            return
        }
        pairingJob?.cancel()
        pairingJob = scope.launch {
            val device = attempt { TraktAuth.requestDeviceCode(cid) }.getOrElse {
                note = if (AccountCheck.isRejected(it)) traktRejectedIdMsg
                else it.message ?: pairStartFailedMsg
                return@launch
            }
            note = context.resources.getString(R.string.settings_pair_phone_enter, device.verificationUrl, device.userCode)
            var intervalMs = device.interval.coerceAtLeast(1) * 1000L
            val deadline = System.currentTimeMillis() + device.expiresIn.coerceIn(PAIR_MIN_EXPIRES_S, PAIR_MAX_EXPIRES_S) * 1000L
            var consecutiveErrors = 0
            while (System.currentTimeMillis() < deadline) {
                delay(intervalMs)
                val polled = attempt { TraktAuth.pollTokens(cid, device.deviceCode) }
                polled.onFailure { err ->
                    val httpErr = err as? HttpStatusException
                    val code = httpErr?.code
                    val detail = httpErr?.detail?.lowercase().orEmpty()
                    if (code == 429 || "slow_down" in detail) {
                        // Trakt asks for a slower poll: increase the interval persistently.
                        intervalMs = (intervalMs + PAIR_POLL_BACKOFF_STEP_MS).coerceAtMost(PAIR_POLL_MAX_MS)
                        httpErr?.retryAfterMs?.let { delay(it) }
                        return@onFailure
                    }
                    if (code in setOf(401, 403, 404, 409, 410, 418)) {
                        note = when (code) {
                            418 -> traktDeclinedMsg
                            410 -> traktExpiredMsg
                            404, 409 -> traktCodeInvalidMsg
                            else -> traktRejectedIdCheckMsg
                        }
                        return@launch
                    }
                    if (++consecutiveErrors >= PAIR_MAX_CONSECUTIVE_ERRORS) {
                        note = traktLostMsg
                        return@launch
                    }
                }
                if (polled.isSuccess) consecutiveErrors = 0
                val tokens = polled.getOrNull()
                if (tokens != null) {
                    store.update { it.copy(traktAccessToken = tokens.access, traktRefreshToken = tokens.refresh, scrobbleEnabled = true) }
                    checkTick++
                    note = traktConnectedMsg
                    return@launch
                }
            }
            note = traktExpiredMsg
        }
    }

    fun connectSimkl() {
        val clientId = prefs.simklClientId
        if (clientId.isBlank()) {
            note = simklNeedClientIdMsg
            return
        }
        pairingJob?.cancel()
        pairingJob = scope.launch {
            val device = attempt { Simkl.requestDeviceCode(clientId) }.getOrElse {
                note = if (AccountCheck.isRejected(it)) simklRejectedIdMsg
                else it.message ?: pairStartFailedMsg
                return@launch
            }
            note = context.resources.getString(R.string.settings_pair_phone_approve, device.verificationUrl, device.userCode)
            var interval = device.interval.coerceIn(1, 30)
            val deadline = System.currentTimeMillis() + device.expiresIn.coerceIn(PAIR_MIN_EXPIRES_S, PAIR_MAX_EXPIRES_S) * 1000L
            var consecutiveErrors = 0
            while (System.currentTimeMillis() < deadline) {
                delay(interval * 1000L)
                val polled = attempt {
                    Simkl.pollTokens(clientId, device.deviceCode) { interval = (interval + 5).coerceAtMost(30) }
                }
                polled.onFailure { err ->
                    val httpErr = err as? HttpStatusException
                    val detail = httpErr?.detail?.lowercase().orEmpty()
                    if (httpErr?.code == 429 || "slow_down" in detail) {
                        interval = (interval + 5).coerceAtMost(30)
                        httpErr?.retryAfterMs?.let { delay(it) }
                        return@onFailure
                    }
                    if (AccountCheck.isRejected(err) || "access_denied" in detail || "expired_token" in detail) {
                        note = when {
                            "access_denied" in detail -> simklDeclinedMsg
                            "expired_token" in detail -> simklExpiredMsg
                            else -> simklRejectedMsg
                        }
                        return@launch
                    }
                    if (++consecutiveErrors >= PAIR_MAX_CONSECUTIVE_ERRORS) {
                        note = simklLostMsg
                        return@launch
                    }
                }
                if (polled.isSuccess) consecutiveErrors = 0
                val tokens = polled.getOrNull()
                if (tokens != null) {
                    store.update { it.copy(simklAccessToken = tokens.access, simklRefreshToken = tokens.refresh, scrobbleEnabled = true) }
                    checkTick++
                    note = simklConnectedMsg
                    return@launch
                }
            }
            note = simklExpiredMsg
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
                        stringResource(R.string.settings_screen_title),
                        labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.4.sp),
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
                        verticalArrangement = Arrangement.spacedBy(Space.xs),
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
                        Txt(stringResource(section.blurbRes), body(12.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                    }
                    Spacer(Modifier.width(8.dp))
                    // Both side panes open and close from here, so the list can take the frame.
                    PaneToggle(Glyph.Layers, railOpen) { railOpen = !railOpen }
                    Spacer(Modifier.width(Space.xs))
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
                            GroupTitle(stringResource(R.string.settings_overview))
                            val rd = rememberHealth("rd", prefs.rdKey, checkTick) { AccountCheck.realDebrid(prefs.rdKey) }
                            val tb = rememberHealth("tb", prefs.tbKey, checkTick) { AccountCheck.torBox(prefs.tbKey) }
                            val pm = rememberHealth("pm", prefs.pmKey, checkTick) { AccountCheck.premiumize(prefs.pmKey) }
                            val working = listOfNotNull(
                                "Real-Debrid".takeIf { rd.state == Health.State.Ok || (rd.state == Health.State.Warn && !rd.isTransientFailure) },
                                "TorBox".takeIf { tb.state == Health.State.Ok || (tb.state == Health.State.Warn && !tb.isTransientFailure) },
                                "Premiumize".takeIf { pm.state == Health.State.Ok || (pm.state == Health.State.Warn && !pm.isTransientFailure) },
                            )
                            val debridUnreachable = listOf(rd, tb, pm).any { it.isTransientFailure }
                            val trakt = rememberHealth("trakt", prefs.traktClientId, prefs.traktAccessToken, checkTick) {
                                AccountCheck.traktUser(prefs)
                            }
                            // Two tiles to a row: the list pane is narrow, so four across
                            // would squeeze every value to a few letters.
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OverviewTile(
                                        stringResource(R.string.settings_livetv),
                                        when {
                                            !hasSource -> stringResource(R.string.settings_not_configured)
                                            state.iptv == null -> stringResource(R.string.settings_loading)
                                            else -> pluralStringResource(R.plurals.settings_channel_count, state.iptv?.channels?.size ?: 0, state.iptv?.channels?.size ?: 0)
                                        },
                                        hasSource && state.iptv != null,
                                        Modifier.weight(1f),
                                    ) { jump(Section.LiveTv) }
                                    OverviewTile(
                                        stringResource(R.string.settings_guide_label),
                                        when {
                                            state.guideLoading -> stringResource(R.string.settings_loading)
                                            state.guide.isEmpty() -> stringResource(R.string.settings_no_listings_yet)
                                            else -> pluralStringResource(R.plurals.settings_channel_count, state.guide.size, state.guide.size)
                                        },
                                        state.guide.isNotEmpty(),
                                        Modifier.weight(1f),
                                    ) { jump(Section.LiveTv) }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OverviewTile(
                                        stringResource(R.string.settings_debrid_label_short),
                                        when {
                                            debrid.isEmpty() -> stringResource(R.string.settings_not_connected)
                                            working.isNotEmpty() -> working.joinToString(" + ")
                                            rd.state == Health.State.Checking || tb.state == Health.State.Checking || pm.state == Health.State.Checking -> stringResource(R.string.settings_checking)
                                            debridUnreachable -> stringResource(R.string.settings_unreachable)
                                            else -> stringResource(R.string.settings_key_not_accepted)
                                        },
                                        working.isNotEmpty(),
                                        Modifier.weight(1f),
                                    ) { jump(Section.Streaming) }
                                    OverviewTile(
                                        stringResource(R.string.settings_trakt_label),
                                        when (trakt.state) {
                                            Health.State.Ok -> trakt.summary.substringBefore(" \u00B7")
                                            Health.State.Bad -> stringResource(R.string.settings_pair_again_short)
                                            else -> trakt.summary
                                        },
                                        trakt.state == Health.State.Ok,
                                        Modifier.weight(1f),
                                    ) { jump(Section.Accounts) }
                                }
                            }
                            Card(stringResource(R.string.settings_home_screen)) {
                                ToggleRow(
                                    stringResource(R.string.settings_categories_dropdown),
                                    stringResource(R.string.settings_categories_dropdown_detail),
                                    prefs.homeCategories,
                                ) { store.update { it.copy(homeCategories = !it.homeCategories) } }
                                ToggleRow(
                                    stringResource(R.string.settings_collections_title),
                                    stringResource(R.string.settings_collections_detail),
                                    prefs.collectionsEnabled,
                                ) { store.update { it.copy(collectionsEnabled = !it.collectionsEnabled) } }
                                if (isHome) {
                                    StatusRow(
                                        stringResource(R.string.settings_aussie_is_home),
                                        stringResource(R.string.settings_aussie_is_home_detail),
                                        stringResource(R.string.settings_default_label),
                                        MaterialTheme.colorScheme.success,
                                    )
                                } else {
                                    SettingRow(
                                        stringResource(R.string.settings_make_home),
                                        stringResource(R.string.settings_make_home_detail),
                                        stringResource(R.string.settings_set_default_action),
                                        onClick = ::makeHome,
                                    )
                                }
                            }
                            Card(stringResource(R.string.options_quick_setup_card)) {
                                SettingRow(
                                    stringResource(R.string.settings_setup_from_phone),
                                    stringResource(R.string.settings_setup_from_phone_detail),
                                    null,
                                ) { setupOpen = true }
                                val remapCount = remapRules.size
                                SettingRow(
                                    stringResource(R.string.remote_mapper_title),
                                    stringResource(R.string.settings_remote_mapper_detail),
                                    if (remapCount == 0) stringResource(R.string.settings_not_set) else stringResource(R.string.settings_mapped_count, remapCount),
                                ) { remoteMapperOpen = true }
                            }
                            Card(stringResource(R.string.settings_about)) {
                                SettingRow(
                                    stringResource(R.string.settings_weather_location),
                                    if (prefs.hasPlace) stringResource(R.string.settings_weather_location_change)
                                    else stringResource(R.string.settings_weather_location_auto),
                                    state.weather?.place ?: prefs.placeName.ifBlank { stringResource(R.string.settings_automatic) },
                                ) { placeOpen = true }
                                if (prefs.hasPlace) {
                                    SettingRow(stringResource(R.string.settings_use_auto_location), stringResource(R.string.settings_use_auto_location_detail), null) {
                                        store.update { it.copy(placeName = "", latitude = 0.0, longitude = 0.0) }
                                    }
                                }
                                StatusRow(stringResource(R.string.settings_version), null, "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                                val found = AppUpdate.available
                                SettingRow(
                                    stringResource(R.string.settings_app_updates),
                                    AppUpdate.message ?: lastUpdateFail ?: when {
                                        found != null -> stringResource(R.string.settings_update_ready, found.name)
                                        prefs.updateUrl.isBlank() -> stringResource(R.string.settings_update_checks_github)
                                        else -> stringResource(R.string.settings_update_reads_file)
                                    },
                                    when {
                                        AppUpdate.busy -> stringResource(R.string.settings_checking_action)
                                        found != null -> stringResource(R.string.settings_check_again_action)
                                        else -> stringResource(R.string.settings_check_now_action)
                                    },
                                ) {
                                    if (!installingUpdate) {
                                        scope.launch {
                                            withContext(Dispatchers.IO) { SelfUpdate.clear(context) }
                                            lastUpdateFail = null
                                            AppUpdate.refresh(prefs.updateUrl)
                                        }
                                    }
                                }
                                SettingRow(
                                    stringResource(R.string.settings_update_file_address),
                                    stringResource(R.string.settings_update_file_address_detail),
                                    prefs.updateUrl.ifBlank { stringResource(R.string.settings_github_default) },
                                ) { edit = FieldEdit.UpdateUrl }
                                if (found != null) {
                                    SettingRow(
                                        stringResource(R.string.settings_install_version, found.name),
                                        found.notes.ifBlank {
                                            stringResource(R.string.settings_install_update_detail)
                                        },
                                        stringResource(R.string.settings_install_action),
                                    ) { installUpdate(found) }
                                }
                                SettingRow(
                                    stringResource(R.string.settings_backup_title),
                                    stringResource(R.string.settings_backup_detail),
                                    if (backupBusy) stringResource(R.string.settings_working) else stringResource(R.string.settings_save_action),
                                ) {
                                    if (backupBusy) return@SettingRow
                                    backupBusy = true
                                    scope.launch {
                                        try {
                                            attempt { BackupStore.saveToDownloads(context, prefs) }
                                                .onSuccess { res -> note = context.resources.getString(R.string.settings_backup_saved, res.fileName) }
                                                .onFailure { err -> note = err.message ?: backupFailedMsg }
                                        } finally {
                                            backupBusy = false
                                        }
                                    }
                                }
                                SettingRow(
                                    stringResource(R.string.settings_restore_title),
                                    stringResource(R.string.settings_restore_detail),
                                    if (backupBusy) stringResource(R.string.settings_working) else stringResource(R.string.settings_restore_action),
                                ) {
                                    if (backupBusy) return@SettingRow
                                    backupBusy = true
                                    scope.launch {
                                        var openPicker = false
                                        try {
                                            attempt { BackupStore.restoreLatestFromDownloads(context, store) }
                                                .onSuccess { name ->
                                                    if (name != null) {
                                                        state.reloadProfiles()
                                                        profileTick++
                                                        checkTick++
                                                        note = context.resources.getString(R.string.settings_restore_done, name)
                                                    } else {
                                                        openPicker = true
                                                    }
                                                }
                                                .onFailure { err -> note = err.message ?: restoreFailedMsg }
                                        } finally {
                                            backupBusy = false
                                        }
                                        if (openPicker) {
                                            // On API 30+ after reinstall, MediaStore hides files from the previous install;
                                            // fall back to Android's document picker so the viewer can grant read access.
                                            val opened = runCatching {
                                                backupPicker.launch(arrayOf("application/json", "text/plain", "*/*"))
                                            }.isSuccess
                                            if (!opened) {
                                                note = backupNoneFoundMsg
                                            }
                                        }
                                    }
                                }
                                if (lastCrash != null) {
                                    SettingRow(
                                        stringResource(R.string.settings_crash_title),
                                        stringResource(R.string.settings_crash_detail),
                                        "View",
                                    ) { crashReportOpen = true }
                                }
                                StatusRow(stringResource(R.string.settings_privacy_title), stringResource(R.string.settings_privacy_detail), null)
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
                            GroupTitle(stringResource(R.string.settings_whos_watching))
                            SegmentBar(labelled.map { it.second }, activeLabel) { label ->
                                labelled.firstOrNull { it.second == label }?.first?.let { state.switchProfile(it.id) }
                            }
                            Card(null) {
                                StatusRow(
                                    state.profile.name,
                                    "${pluralStringResource(R.plurals.settings_favourite_channel_count, state.favouriteChannels.size, state.favouriteChannels.size)} - " +
                                        pluralStringResource(R.plurals.settings_reminder_count, reminderCount, reminderCount),
                                    stringResource(R.string.settings_active_profile),
                                    MaterialTheme.colorScheme.success,
                                )
                            }
                            Card(stringResource(R.string.settings_manage_profiles)) {
                                SettingRow(stringResource(R.string.settings_add_profile), null, null) { profileEdit = ProfileEdit.Add }
                                SettingRow(stringResource(R.string.settings_rename_profile), null, state.profile.name) {
                                    profileEdit = ProfileEdit.Rename
                                }
                                if (state.profile.id != Profiles.MAIN) {
                                    SettingRow(
                                        stringResource(R.string.settings_remove_profile),
                                        stringResource(R.string.settings_remove_profile_detail),
                                        null,
                                        danger = true,
                                    ) {
                                        Profiles.remove(context, state.profile.id)
                                        state.switchProfile(Profiles.MAIN)
                                        profileTick++
                                    }
                                }
                                SettingRow(
                                    stringResource(R.string.settings_import_profile_title),
                                    stringResource(R.string.settings_import_profile_detail),
                                    null,
                                ) { profileEdit = ProfileEdit.Pull }
                            }
                        }

                        Section.LiveTv -> {
                            val xtream = rememberHealth("xtream", prefs.xtreamHost, prefs.xtreamUser, prefs.xtreamPass, checkTick) {
                                AccountCheck.xtream(prefs)
                            }
                            Card(stringResource(R.string.settings_playlist)) {
                                SettingRow(
                                    stringResource(R.string.settings_playlist_url),
                                    when {
                                        prefs.m3uUrl.isBlank() -> stringResource(R.string.settings_playlist_url_detail)
                                        state.iptv == null -> stringResource(R.string.settings_loading_playlist)
                                        else -> pluralStringResource(R.plurals.settings_playlist_loaded_channels, state.iptv?.channels?.size ?: 0, state.iptv?.channels?.size ?: 0)
                                    },
                                    show(prefs.m3uUrl),
                                ) { edit = FieldEdit.Playlist }
                                SettingRow(
                                    stringResource(R.string.settings_additional_guides),
                                    stringResource(R.string.settings_additional_guides_detail),
                                    count(prefs.epgUrls),
                                ) { edit = FieldEdit.EpgUrls }
                            }
                            Card(stringResource(R.string.settings_xtream_codes)) {
                                SettingRow(stringResource(R.string.settings_server), stringResource(R.string.settings_server_detail), show(prefs.xtreamHost)) { edit = FieldEdit.Host }
                                SettingRow(stringResource(R.string.settings_username), null, show(prefs.xtreamUser)) { edit = FieldEdit.User }
                                SettingRow(stringResource(R.string.settings_xtream_password), null, mask(prefs.xtreamPass)) { edit = FieldEdit.Pass }
                                SettingRow(
                                    stringResource(R.string.settings_xtream_account),
                                    stringResource(R.string.settings_xtream_account_detail),
                                    null,
                                    health = xtream,
                                    action = stringResource(R.string.options_action_check_again),
                                ) {
                                    checkTick++
                                }
                            }
                            Card(stringResource(R.string.settings_stalker_portal)) {
                                SettingRow(
                                    stringResource(R.string.settings_stalker_portal_address),
                                    stringResource(R.string.settings_stalker_portal_address_detail),
                                    show(prefs.stalkerUrl),
                                ) { edit = FieldEdit.StalkerUrl }
                                SettingRow(
                                    stringResource(R.string.settings_stalker_mac),
                                    stringResource(R.string.settings_stalker_mac_detail),
                                    mask(prefs.stalkerMac),
                                ) { edit = FieldEdit.StalkerMac }
                                SettingRow(
                                    stringResource(R.string.settings_stalker_model_title),
                                    stringResource(R.string.settings_stalker_model_detail),
                                    prefs.stalkerModel.ifBlank { "MAG250" },
                                ) { edit = FieldEdit.StalkerModel }
                            }
                            Card(stringResource(R.string.settings_status_title)) {
                                StatusRow(stringResource(R.string.settings_source_label), null, state.iptv?.sourceLabel ?: stringResource(R.string.settings_not_loaded))
                                StatusRow(
                                    stringResource(R.string.settings_channels_label),
                                    state.iptv?.let {
                                        listOfNotNull(
                                            it.hiddenChannels.takeIf { n -> n > 0 }?.let { n -> stringResource(R.string.settings_channels_hidden_other_regions, n) },
                                            it.unresolvedChannels.takeIf { n -> n > 0 }?.let { n -> stringResource(R.string.settings_channels_no_region, n) },
                                        ).joinToString(" - ").ifBlank { null }
                                    },
                                    state.iptv?.let { stringResource(R.string.settings_channels_live_films, it.channels.size, it.movies.size) } ?: stringResource(R.string.settings_not_loaded),
                                )
                                StatusRow(
                                    stringResource(R.string.settings_programme_guide),
                                    state.epgSources.joinToString(", ").ifBlank { null },
                                    when {
                                        state.guideLoading -> stringResource(R.string.settings_loading)
                                        state.guide.isEmpty() -> "No listings yet"
                                        else -> pluralStringResource(R.plurals.settings_channel_count, state.guide.size, state.guide.size)
                                    },
                                )
                                val health = state.epgHealth
                                StatusRow(
                                    stringResource(R.string.settings_guide_health),
                                    when {
                                        health == null -> stringResource(R.string.settings_guide_health_pending)
                                        else -> guideGaps(health)
                                    },
                                    health?.let { guideCoverage(it) },
                                    health = health?.takeIf { it.dropped }?.let {
                                        Health.warn(
                                            stringResource(R.string.settings_epg_limit_reached, thousands(EpgRepository.MAX_LOADED_PROGRAMMES)),
                                        )
                                    },
                                )
                                StatusRow(
                                    stringResource(R.string.settings_matched_automatically),
                                    null,
                                    pluralStringResource(R.plurals.settings_channel_count, state.epgMatches.count { it.autoApply && it.type != "id" }, state.epgMatches.count { it.autoApply && it.type != "id" }),
                                )
                                StatusRow(stringResource(R.string.settings_sports_events), null, stringResource(R.string.settings_sports_events_found, state.sportsEvents.size))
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
                            Card(stringResource(R.string.settings_debrid_title)) {
                                SettingRow(stringResource(R.string.settings_realdebrid_label), stringResource(R.string.settings_realdebrid_detail), null, health = rd) {
                                    edit = FieldEdit.RealDebrid
                                }
                                SettingRow(stringResource(R.string.settings_torbox_label), stringResource(R.string.settings_torbox_detail), null, health = tb) {
                                    edit = FieldEdit.TorBox
                                }
                                SettingRow(stringResource(R.string.settings_premiumize_label), stringResource(R.string.settings_premiumize_detail), null, health = pm) {
                                    edit = FieldEdit.Premiumize
                                }
                                if (prefs.rdKey.isBlank() && prefs.rdRefreshToken.isBlank()) {
                                    SettingRow(stringResource(R.string.settings_pair_realdebrid), stringResource(R.string.settings_pair_code_detail), null, onClick = ::connectRealDebrid)
                                }
                                if (prefs.tbKey.isBlank()) {
                                    SettingRow(stringResource(R.string.settings_pair_torbox), stringResource(R.string.settings_pair_code_detail), null, onClick = ::connectTorBox)
                                }
                                StatusRow(stringResource(R.string.settings_cloud_library), stringResource(R.string.settings_cloud_library_detail), pluralStringResource(R.plurals.settings_title_count, state.debrid.size, state.debrid.size))
                            }
                            Card(stringResource(R.string.settings_sources_title)) {
                                SettingRow(
                                    stringResource(R.string.settings_stream_addons),
                                    stringResource(R.string.settings_stream_addons_detail),
                                    null,
                                    health = scrapers,
                                ) { edit = FieldEdit.ScraperUrls }
                                SettingRow(stringResource(R.string.settings_prowlarr_server), show(prefs.prowlarrUrl).takeIf { prefs.prowlarrUrl.isNotBlank() }, null, health = prowlarr) {
                                    edit = FieldEdit.ProwlarrUrl
                                }
                                SettingRow(stringResource(R.string.settings_prowlarr_key), stringResource(R.string.settings_prowlarr_key_detail), mask(prefs.prowlarrKey)) {
                                    edit = FieldEdit.ProwlarrKey
                                }
                            }
                            Card(stringResource(R.string.settings_more_integrations)) {
                                val tp = rememberHealth("topposters", prefs.topPostersKey, checkTick) { AccountCheck.topPosters(prefs.topPostersKey) }
                                val rp = rememberHealth("rpdb", prefs.rpdbKey, checkTick) { AccountCheck.rpdb(prefs.rpdbKey) }
                                val ml = rememberHealth("mdblist", prefs.mdblistKey, checkTick) { AccountCheck.mdblist(prefs.mdblistKey) }
                                val fc = rememberHealth("fastcrw", prefs.fastCrwKey, checkTick) { AccountCheck.fastCrw(prefs.fastCrwKey) }
                                val pd = rememberHealth("publicmetadb", prefs.publicMetaDbKey, checkTick) { AccountCheck.publicMetaDb(prefs.publicMetaDbKey) }
                                SettingRow(stringResource(R.string.settings_fastcrw_label), stringResource(R.string.settings_fastcrw_detail), null, health = fc) { edit = FieldEdit.FastCrw }
                                SettingRow(stringResource(R.string.settings_rpdb_label), stringResource(R.string.settings_rpdb_detail), null, health = rp) { edit = FieldEdit.Rpdb }
                                SettingRow(stringResource(R.string.settings_top_posters_label), stringResource(R.string.settings_top_posters_detail), null, health = tp) {
                                    edit = FieldEdit.TopPosters
                                }
                                SettingRow(stringResource(R.string.settings_mdblist_label), stringResource(R.string.settings_mdblist_detail), null, health = ml) {
                                    edit = FieldEdit.Mdblist
                                }
                                SettingRow(stringResource(R.string.settings_publicmetadb_label), stringResource(R.string.settings_publicmetadb_detail), null, health = pd) {
                                    edit = FieldEdit.PublicMetaDb
                                }
                                StatusRow(
                                    stringResource(R.string.options_ai_answer),
                                    null,
                                    if (prefs.llmEndpoint.isBlank() || prefs.llmSecret.isBlank()) stringResource(R.string.settings_ai_answer_needs_setup) else stringResource(R.string.settings_ai_answer_on),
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
                            Card(stringResource(R.string.settings_trakt_title)) {
                                SettingRow(stringResource(R.string.settings_client_id), stringResource(R.string.settings_trakt_client_id_detail), null, health = client) {
                                    edit = FieldEdit.TraktId
                                }
                                SettingRow(stringResource(R.string.settings_client_secret), null, mask(prefs.traktClientSecret)) { edit = FieldEdit.TraktSecret }
                                SettingRow(
                                    stringResource(R.string.settings_signed_in_as),
                                    if (user.state == Health.State.Ok) stringResource(R.string.settings_pair_again_detail) else stringResource(R.string.settings_pair_code_detail_action),
                                    null,
                                    health = user,
                                    action = stringResource(R.string.options_action_pair_code),
                                    onClick = ::connectTrakt,
                                )
                                SettingRow(stringResource(R.string.settings_access_token), stringResource(R.string.settings_access_token_detail), mask(prefs.traktAccessToken)) {
                                    edit = FieldEdit.TraktToken
                                }
                            }
                            Card(stringResource(R.string.settings_simkl_title)) {
                                SettingRow(stringResource(R.string.settings_client_id), stringResource(R.string.settings_simkl_client_id_detail), show(prefs.simklClientId)) {
                                    edit = FieldEdit.SimklId
                                }
                                SettingRow(
                                    stringResource(R.string.settings_signed_in_as),
                                    if (simkl.state == Health.State.Ok) stringResource(R.string.settings_pair_again_detail) else stringResource(R.string.settings_pair_code_detail_action),
                                    null,
                                    health = simkl,
                                    action = stringResource(R.string.options_action_pair_code),
                                    onClick = ::connectSimkl,
                                )
                            }
                            Card(stringResource(R.string.settings_artwork_metadata)) {
                                SettingRow(stringResource(R.string.settings_tmdb_key), stringResource(R.string.settings_tmdb_key_detail), null, health = tmdb) {
                                    edit = FieldEdit.Tmdb
                                }
                                SettingRow(stringResource(R.string.settings_tmdb_token), stringResource(R.string.settings_tmdb_token_detail), null, health = tmdbToken) {
                                    edit = FieldEdit.TmdbToken
                                }
                                SettingRow(stringResource(R.string.settings_fanart_label), stringResource(R.string.settings_fanart_detail), null, health = fanart) {
                                    edit = FieldEdit.Fanart
                                }
                                SettingRow(stringResource(R.string.settings_tvdb_label), stringResource(R.string.settings_tvdb_detail), null, health = tvdb) {
                                    edit = FieldEdit.Tvdb
                                }
                            }
                            Card(stringResource(R.string.settings_ai_assistant)) {
                                SettingRow(stringResource(R.string.settings_endpoint), stringResource(R.string.settings_endpoint_detail), show(prefs.llmUrl)) {
                                    edit = FieldEdit.LlmUrl
                                }
                                SettingRow(stringResource(R.string.settings_api_key), null, mask(prefs.llmKey)) { edit = FieldEdit.LlmKey }
                                SettingRow(stringResource(R.string.settings_openrouter_key_label), stringResource(R.string.settings_openrouter_key_detail), null, health = or) { edit = FieldEdit.OpenRouter }
                                SettingRow(stringResource(R.string.settings_gemini_key_label), stringResource(R.string.settings_gemini_key_detail), null, health = gm) { edit = FieldEdit.Gemini }
                                SettingRow(
                                    stringResource(R.string.settings_model),
                                    if (loadingModels) stringResource(R.string.settings_loading_models) else stringResource(R.string.settings_choose_model_detail),
                                    show(prefs.llmModel),
                                    onClick = ::pickModel,
                                )
                                StatusRow(stringResource(R.string.settings_connection), null, null, health = llm)
                            }
                        }

                        Section.Playback -> {
                            Card(stringResource(R.string.settings_skip_behaviour)) {
                                ToggleRow(stringResource(R.string.settings_skip_intro_auto), null, prefs.autoSkipIntro) {
                                    store.update { it.copy(autoSkipIntro = !it.autoSkipIntro) }
                                }
                                ToggleRow(stringResource(R.string.settings_skip_credits_auto), null, prefs.autoSkipOutro) {
                                    store.update { it.copy(autoSkipOutro = !it.autoSkipOutro) }
                                }
                                ToggleRow(stringResource(R.string.settings_aniskip), stringResource(R.string.settings_aniskip_detail), prefs.aniskipEnabled) {
                                    store.update { it.copy(aniskipEnabled = !it.aniskipEnabled) }
                                }
                                StepperRow(
                                    stringResource(R.string.settings_skip_button_time),
                                    stringResource(R.string.settings_skip_button_time_detail),
                                    prefs.skipButtonSec,
                                    PrefBounds.SKIP_SEC,
                                ) { v -> store.update { it.copy(skipButtonSec = v) } }
                            }
                            Card(stringResource(R.string.settings_continue_watching)) {
                                ToggleRow(stringResource(R.string.settings_resume_title), null, prefs.resumeEnabled) {
                                    store.update { it.copy(resumeEnabled = !it.resumeEnabled) }
                                }
                                ToggleRow(stringResource(R.string.settings_autoplay_next), null, prefs.autoplayNext) {
                                    store.update { it.copy(autoplayNext = !it.autoplayNext) }
                                }
                                StepperRow(
                                    stringResource(R.string.settings_autoplay_countdown),
                                    stringResource(R.string.settings_autoplay_countdown_detail),
                                    prefs.autoplayCountdownSec,
                                    PrefBounds.AUTOPLAY_SEC,
                                ) { v -> store.update { it.copy(autoplayCountdownSec = v) } }
                                ToggleRow(stringResource(R.string.settings_scrobble_title), stringResource(R.string.settings_scrobble_detail), prefs.scrobbleEnabled) {
                                    store.update { it.copy(scrobbleEnabled = !it.scrobbleEnabled) }
                                }
                                ToggleRow(
                                    stringResource(R.string.settings_publish_watch_next),
                                    stringResource(R.string.settings_publish_watch_next_detail),
                                    prefs.watchNext,
                                ) {
                                    store.update { it.copy(watchNext = !it.watchNext) }
                                }
                            }
                            Card(stringResource(R.string.settings_connections_title)) {
                                val autoLabel = stringResource(R.string.settings_stream_limit_auto)
                                StepperRow(
                                    stringResource(R.string.settings_stream_limit_title),
                                    stringResource(R.string.settings_stream_limit_detail),
                                    prefs.streamLimit,
                                    PrefBounds.STREAM_LIMIT,
                                    format = { v -> if (v == 0) autoLabel else "$v" },
                                ) { v -> store.update { it.copy(streamLimit = v) } }
                            }
                            Card(stringResource(R.string.settings_live_sports_title)) {
                                ToggleRow(
                                    stringResource(R.string.settings_live_scorebug_title),
                                    stringResource(R.string.settings_live_scorebug_detail),
                                    prefs.scorebug,
                                ) {
                                    store.update { it.copy(scorebug = !it.scorebug) }
                                }
                                ToggleRow(
                                    stringResource(R.string.settings_spoiler_title),
                                    stringResource(R.string.settings_spoiler_detail),
                                    prefs.spoilerFree,
                                ) {
                                    store.update { it.copy(spoilerFree = !it.spoilerFree) }
                                }
                            }
                            Card(stringResource(R.string.settings_subtitles)) {
                                ToggleRow(
                                    stringResource(R.string.settings_subtitles_title),
                                    stringResource(R.string.settings_subtitles_detail),
                                    prefs.subtitlesByDefault,
                                ) {
                                    store.update { it.copy(subtitlesByDefault = !it.subtitlesByDefault) }
                                }
                            }
                            Card(stringResource(R.string.settings_controls)) {
                                StepperRow(
                                    stringResource(R.string.settings_seek_step),
                                    stringResource(R.string.settings_seek_step_detail),
                                    prefs.seekStepSec,
                                    PrefBounds.SEEK_SEC,
                                ) { v -> store.update { it.copy(seekStepSec = v) } }
                            }
                            Card(stringResource(R.string.settings_display_audio)) {
                                ToggleRow(
                                    stringResource(R.string.settings_match_rate_title),
                                    stringResource(R.string.settings_match_rate_detail),
                                    prefs.matchFrameRate,
                                ) { store.update { it.copy(matchFrameRate = !it.matchFrameRate) } }
                                if (prefs.matchFrameRate) {
                                    ToggleRow(
                                        stringResource(R.string.settings_match_rate_5060_title),
                                        stringResource(R.string.settings_match_rate_5060_detail),
                                        prefs.matchFrameRateOnly5060,
                                    ) { store.update { it.copy(matchFrameRateOnly5060 = !it.matchFrameRateOnly5060) } }
                                }
                                ToggleRow(
                                    stringResource(R.string.settings_hdmi_passthrough_title),
                                    stringResource(R.string.settings_hdmi_passthrough_detail),
                                    prefs.hdmiPassthrough,
                                ) { store.update { it.copy(hdmiPassthrough = !it.hdmiPassthrough) } }
                                var playerApps by remember { mutableStateOf<List<ExternalPlayerBridge.AppOption>>(emptyList()) }
                                var playerAppsLoaded by remember { mutableStateOf(false) }
                                LaunchedEffect(Unit) {
                                    playerApps = withContext(Dispatchers.IO) {
                                        ExternalPlayerBridge.installedPlayers(context)
                                    }
                                    playerAppsLoaded = true
                                }
                                val currentExtLabel = playerApps.firstOrNull { it.packageName == prefs.externalPlayerPkg }?.label
                                    ?: when {
                                        prefs.externalPlayerPkg.isBlank() -> stringResource(R.string.settings_external_player_builtin)
                                        playerAppsLoaded -> stringResource(R.string.settings_external_player_missing, prefs.externalPlayerPkg)
                                        else -> prefs.externalPlayerPkg
                                    }
                                SettingRow(
                                    stringResource(R.string.settings_external_player_title),
                                    stringResource(R.string.settings_external_player_detail),
                                    currentExtLabel,
                                ) {
                                    if (!playerAppsLoaded) return@SettingRow
                                    if (playerApps.isEmpty() && prefs.externalPlayerPkg.isBlank()) {
                                        note = noExternalPlayersMsg
                                        return@SettingRow
                                    }
                                    val choices = listOf("") + playerApps.map { it.packageName }
                                    val idx = choices.indexOf(prefs.externalPlayerPkg).let { if (it < 0) 0 else (it + 1) % choices.size }
                                    store.update { it.copy(externalPlayerPkg = choices[idx]) }
                                }
                            }
                        }

                        Section.Appearance -> {
                            ToggleRow(
                                stringResource(R.string.settings_ui_clicks),
                                stringResource(R.string.settings_ui_clicks_detail),
                                prefs.uiClicks,
                            ) {
                                store.update { it.copy(uiClicks = !it.uiClicks) }
                            }
                            Card(stringResource(R.string.settings_ambient_screensaver)) {
                                SettingRow(
                                    stringResource(R.string.screensaver_start),
                                    stringResource(R.string.settings_screensaver_start_detail),
                                    stringResource(R.string.settings_launch_action),
                                ) { onStartScreensaver() }
                                SettingRow(
                                    stringResource(R.string.screensaver_system),
                                    stringResource(R.string.settings_screensaver_system_detail),
                                    stringResource(R.string.settings_open_action),
                                ) { AussieDreamService.openDreamSettings(context) }
                                SettingRow(
                                    stringResource(R.string.settings_video_backdrop_url),
                                    stringResource(R.string.settings_video_backdrop_detail),
                                    prefs.screensaverVideoUrl.ifBlank { stringResource(R.string.settings_aussie_photo) },
                                ) { edit = FieldEdit.ScreensaverVideoUrl }
                            }
                            GroupTitle(stringResource(R.string.settings_clock_title))
                            val clock24Label = stringResource(R.string.settings_clock_24)
                            val clock12Label = stringResource(R.string.settings_clock_12)
                            SegmentBar(
                                listOf(clock24Label, clock12Label),
                                if (prefs.clock24) clock24Label else clock12Label,
                            ) { pick ->
                                store.update { it.copy(clock24 = pick == clock24Label) }
                            }
                        }

                        Section.Network -> {
                            Card(stringResource(R.string.settings_privacy_card)) {
                                ToggleRow(
                                    stringResource(R.string.settings_secure_dns),
                                    stringResource(R.string.settings_secure_dns_detail),
                                    prefs.secureDns,
                                ) { store.update { it.copy(secureDns = !it.secureDns) } }
                            }
                            Card(stringResource(R.string.tube_po_title)) {
                                SettingRow(
                                    stringResource(R.string.tube_po_label),
                                    stringResource(R.string.tube_po_description),
                                    prefs.tubePoTokenUrl.ifBlank { stringResource(R.string.tube_not_set) },
                                ) { edit = FieldEdit.TubePoTokenUrl }
                            }
                            Card(stringResource(R.string.settings_phone_remote_title)) {
                                val remoteStartFailed = stringResource(R.string.settings_remote_start_failed)
                                ToggleRow(
                                    stringResource(R.string.settings_phone_remote_title),
                                    if (remoteOn) stringResource(R.string.settings_phone_remote_on, RemoteHub.pin) else stringResource(R.string.settings_phone_remote_detail),
                                    remoteOn,
                                ) {
                                    if (remoteBusy) return@ToggleRow
                                    if (remoteOn) {
                                        remoteOn = false
                                        remoteBusy = true
                                        scope.launch {
                                            try {
                                                withContext(NonCancellable + Dispatchers.IO) {
                                                    runCatching { RemoteHub.stop() }
                                                }
                                            } finally {
                                                remoteBusy = false
                                            }
                                        }
                                    } else {
                                        remoteBusy = true
                                        scope.launch {
                                            try {
                                                val started = withContext(Dispatchers.IO) {
                                                    runCatching { RemoteHub.start(context) }.getOrDefault(false)
                                                }
                                                remoteOn = started
                                                if (!started) note = remoteStartFailed
                                            } finally {
                                                remoteBusy = false
                                            }
                                        }
                                    }
                                }
                                if (remoteOn) RemotePanel()
                            }
                            Card(stringResource(R.string.settings_diagnostics_title)) {
                                val noDataMessage = stringResource(R.string.network_speed_no_data)
                                val testingText = stringResource(R.string.network_speed_testing)
                                val failedText = stringResource(R.string.network_speed_failed)
                                val failedNote = stringResource(R.string.network_speed_failed_note)
                                val liveFormat = stringResource(R.string.network_speed_live_format)
                                val resultFormat = stringResource(R.string.network_speed_result_format)
                                val networkScope = rememberCoroutineScope()
                                var speedRunning by remember { mutableStateOf(false) }
                                var speedLabel by remember { mutableStateOf<String?>(null) }
                                var speedJob by remember { mutableStateOf<Job?>(null) }
                                // Leaving Network cancels the diagnostic streams immediately so they cannot
                                // overlap or surface stale errors on another category.
                                DisposableEffect(Unit) {
                                    onDispose {
                                        speedJob?.cancel()
                                        speedJob = null
                                    }
                                }
                                SettingRow(
                                    stringResource(R.string.network_speed_title),
                                    stringResource(R.string.network_speed_detail),
                                    when {
                                        speedRunning -> speedLabel ?: testingText
                                        speedLabel != null -> speedLabel
                                        else -> stringResource(R.string.network_speed_run)
                                    },
                                ) {
                                    if (!speedRunning) {
                                        speedRunning = true
                                        speedLabel = testingText
                                        speedJob = networkScope.launch {
                                            try {
                                                attempt {
                                                    SpeedTest.run { liveMbps ->
                                                        networkScope.launch {
                                                            if (speedRunning) {
                                                                speedLabel = String.format(Locale.US, liveFormat, liveMbps)
                                                            }
                                                        }
                                                    }
                                                }.onSuccess { res ->
                                                    speedLabel = String.format(
                                                        Locale.US,
                                                        resultFormat,
                                                        res.mbps,
                                                        res.megabytes,
                                                    )
                                                }.onFailure { err ->
                                                    speedLabel = failedText
                                                    note = if (err is SpeedTest.NoData) {
                                                        noDataMessage
                                                    } else {
                                                        err.message ?: failedNote
                                                    }
                                                }
                                            } finally {
                                                speedRunning = false
                                                speedJob = null
                                            }
                                        }
                                    }
                                }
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
                    ),
            ) { DetailPane(rowDetail, section) }
        }
    }

    edit?.let { field ->
        TextInputDialog(
            title = stringResource(field.titleRes),
            hint = stringResource(field.hintRes),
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
                ProfileEdit.Add -> stringResource(R.string.settings_new_profile_title)
                ProfileEdit.Rename -> stringResource(R.string.settings_rename_profile_title)
                ProfileEdit.Pull -> stringResource(R.string.settings_import_profiles_title)
            },
            hint = when (kind) {
                ProfileEdit.Pull -> stringResource(R.string.settings_import_profiles_hint)
                else -> stringResource(R.string.settings_profile_name_hint)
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


    if (remoteMapperOpen) {
        RemoteMapperDialog(
            installedApps = state.apps,
            onDismiss = { remoteMapperOpen = false },
        )
    }

    modelChoices?.let { list ->
        ChoiceDialog(
            title = stringResource(R.string.options_choose_model),
            options = list,
            selected = prefs.llmModel,
            onDismiss = { modelChoices = null },
        ) { picked ->
            store.update { it.copy(llmModel = picked) }
            modelChoices = null
        }
    }

    val crashReport = lastCrash
    if (crashReportOpen && crashReport != null) {
        CrashReportDialog(
            report = crashReport,
            onClear = {
                CrashNote.clear(context)
                lastCrash = null
                crashReportOpen = false
            },
            onDismiss = { crashReportOpen = false },
        )
    }

    note?.let { message ->
        MessageDialog(stringResource(R.string.settings_dialog_title), message, stringResource(R.string.settings_close_action), {
            pairingJob?.cancel()
            pairingJob = null
            note = null
        })
    }
}

@Composable
private fun CrashReportDialog(
    report: String,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val closeFocus = remember { FocusRequester() }
    DialogFrame(onDismiss = onDismiss, width = 820.dp, scroll = true) {
        Txt(stringResource(R.string.settings_crash_title).uppercase(), display(24.sp), maxLines = 1)
        Spacer(Modifier.height(Space.xs))
        Txt(report, body(15.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 40)
        Spacer(Modifier.height(Space.lg))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            PrimaryButton(
                stringResource(R.string.action_close),
                onDismiss,
                modifier = Modifier.focusRequester(closeFocus),
                glyph = Glyph.Close,
            )
            GhostButton(
                stringResource(R.string.settings_crash_clear),
                onClear,
                glyph = Glyph.Close,
            )
        }
    }
    LaunchedEffect(Unit) {
        delay(100)
        runCatching { closeFocus.requestFocus() }
    }
}


private val CardShape = RoundedCornerShape(Radii.xl)

@Composable
private fun RemotePanel() {
    var url by remember { mutableStateOf("") }
    var qr by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(Unit) {
        val pair = withContext(Dispatchers.IO) {
            val addr = RemoteHub.address()
            val bmp = if (addr.isBlank()) null else withContext(Dispatchers.Default) { QrCode.toBitmap(addr) }
            addr to bmp
        }
        url = pair.first
        qr = pair.second
    }
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val bmp = qr
        if (bmp != null) {
            Box(Modifier.size(104.dp).background(PlayerPaper, RoundedCornerShape(Radii.lg)).padding(6.dp)) {
                Image(bmp.asImageBitmap(), contentDescription = stringResource(R.string.settings_phone_remote_qr_content_description), Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(18.dp))
        }
        Column {
            Txt(stringResource(R.string.options_scan_code), body(14.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
            Spacer(Modifier.height(3.dp))
            Txt(url.ifBlank { stringResource(R.string.options_connect_wifi) }, cond(18.sp, MaterialTheme.colorScheme.onSurface, 1.sp), maxLines = 1)
            Spacer(Modifier.height(8.dp))
            Txt(stringResource(R.string.options_enter_pin, RemoteHub.pin), body(14.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 1)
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
        focusBorder = MaterialTheme.colorScheme.focus,
        background = if (focused) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
        scaleTo = FocusScale.chip,
        onFocus = { focused = it },
        onClick = onClick,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            GlyphIcon(glyph, 16.dp, if (focused || on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.muted)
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
        Txt(stringResource(R.string.options_detail), labelCaps(10.sp, MaterialTheme.colorScheme.primary, 2.4.sp), maxLines = 1)
        Spacer(Modifier.height(12.dp))
        if (detail == null) {
            Txt(stringResource(section.titleRes), cond(20.sp, MaterialTheme.colorScheme.onSurface, 1.2.sp), maxLines = 2)
            Spacer(Modifier.height(6.dp))
            Txt(stringResource(section.blurbRes), body(13.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 4)
            Spacer(Modifier.weight(1f))
            Hairline()
            Spacer(Modifier.height(10.dp))
            Txt(
                stringResource(R.string.options_detail_hint),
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
                Txt(stringResource(R.string.options_current), labelCaps(10.sp, MaterialTheme.colorScheme.muted, 2.2.sp), maxLines = 1)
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
        focusBorder = MaterialTheme.colorScheme.focus,
        background = when {
            focused -> MaterialTheme.colorScheme.surfaceContainerHigh
            selected -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.70f)
            else -> Color.Transparent
        },
        scaleTo = FocusScale.none,
        // TV settings follow focus: moving through the rail opens each category.
        onFocus = {
            focused = it
            if (it) onSelect()
        },
        onClick = onSelect,
    ) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            // The open category keeps an accent rule at its edge, the way a list marks a place.
            Box(
                Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .padding(vertical = 8.dp)
                    .background(if (selected) MaterialTheme.colorScheme.accentStrong else Color.Transparent, RoundedCornerShape(Radii.xs)),
            )
            Row(
                Modifier.fillMaxHeight().padding(start = 9.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt(
                    number.toString().padStart(2, '0'),
                    digits(11.sp, if (selected) MaterialTheme.colorScheme.accentStrong else MaterialTheme.colorScheme.muted, 1.2.sp),
                    maxLines = 1,
                )
                Spacer(Modifier.width(9.dp))
                GlyphIcon(item.glyph, 17.dp, if (selected) MaterialTheme.colorScheme.accentStrong else MaterialTheme.colorScheme.muted)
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
        // Focus reads as an accent edge on the left, the way TV settings mark the current row.
        Box(
            Modifier
                .width(3.dp)
                .height(38.dp)
                .background(if (focused) MaterialTheme.colorScheme.accentStrong else Color.Transparent, RoundedCornerShape(Radii.xs)),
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
        scaleTo = FocusScale.none,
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
    action: String = "",
    onClick: () -> Unit,
) {
    val actionLabel = action.ifBlank { stringResource(R.string.settings_select_to_change) }
    // With a live result the right side holds only a short word: what pressing OK does.
    val side = when {
        health == null -> value
        health.state == Health.State.Off -> health.summary
        health.state == Health.State.Bad -> stringResource(R.string.settings_fix_action)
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
            action = actionLabel,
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

private val healthCache = ConcurrentHashMap<String, Pair<Long, Health>>()
private const val HEALTH_CACHE_MS = 60_000L
private const val HEALTH_CACHE_MAX = 64

private fun healthKeyHash(raw: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
    return digest.take(16).joinToString("") { "%02x".format(it) }
}

/**
 * Runs [check] when any key changes and caches its result for 60 s so scrolling
 * past Settings categories does not spam every external API on each visit (M35).
 */
@Composable
private fun rememberHealth(vararg keys: Any?, check: suspend () -> Health): Health {
    // Hash keys so raw credentials/API keys are never retained in the static cache map.
    val cacheKey = remember(*keys) {
        healthKeyHash(keys.joinToString("|") { it?.toString().orEmpty() })
    }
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
        // Never cache transient offline/5xx failures or unconfigured states: reconnecting should recover immediately.
        if (!fresh.isTransientFailure && fresh.state != Health.State.Off) {
            val now = System.currentTimeMillis()
            if (healthCache.size >= HEALTH_CACHE_MAX) {
                healthCache.entries.removeIf { now - it.value.first >= HEALTH_CACHE_MS }
                if (healthCache.size >= HEALTH_CACHE_MAX) healthCache.clear()
            }
            healthCache[cacheKey] = now to fresh
        }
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
                val inUseLabel = stringResource(R.string.settings_in_use)
                ordered.forEachIndexed { i, option ->
                    Box(if (i == 0) Modifier.focusRequester(first) else Modifier) {
                        FocusRow({ onPick(option) }) { focused ->
                            RowBody(
                                option,
                                null,
                                focused,
                                value = if (option == selected) inUseLabel else null,
                                action = stringResource(R.string.options_action_use_model),
                            ) {
                                if (option == selected) HealthValue(Health.ok(inUseLabel))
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
    val openDetail = stringResource(R.string.settings_opens_settings, label)
    val openAction = stringResource(R.string.settings_select_to_open)
    Focusable(
        modifier = modifier.heightIn(min = 84.dp),
        shape = CardShape,
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        background = if (focused) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
        scaleTo = FocusScale.row,
        onFocus = {
            focused = it
            if (it) report?.invoke(RowDetail(label, openDetail, value, openAction))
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
                    if (value < range.last) {
                        onChange(value + 1)
                        true
                    } else false
                }
                else -> false
            }
        },
        shape = RectangleShape,
        baseBorder = Color.Transparent,
        focusBorder = Color.Transparent,
        background = if (focused) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
        scaleTo = FocusScale.none,
        onFocus = { focused = it },
        onClick = { onChange(if (value >= range.last) range.first else value + 1) },
    ) {
        RowBody(
            label,
            detail,
            focused,
            value = format?.invoke(value) ?: "$value $unit",
            action = stringResource(R.string.options_action_change_lr),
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
            value = if (value) stringResource(R.string.settings_on) else stringResource(R.string.settings_off),
            action = stringResource(R.string.options_action_switch),
        ) { Switch(value) }
    }
}

@Composable
private fun Switch(on: Boolean) {
    GlyphIcon(if (on) Glyph.ToggleOn else Glyph.ToggleOff, 30.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun show(value: String): String = value.ifBlank { stringResource(R.string.settings_not_configured) }

@Composable
private fun mask(value: String): String = if (value.isBlank()) stringResource(R.string.settings_not_configured) else stringResource(R.string.settings_saved_value)

@Composable
private fun count(value: String): String {
    val lines = value.lines().count { it.isNotBlank() }
    return when (lines) {
        0 -> stringResource(R.string.settings_not_configured)
        1 -> value.trim()
        else -> stringResource(R.string.settings_saved_count, lines)
    }
}

/** "1,835 of 8,243 filled - 60.1 MB": the guide's coverage and its size on disk. */
@Composable
private fun guideCoverage(health: GuideHealth): String =
    stringResource(R.string.settings_guide_coverage, thousands(health.filled), thousands(health.channels), guideSize(health.bytes))

/**
 * "Sources: xtream, free-us" then "Gaps: US 258 - UK 74". Two lines, the most
 * channels first, so the markets that still need a guide read first.
 */
@Composable
private fun guideGaps(health: GuideHealth): String {
    val lines = ArrayList<String>(2)
    if (health.sources.isNotEmpty()) lines.add(stringResource(R.string.settings_guide_sources, health.sources.joinToString(", ")))
    val worst = health.gaps.entries.sortedByDescending { it.value }.take(5)
    lines.add(
        if (worst.isEmpty()) stringResource(R.string.settings_guide_no_gaps)
        else stringResource(R.string.settings_guide_gaps, worst.joinToString(" - ") { (market, n) -> market.uppercase() + " " + thousands(n) })
    )
    return lines.joinToString("\n")
}

private fun thousands(n: Int): String =
    String.format(Locale.US, "%,d", n)

private fun guideSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes bytes"
}

private enum class ProfileEdit { Add, Rename, Pull }




