package com.aussie.tv.ui

import android.content.Context
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.common.util.UnstableApi
import com.aussie.tv.data.ARCHIVE_LEAD_MS
import com.aussie.tv.data.AniSkip
import com.aussie.tv.data.AppsRepository
import com.aussie.tv.data.PlayRequest
import com.aussie.tv.data.PlaybackStore
import com.aussie.tv.data.TraktSession
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.SettingsStore
import com.aussie.tv.data.SkipSegment
import com.aussie.tv.data.TraktScrobbler
import com.aussie.tv.data.attempt
import com.aussie.tv.data.bytesLabel
import com.aussie.tv.data.durationLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import java.util.Locale
import kotlin.math.ceil

// The chrome colours and widgets live in PlayerChrome.kt, because the
// multiview wall and the YouTube overlay draw the same dock, sheets and spinner.

@OptIn(UnstableApi::class)
internal fun createPlayer(context: Context, request: PlayRequest, muted: Boolean = false): ExoPlayer {
    val headers = HashMap<String, String>()
    headers["User-Agent"] = UA
    headers.putAll(request.headers)
    // The app's shared client: redirects across http/https, and Secure DNS when on.
    // YouTube streams get NewPipe's request shape (TubeHttp); everything else the plain client.
    val client = if (request.mediaKey?.startsWith("yt:") == true) {
        com.aussie.tv.data.TubeHttp.playerClient(20_000)
    } else {
        com.aussie.tv.data.Http.client(20_000)
    }
    val http = OkHttpDataSource.Factory(client)
        .setDefaultRequestProperties(headers)
    val loadPolicy = object : androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(loadErrorInfo: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo): Long =
            when (loadErrorInfo.errorCount) {
                1 -> 1_000L
                2 -> 2_000L
                3 -> 4_000L
                else -> C.TIME_UNSET
            }

        override fun getMinimumLoadableRetryCount(dataType: Int): Int = 2
    }
    val mediaFactory = DefaultMediaSourceFactory(context)
        .setDataSourceFactory(http)
        .setLoadErrorHandlingPolicy(loadPolicy)
    // A failed hardware decoder must fall back, not stop the film.
    val renderers = audioSafeRenderers(context).setEnableDecoderFallback(true)
    // ExoPlayer takes audio focus itself, so two apps never play at once.
    val audioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
        .build()
    val captioning = context.getSystemService(Context.CAPTIONING_SERVICE) as? android.view.accessibility.CaptioningManager
    val captionsOn = captioning?.isEnabled == true
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
    val metered = cm?.isActiveNetworkMetered == true
    val trackSelector = androidx.media3.exoplayer.trackselection.DefaultTrackSelector(context).apply {
        setParameters(
            buildUponParameters()
                .setPreferredAudioLanguage("en")
                .setPreferredTextLanguage("en")
                .setSelectUndeterminedTextLanguage(true)
                // Auto subtitles: honor system captioning; otherwise keep subs off unless forced.
                .setIgnoredTextSelectionFlags(if (captionsOn) 0 else C.SELECTION_FLAG_DEFAULT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !captionsOn)
                .setAllowVideoMixedMimeTypeAdaptiveness(true)
                .setAllowAudioMixedMimeTypeAdaptiveness(true)
                .setAudioOffloadPreferences(
                    TrackSelectionParameters.AudioOffloadPreferences.Builder()
                        .setAudioOffloadMode(TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED)
                        .setIsSpeedChangeSupportRequired(false)
                        .build()
                )
                .apply {
                    // Automatic network-aware quality cap (no manual input).
                    if (metered) setMaxVideoBitrate(6_000_000)
                }
        )
    }
    val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
        .setBufferDurationsMs(15_000, 50_000, 1_500, 3_000)
        .build()
    val exo = ExoPlayer.Builder(context)
        .setMediaSourceFactory(mediaFactory)
        .setRenderersFactory(renderers)
        .setTrackSelector(trackSelector)
        .setLoadControl(loadControl)
        .setAudioAttributes(audioAttributes, !muted)
        .setHandleAudioBecomingNoisy(true)
        .build()

    val video = MediaItem.Builder()
        .setUri(request.url)
        .apply { mimeHint(request.url)?.let { setMimeType(it) } }
        .build()
    val audioUrl = request.audioUrl
    if (!audioUrl.isNullOrBlank()) {
        val videoSource = ProgressiveMediaSource.Factory(http).createMediaSource(video)
        val audioSource = ProgressiveMediaSource.Factory(http).createMediaSource(MediaItem.fromUri(audioUrl))
        val merged = MergingMediaSource(videoSource, audioSource)
        // A YouTube re-resolve after a 403 continues where the old link died.
        if (request.startPositionMs > 0) exo.setMediaSource(merged, request.startPositionMs) else exo.setMediaSource(merged)
    } else {
        val start = request.startPositionMs
        if (start > 0 && !request.isLive) exo.setMediaItem(video, start) else exo.setMediaItem(video)
    }
    if (muted) exo.volume = 0f
    exo.prepare()
    exo.playWhenReady = true
    return exo
}

/**
 * Audio the sink can decode itself. A TV can advertise Dolby and then fail to
 * decode it; the Shield then cannot start its audio hardware, and every app on
 * the box goes silent until a reboot. So AUSSIE never sends a Dolby bitstream:
 * ExoPlayer decodes it and sends PCM at the channel count the sink reports. A
 * stereo TV gets stereo and a receiver keeps surround. Only bitstream-only
 * formats (Atmos, DTS:X) lose their object audio.
 */
private const val ENCODED_SURROUND_SETTING = "encoded_surround_output"
private const val ENCODED_SURROUND_NEVER = 1
private const val MIN_PCM_CHANNELS = 2
private const val MAX_PCM_CHANNELS = 8

/** Stereo when the viewer set surround to Never, otherwise what the sink accepts. */
// The replacement for these calls is the AudioOutputProvider API, which is more
// code than this guard needs. The deprecated calls still build the sink.
@Suppress("DEPRECATION")
@OptIn(UnstableApi::class)
private fun pcmChannelCount(context: Context): Int {
    val never = Settings.Global.getInt(
        context.contentResolver,
        ENCODED_SURROUND_SETTING,
        0,
    ) == ENCODED_SURROUND_NEVER
    if (never) return MIN_PCM_CHANNELS
    // The sink's own PCM limit: 2 for a TV, up to 7.1 for a receiver.
    return AudioCapabilities.getCapabilities(context).maxChannelCount
        .coerceIn(MIN_PCM_CHANNELS, MAX_PCM_CHANNELS)
}

@Suppress("DEPRECATION")
@OptIn(UnstableApi::class)
private fun audioSafeRenderers(context: Context): DefaultRenderersFactory {
    // No compressed encoding here, so ExoPlayer decodes Dolby and DTS to PCM.
    val pcm = AudioCapabilities(
        intArrayOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT),
        pcmChannelCount(context),
    )
    return object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(
            context: Context,
            enableFloatOutput: Boolean,
            enableAudioTrackPlaybackParams: Boolean,
        ): AudioSink = DefaultAudioSink.Builder(context)
            .setAudioCapabilities(pcm)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .build()
    }.apply {
        // Automatic: better A/V stability on API 30 Shield (no manual input).
        runCatching { forceEnableMediaCodecAsynchronousQueueing() }
    }
}

/**
 * HLS and DASH links often have no file extension, and Media3 then falls back
 * to a progressive source and fails. The documented fix is to state the type.
 */
internal fun mimeHint(url: String): String? {
    val path = url.substringBefore('?').lowercase(Locale.US)
    val query = url.substringAfter('?', "").lowercase(Locale.US)
    return when {
        path.endsWith(".m3u8") || query.contains("m3u8") -> MimeTypes.APPLICATION_M3U8
        path.endsWith(".mpd") -> MimeTypes.APPLICATION_MPD
        else -> null
    }
}

private enum class PlayerPanel { None, Info, Skip, Tracks, Stats, Sleep, Speed, More }
private enum class SkipEdit { MalId, Episode, Intro, Outro }
private enum class TrackTab { Audio, Subtitles }

private data class SpeedOption(val label: String, val value: Float)
private val SPEEDS = listOf(
    SpeedOption("0.5x", 0.5f),
    SpeedOption("0.75x", 0.75f),
    SpeedOption("1x", 1f),
    SpeedOption("1.25x", 1.25f),
    SpeedOption("1.5x", 1.5f),
    SpeedOption("2x", 2f),
)

@Composable
fun PlayerScreen(
    request: PlayRequest,
    prefs: Prefs,
    store: SettingsStore,
    playback: PlaybackStore,
    nextTitle: String?,
    onPlayNext: () -> Unit,
    onClose: () -> Unit,
    onSources: () -> Unit = {},
    notice: String? = null,
    onNoticeShown: () -> Unit = {},
    onStreamFailed: (Boolean) -> Unit = {},
    /** Bumped when an overlay closes, so the dock takes the ring back. */
    focusTick: Int = 0,
    /** Live only: resume from the archive at this pause time. True when it switched. */
    onTimeshift: ((Long) -> Boolean)? = null,
    /** Archive playback only: back to the live channel. */
    onGoLive: (() -> Unit)? = null,
    /** Live only: step this many stations up (+1) or down (-1) the playlist. False when there is none. */
    onZap: ((Int) -> Boolean)? = null,
) {
    var attempt by remember(request) { mutableIntStateOf(0) }
    // Live TV recovery: the channel's own feed first, then its other copies.
    val feeds = remember(request) { listOf(request.url) + request.alternates }
    var feedIndex by remember(request) { mutableIntStateOf(0) }
    var reconnectsOnFeed by remember(request) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val current = if (feedIndex == 0) request else request.copy(url = feeds[feedIndex])

    /**
     * A live stream dropped. A feed that was playing is reopened up to
     * [LIVE_RECONNECTS] times (servers close live streams); a feed that never
     * started, or keeps dropping, gives way to the next copy. Returns false
     * when nothing is left to try, so the error shows.
     */
    fun onLiveDrop(hadFrame: Boolean): Boolean {
        // Archive playback switches copies only before the first frame: a
        // restart halfway through a programme would be worse than an error.
        if (!request.isLive && hadFrame) return false
        if (request.isLive && hadFrame && reconnectsOnFeed < LIVE_RECONNECTS) {
            reconnectsOnFeed++
            scope.launch { delay(LIVE_RECONNECT_DELAY_MS); attempt++ }
            return true
        }
        if (feedIndex + 1 < feeds.size) {
            scope.launch { delay(LIVE_RECONNECT_DELAY_MS / 3); feedIndex++; reconnectsOnFeed = 0 }
            return true
        }
        return false
    }

    key(request, attempt, feedIndex) {
        PlayerSession(
            current, prefs, store, playback, nextTitle, onPlayNext, onClose,
            onSources, notice, onNoticeShown, onStreamFailed, focusTick,
            onRetry = { attempt++ },
            onLiveStable = { reconnectsOnFeed = 0 },
            onLiveDrop = if (request.isLive || feeds.size > 1) ::onLiveDrop else null,
            feedLabel = if (request.isLive && feeds.size > 1) "FEED ${feedIndex + 1}/${feeds.size}" else null,
            onTimeshift = onTimeshift,
            onGoLive = onGoLive,
            onZap = onZap,
        )
    }
}

private const val LIVE_RECONNECTS = 2
private const val LIVE_RECONNECT_DELAY_MS = 1_500L

/** Shorter pauses just resume the live buffer. */
private const val TIMESHIFT_MIN_PAUSE_MS = 60_000L

/** A timeshift this close to the present hands over to live. */
private const val TIMESHIFT_CATCH_UP_MS = 2 * 60_000L

@Composable
@OptIn(UnstableApi::class)
private fun PlayerSession(
    request: PlayRequest,
    prefs: Prefs,
    store: SettingsStore,
    playback: PlaybackStore,
    nextTitle: String?,
    onPlayNext: () -> Unit,
    onClose: () -> Unit,
    onSources: () -> Unit,
    notice: String?,
    onNoticeShown: () -> Unit,
    onStreamFailed: (Boolean) -> Unit,
    focusTick: Int,
    onRetry: () -> Unit,
    onLiveStable: () -> Unit = {},
    onLiveDrop: ((Boolean) -> Boolean)? = null,
    feedLabel: String? = null,
    onTimeshift: ((Long) -> Boolean)? = null,
    onGoLive: (() -> Unit)? = null,
    onZap: ((Int) -> Boolean)? = null,
) {
    val context = LocalContext.current
    val exo = remember {
        // The muted monitors (the Live preview, the multiview tiles) give up their
        // connections before this player opens its own: on a one-connection line the
        // panel would otherwise see two streams for a frame and drop one (V3).
        Monitors.releaseAll()
        com.aussie.tv.data.MediaSessionBridge.takeMinimized(request)
            ?: runCatching { createPlayer(context, request) }.getOrNull()
    }
    val ioScope = remember { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    DisposableEffect(Unit) {
        onDispose { ioScope.cancel() }
    }
    val progressKey = request.progressKey
    val identity = remember { TraktScrobbler.identityOf(request) }
    val canScrobble = prefs.scrobbleEnabled && (prefs.hasTrakt || prefs.hasSimkl) && identity != null

    var failure by remember { mutableStateOf(if (exo == null) "Playback couldn't start." else null) }
    var failoverTried by remember { mutableStateOf(false) }
    // After the first frame a source switch would cut the film, so failover
    // stays a startup action, as the other players do it.
    var renderedFrame by remember { mutableStateOf(false) }
    var uiVisible by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var ended by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var bufferedMs by remember { mutableLongStateOf(0L) }
    var bandwidthBps by remember { mutableLongStateOf(0L) }
    var droppedCount by remember { mutableLongStateOf(0L) }
    var bytesLoaded by remember { mutableLongStateOf(0L) }
    var reconnects by remember { mutableIntStateOf(0) }
    var speed by remember { mutableFloatStateOf(1f) }
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var panel by remember { mutableStateOf(PlayerPanel.None) }
    var edit by remember { mutableStateOf<SkipEdit?>(null) }
    var fetchTick by remember { mutableIntStateOf(0) }
    var segments by remember { mutableStateOf(request.segments) }
    var activeSkip by remember { mutableStateOf<SkipSegment?>(null) }
    var skipVisible by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var livePausedAt by remember { mutableLongStateOf(0L) }
    var liveDroppedWhilePaused by remember { mutableStateOf(false) }
    var completedMarked by remember(progressKey) { mutableStateOf(false) }
    // After a switch to a backup copy, say so once.
    LaunchedEffect(Unit) {
        if (feedLabel != null && !feedLabel.startsWith("FEED 1/")) toast = "Backup \u00B7 $feedLabel"
    }
    var scrobbleStatus by remember { mutableStateOf(if (canScrobble) "ready" else "off") }
    var scrobbleStarted by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(false) }
    var nextDismissed by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(-1) }
    var interaction by remember { mutableIntStateOf(0) }
    var sleepEndAt by remember { mutableLongStateOf(0L) }
    var sleepRemaining by remember { mutableLongStateOf(0L) }
    var lastAdvanceAt by remember(request) { mutableLongStateOf(System.currentTimeMillis()) }
    var lastAdvancePos by remember(request) { mutableLongStateOf(-1L) }
    var stallRecovery by remember(request) { mutableStateOf(false) }
    var trackTab by remember { mutableStateOf(TrackTab.Audio) }
    var tracks by remember { mutableStateOf<Tracks?>(null) }
    var badge by remember { mutableStateOf<PlaybackBadgeInfo?>(null) }
    val handled = remember { mutableStateOf(emptySet<String>()) }
    val rootFocus = remember { FocusRequester() }
    // One requester per dock pill, so the dock can return to the pill the viewer
    // left, and not snap back to PLAY every time it opens.
    val dockFocus = remember { List(9) { FocusRequester() } }
    var dockIndex by remember { mutableIntStateOf(2) }
    val errorFocus = remember { FocusRequester() }
    val timelineFocus = remember { FocusRequester() }
    // The sheet's first row: the ring starts there, and returns there when a
    // direction has no neighbour.
    val sheetFirst = remember(panel) { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var playerView by remember { mutableStateOf<PlayerView?>(null) }

    // A guide over the picture takes the ring. When it closes, the player must
    // take it back without a key press.
    FocusReturn(focusTick, rootFocus, 80)

    fun progressNow(): Float {
        val total = durationMs
        val at = exo?.currentPosition ?: positionMs
        return if (total > 0) (at * 100f / total) else 0f
    }

    /** Re-reads the active video/audio format; the badge follows the decoder, not the source name. */
    fun refreshBadge() {
        val next = exo?.let { runCatching { readPlaybackBadge(it) }.getOrNull() }?.takeUnless { it.isEmpty }
        if (next != badge) badge = next
    }

    fun applyTracks(next: Tracks) {
        tracks = next
        refreshBadge()
    }

    /** [heartbeat] marks the periodic progress update, which Simkl forbids: only Trakt gets it. */
    fun fireScrobble(state: String, progress: Float, heartbeat: Boolean = false, detached: Boolean = false) {
        val id = identity ?: return
        if (!prefs.scrobbleEnabled) return
        // Detached calls outlive the screen (final dispose) so they use a one-shot scope.
        val targetScope = if (detached) CoroutineScope(SupervisorJob() + Dispatchers.IO) else ioScope
        if (prefs.hasTrakt) targetScope.launch(Dispatchers.IO) {
            // A 401 is a 24-hour token running out, not a lost sign-in: the
            // session refreshes and retries. It clears the tokens itself only
            // when Trakt refuses the refresh token as well.
            attempt { TraktSession.call(prefs) { p -> TraktScrobbler.send(p, id, state, progress) } }
                .onFailure { error ->
                    val status = if (error is com.aussie.tv.data.TraktExpiredException) "expired" else "error"
                    kotlinx.coroutines.withContext(Dispatchers.Main) { scrobbleStatus = status }
                }
        }
        if (prefs.hasSimkl && !heartbeat) targetScope.launch(Dispatchers.IO) {
            attempt { com.aussie.tv.data.Simkl.call(prefs) { p -> com.aussie.tv.data.Simkl.scrobble(p, id, state, progress) } }
                .onFailure { error ->
                    val status = if (error is com.aussie.tv.data.SimklExpiredException) "expired" else "error"
                    kotlinx.coroutines.withContext(Dispatchers.Main) { scrobbleStatus = status }
                }
        }
    }

    fun seekBy(step: Long) {
        exo?.let { player ->
            val max = player.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
            val target = (player.currentPosition + step).coerceIn(0L, (max - 1L).coerceAtLeast(0L))
            player.seekTo(target)
        }
    }

    fun saveManual(type: String, value: String) {
        val numbers = value.split(',', ':', ' ', '-').mapNotNull { it.trim().toDoubleOrNull() }
        if (numbers.size < 2 || numbers[1] <= numbers[0]) {
            toast = "Enter start and end in seconds."
            return
        }
        val next = playback.manualSegments(progressKey).filterNot { it.type == type } +
            SkipSegment(
                type = type,
                startMs = (numbers[0] * 1000.0).toLong(),
                endMs = (numbers[1] * 1000.0).toLong(),
            )
        playback.saveManualSegments(progressKey, next)
        segments = next
        toast = "$type range saved"
    }

    fun selectTrack(group: Tracks.Group, index: Int) {
        val player = exo ?: return
        val params = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
        if (group.type == C.TRACK_TYPE_TEXT) {
            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        }
        player.trackSelectionParameters = params.build()
        applyTracks(player.currentTracks)
        toast = "Track changed"
    }

    fun setSubtitlesOff(off: Boolean) {
        val player = exo ?: return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, off)
            .build()
        applyTracks(player.currentTracks)
        toast = if (off) "Subtitles off" else "Subtitles on"
    }

    fun setSleep(minutes: Int) {
        sleepEndAt = if (minutes <= 0) 0L else System.currentTimeMillis() + minutes * 60_000L
        sleepRemaining = sleepEndAt - System.currentTimeMillis()
        toast = if (minutes <= 0) "Sleep timer off" else "Sleep timer - $minutes min"
    }

    val isTimeshift = request.mediaKey?.startsWith("timeshift:") == true

    // Timeshift ran out of recording. Still well behind: fetch the next stretch
    // from where it got to. Close to the present: go live.
    fun timeshiftRanOut() {
        val from = request.mediaKey?.substringAfterLast(':')?.toLongOrNull()
        val reached = from?.let { it - ARCHIVE_LEAD_MS + (exo?.currentPosition ?: 0L) }
        val shift = onTimeshift
        if (reached != null && shift != null &&
            System.currentTimeMillis() - reached > TIMESHIFT_CATCH_UP_MS && shift(reached)
        ) return
        onGoLive?.invoke()
    }

    val latestDurationMs = rememberUpdatedState(durationMs)
    val latestScrobbleStarted = rememberUpdatedState(scrobbleStarted)
    val latestPlayerView = rememberUpdatedState(playerView)
    DisposableEffect(exo) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // Servers close a paused live stream. Remember the drop so resuming
                // either timeshifts (pause >= 60s) or cleanly reconnects (pause < 60s).
                if (request.isLive && livePausedAt > 0) {
                    liveDroppedWhilePaused = true
                    return
                }
                // The archive edge often ends in an error, not a clean end.
                if (isTimeshift && renderedFrame) {
                    timeshiftRanOut()
                    return
                }
                val drop = onLiveDrop
                if (drop != null && drop(renderedFrame)) {
                    toast = if (renderedFrame) "Reconnecting..." else "Trying backup feed..."
                    return
                }
                failure = playErrorMessage(error)
                reconnects++
                playback.saveLastError(progressKey, "code=${error.errorCodeName} msg=${error.message.orEmpty().take(180)}")
                val expired = linkExpired(error)
                if (!failoverTried && (!renderedFrame || expired)) {
                    failoverTried = true
                    // Recovery re-opens from here, so store the exact point, not the last 5 s tick.
                    val at = exo?.currentPosition ?: 0L
                    if (!request.isLive && at > 0 && durationMs > 0) playback.savePosition(progressKey, at, durationMs)
                    onStreamFailed(expired)
                }
            }

            override fun onRenderedFirstFrame() {
                renderedFrame = true
                refreshBadge()
            }

            override fun onTracksChanged(tracks: Tracks) {
                applyTracks(tracks)
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                refreshBadge()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                com.aussie.tv.data.MediaSessionBridge.refreshState()
                // Only send pause/start scrobbles for intentional pause/resume, not transient network rebuffering.
                val intendedPlaying = exo?.playWhenReady == true
                if (scrobbleStarted && (isPlaying || !intendedPlaying)) {
                    fireScrobble(if (isPlaying) "start" else "pause", progressNow())
                }
            }

            // Live pause: a channel with an archive resumes from the moment it
            // was paused instead of jumping to the present.
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!request.isLive) return
                if (!playWhenReady) {
                    livePausedAt = System.currentTimeMillis()
                    if (onTimeshift != null) toast = "Paused - resume when ready"
                    return
                }
                val pausedAt = livePausedAt
                val dropped = liveDroppedWhilePaused
                livePausedAt = 0L
                liveDroppedWhilePaused = false
                val shift = onTimeshift
                if (shift != null && pausedAt > 0 && System.currentTimeMillis() - pausedAt >= TIMESHIFT_MIN_PAUSE_MS) {
                    if (shift(pausedAt)) return
                }
                if (dropped) onRetry()
            }

            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    exo?.duration?.takeIf { it != C.TIME_UNSET }?.let { durationMs = it }
                    refreshBadge()
                }
                // Timeshift ran out of recording. Still well behind: fetch the next
                // stretch from where it got to. Close to the present: go live.
                if (state == Player.STATE_ENDED && isTimeshift) {
                    timeshiftRanOut()
                    return
                }
                if (state == Player.STATE_ENDED) {
                    ended = true
                    completedMarked = true
                    playback.markWatched(progressKey)
                    playback.clearPosition(progressKey)
                    com.aussie.tv.data.WatchNextPublisher.remove(context, progressKey)
                    if (scrobbleStarted) fireScrobble("stop", 100f)
                }
                com.aussie.tv.data.MediaSessionBridge.refreshState()
            }
        }
        // The data strip: what the network gives against what the stream needs.
        val analytics = object : AnalyticsListener {
            override fun onBandwidthEstimate(
                eventTime: AnalyticsListener.EventTime,
                totalLoadTimeMs: Int,
                totalBytesLoaded: Long,
                bitrateEstimate: Long,
            ) {
                bandwidthBps = bitrateEstimate
                bytesLoaded += totalBytesLoaded
            }

            override fun onDroppedVideoFrames(
                eventTime: AnalyticsListener.EventTime,
                droppedFrames: Int,
                elapsedMs: Long,
            ) {
                droppedCount += droppedFrames.toLong()
            }
        }
        exo?.addListener(listener)
        exo?.addAnalyticsListener(analytics)
        exo?.let { player ->
            com.aussie.tv.data.MediaSessionBridge.attach(
                context = context,
                player = player,
                request = request,
                onNext = if (nextTitle != null) onPlayNext else null,
                onStop = onClose,
            )
        }
        onDispose {
            val at = exo?.currentPosition ?: positionMs
            val total = exo?.duration?.takeIf { it != C.TIME_UNSET && it > 0 } ?: latestDurationMs.value
            if (!request.isLive && at > 0 && total > 0 && at < total - 5_000L) {
                playback.savePosition(progressKey, at, total)
                com.aussie.tv.data.WatchNextPublisher.publishProgress(context, request, at, total, prefs.watchNext)
            }
            if (latestScrobbleStarted.value) {
                val progress = if (total > 0) (at * 100f / total) else 0f
                // Detached so it survives the scope cancellation below.
                fireScrobble(if (progress >= 80f) "stop" else "pause", progress, detached = true)
            }
            exo?.removeListener(listener)
            exo?.removeAnalyticsListener(analytics)
            latestPlayerView.value?.player = null
            if (!com.aussie.tv.data.MediaSessionBridge.isParked(exo)) {
                com.aussie.tv.data.MediaSessionBridge.detach(exo)
                exo?.release()
            }
            ioScope.cancel()
        }
    }

    LaunchedEffect(exo) {
        var saveTicks = 0
        var scrobbleTicks = 0
        var badgeTicks = 0
        var liveStableTicks = 0
        refreshBadge()
        while (true) {
            exo?.let { player ->
                val curPos = player.currentPosition
                val curBuf = player.bufferedPosition
                val total = player.duration
                val curDur = if (total != C.TIME_UNSET && total > 0) total else durationMs
                // Only write Compose snapshot states while HUD/panels are open (or when duration changes)
                // so full-screen playback doesn't recompose the entire 1,700-line player 4x/sec.
                if (uiVisible || panel == PlayerPanel.Info || panel == PlayerPanel.Stats || (nextTitle != null && curDur > 0L && curPos >= curDur - 25_000L)) {
                    if (positionMs != curPos) positionMs = curPos
                    if (curBuf > 0 && bufferedMs != curBuf) bufferedMs = curBuf
                    if (durationMs != curDur) durationMs = curDur
                } else if (curDur != durationMs) {
                    durationMs = curDur
                }

                if (++badgeTicks >= 8) {
                    badgeTicks = 0
                    refreshBadge()
                }

                if (player.isPlaying) {
                    if (request.isLive && renderedFrame && ++liveStableTicks >= 240) {
                        liveStableTicks = 0
                        onLiveStable()
                    }
                    saveTicks++
                    scrobbleTicks++
                    if (saveTicks >= 20) {
                        saveTicks = 0
                        if (!request.isLive && !completedMarked && curPos > 0 && curDur > 0 && curPos < curDur - 2_000L) {
                            playback.savePosition(progressKey, curPos, curDur)
                            com.aussie.tv.data.WatchNextPublisher.publishProgress(context, request, curPos, curDur, prefs.watchNext)
                        }
                    }
                    // Auto-complete ONCE near the end (never loop 4x/sec).
                    if (!request.isLive && !completedMarked && durationMs > 0 && positionMs >= (durationMs * 0.92f).toLong()) {
                        completedMarked = true
                        playback.markWatched(progressKey)
                        playback.clearPosition(progressKey)
                    }
                    if (canScrobble && !scrobbleStarted && positionMs > 500L) {
                        scrobbleStarted = true
                        scrobbleStatus = "scrobbling"
                        fireScrobble("start", progressNow())
                    }
                    if (scrobbleStarted && scrobbleTicks >= 240) {
                        scrobbleTicks = 0
                        fireScrobble("pause", progressNow(), heartbeat = true)
                    }
                } else {
                    liveStableTicks = 0
                }
            }

            val end = sleepEndAt
            if (end > 0L) {
                val left = end - System.currentTimeMillis()
                if (left <= 0L) {
                    exo?.pause()
                    sleepEndAt = 0L
                    sleepRemaining = 0L
                    toast = "Sleep timer ended. Paused."
                } else {
                    sleepRemaining = left
                }
            }

            val now = exo?.currentPosition ?: positionMs
            val current = segments.firstOrNull {
                now >= it.startMs && now < it.endMs && it.key !in handled.value
            }
            if (current != null) {
                val isOutro = current.isOutro
                val autoSkip = if (isOutro) prefs.autoSkipOutro else prefs.autoSkipIntro
                if (autoSkip) {
                    exo?.seekTo(current.endMs)
                    handled.value = handled.value + current.key
                    toast = "Skipped ${current.label.lowercase().removePrefix("skip ")}"
                    activeSkip = null
                    skipVisible = false
                } else if (activeSkip?.key != current.key) {
                    activeSkip = current
                    skipVisible = true
                }
            } else {
                segments.forEach { segment ->
                    if (now < segment.startMs && segment.key in handled.value) {
                        handled.value = handled.value - segment.key
                    }
                }
                activeSkip = null
                skipVisible = false
            }

            // Auto stall watchdog: recover when playback stops advancing.
            val posNow = exo?.currentPosition ?: positionMs
            if (posNow != lastAdvancePos || !playing) {
                if (posNow != lastAdvancePos) {
                    lastAdvancePos = posNow
                    lastAdvanceAt = System.currentTimeMillis()
                    stallRecovery = false
                } else if (!playing && !buffering) {
                    lastAdvanceAt = System.currentTimeMillis()
                }
            }
            val stalledFor = System.currentTimeMillis() - lastAdvanceAt
            val canFailover = request.mediaKey?.startsWith("yt:") == true || request.mediaKey?.startsWith("imdb:") == true
            if (!stallRecovery && failure == null && !request.isLive && canFailover) {
                if (playing && stalledFor > 15_000) {
                    stallRecovery = true
                    if (posNow > 0 && durationMs > 0) playback.savePosition(progressKey, posNow, durationMs)
                    toast = "Playback stalled. Trying next source automatically..."
                    onStreamFailed(false)
                } else if (buffering && stalledFor > 25_000) {
                    stallRecovery = true
                    if (posNow > 0 && durationMs > 0) playback.savePosition(progressKey, posNow, durationMs)
                    toast = "Buffering too long. Trying next source automatically..."
                    onStreamFailed(false)
                }
            }
            delay(250)
        }
    }

    LaunchedEffect(activeSkip) {
        if (activeSkip == null) return@LaunchedEffect
        delay(prefs.skipButtonSec.coerceIn(2, 30) * 1000L)
        skipVisible = false
    }

    LaunchedEffect(exo, durationMs) {
        if (resumed || durationMs <= 0 || exo == null || request.isLive) return@LaunchedEffect
        resumed = true
        val saved = playback.position(progressKey)
        if (prefs.resumeEnabled && saved > 5_000L && saved < durationMs - 10_000L) {
            exo.seekTo(saved)
            toast = "Resuming from ${durationLabel(saved / 1000)}"
        }
    }

    LaunchedEffect(request, durationMs, fetchTick) {
        if (durationMs <= 0 || request.isLive) return@LaunchedEffect
        // Anime skip tables never cover YouTube clips.
        if (request.mediaType == "video") return@LaunchedEffect
        val manual = playback.manualSegments(progressKey)
        if (manual.isNotEmpty()) {
            segments = manual
            return@LaunchedEffect
        }
        if (!prefs.aniskipEnabled) return@LaunchedEffect

        var found = request.segments.ifEmpty { playback.fetchedSegments(progressKey) }
        // Times the PublicMetaDB community reported for this episode, when the viewer has a key.
        if (found.isEmpty() && request.tmdbId != null && prefs.publicMetaDbKey.isNotBlank()) {
            found = attempt {
                com.aussie.tv.data.Integrations.skips(prefs, request.tmdbId, request.season != null, request.season, request.episode)
            }.getOrDefault(emptyList())
        }
        if (found.isEmpty()) {
            // Only query AniSkip when a MAL id is explicitly known or saved, or the item is anime,
            // so live-action films/shows sharing a title with an anime never get their opening cut.
            var mal = request.malId ?: playback.malId(progressKey)
            val isAnime = request.mediaType.equals("anime", true) ||
                request.subtitle.contains("anime", ignoreCase = true)
            if (mal == null && isAnime) mal = AniSkip.resolveMalId(request.title)
            if (mal != null) {
                playback.saveMalId(progressKey, mal)
                val episode = request.episode ?: playback.episode(progressKey) ?: 1
                playback.saveEpisode(progressKey, episode)
                found = AniSkip.fetch(mal, episode, durationMs / 1000.0)
                if (found.isNotEmpty()) playback.saveFetchedSegments(progressKey, found)
            }
        }
        segments = found
    }

    LaunchedEffect(panel) {
        if (panel == PlayerPanel.Tracks) tracks = exo?.currentTracks
    }

    LaunchedEffect(uiVisible, panel, interaction) {
        if (uiVisible && panel == PlayerPanel.None && failure == null) {
            // Six seconds: long enough to read the title and find a dock button from the couch.
            delay(6_000)
            uiVisible = false
        }
    }
    // Chrome hidden: the sink keeps the keys. Chrome shown: the dock takes the
    // ring itself as it composes, so there is one owner of that job. A sheet
    // holds the ring while it is open.
    LaunchedEffect(uiVisible, failure) {
        if (failure == null && !uiVisible) runCatching { rootFocus.requestFocus() }
    }

    val activity = remember(context) {
        generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
            .filterIsInstance<android.app.Activity>()
            .firstOrNull()
    }
    LaunchedEffect(tracks) {
        val fps = exo?.videoFormat?.frameRate ?: return@LaunchedEffect
        autoMatchFrameRate(activity, fps)
    }
    DisposableEffect(activity) {
        onDispose { autoMatchFrameRate(activity, null) }
    }
    LaunchedEffect(toast) {
        if (toast != null) {
            delay(2_400)
            toast = null
        }
    }
    LaunchedEffect(notice) {
        if (notice != null) {
            toast = notice
            onNoticeShown()
        }
    }

    val showNext = nextTitle != null && !request.isLive && !nextDismissed &&
        (ended || (durationMs > 0 && durationMs - positionMs in 0..20_000L))
    LaunchedEffect(showNext, countdown, prefs.autoplayNext) {
        if (!showNext || !prefs.autoplayNext) {
            countdown = -1
            return@LaunchedEffect
        }
        if (countdown < 0) countdown = prefs.autoplayCountdownSec.coerceIn(3, 20)
        if (countdown == 0) {
            onPlayNext()
            return@LaunchedEffect
        }
        delay(1_000)
        countdown -= 1
    }

    // The player owns Back while it is up. One ladder: close the editor, then
    // the panel, then hide the controls, then leave the picture. The source
    // list is the "more sources" button, so Back never opens it.
    BackHandler {
        when {
            edit != null -> edit = null
            panel != PlayerPanel.None -> panel = PlayerPanel.None
            uiVisible -> uiVisible = false
            else -> onClose()
        }
    }

    // A failed stream leaves one way out; close anything else and put the remote on it.
    LaunchedEffect(failure) {
        if (failure != null) {
            panel = PlayerPanel.None
            edit = null
            delay(160)
            runCatching { errorFocus.requestFocus() }
        }
    }

    val controlsAlpha by animateFloatAsState(if (uiVisible) 1f else 0f, tween(260))
    val controlsY by animateFloatAsState(if (uiVisible) 0f else 48f, tween(260))
    val infoAlpha by animateFloatAsState(if (uiVisible) 1f else 0f, tween(300))
    val infoY by animateFloatAsState(if (uiVisible) 0f else -24f, tween(300))
    val skip = activeSkip
    val skipSlide by animateFloatAsState(if (skipVisible) 0f else 90f, tween(260))
    val nextSlide by animateFloatAsState(if (showNext) 0f else 110f, tween(320))

    var openedBySeek by remember { mutableStateOf(false) }

    LaunchedEffect(uiVisible) {
        if (uiVisible) {
            exo?.let { player ->
                positionMs = player.currentPosition
                if (player.bufferedPosition > 0) bufferedMs = player.bufferedPosition
                val total = player.duration
                if (total != C.TIME_UNSET && total > 0) durationMs = total
            }
        } else {
            openedBySeek = false
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(INK)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (event.key == Key.Back || event.key == Key.Escape) {
                    when {
                        edit != null -> { edit = null; true }
                        panel != PlayerPanel.None -> { panel = PlayerPanel.None; true }
                        else -> false
                    }
                } else {
                    // A sheet, the edit dialog, or the error panel owns the remote while open.
                    if (edit != null || failure != null || panel != PlayerPanel.None) return@onPreviewKeyEvent false
                    // Dedicated hardware media keys always work, even while the OSD dock is visible.
                    when (event.key) {
                        Key.MediaPlayPause -> {
                            interaction++; uiVisible = true
                            exo?.let { it.playWhenReady = !it.playWhenReady }
                            return@onPreviewKeyEvent true
                        }
                        Key.MediaPlay -> {
                            interaction++; uiVisible = true; exo?.play()
                            return@onPreviewKeyEvent true
                        }
                        Key.MediaPause -> {
                            interaction++; uiVisible = true; exo?.pause()
                            return@onPreviewKeyEvent true
                        }
                        Key.MediaRewind -> {
                            interaction++; openedBySeek = !request.isLive; uiVisible = true; seekBy(-prefs.seekStepSec * 1000L)
                            return@onPreviewKeyEvent true
                        }
                        Key.MediaFastForward -> {
                            interaction++; openedBySeek = !request.isLive; uiVisible = true; seekBy(prefs.seekStepSec * 1000L)
                            return@onPreviewKeyEvent true
                        }
                        else -> Unit
                    }
                    val controlsOpen = uiVisible
                    interaction++
                    uiVisible = true
                    if (controlsOpen) {
                        false
                    } else {
                        when (event.key) {
                            // With nothing on screen, OK only brings the controls up. It
                            // used to toggle play and pause as well, so a press meant to
                            // look at the choices also stopped the film. Play and pause
                            // is the next OK, on the dock's play button, or the media key.
                            Key.DirectionCenter, Key.Enter, Key.Spacebar -> true
                            // Live: the arrows change station, the way CH+ and CH- do on
                            // a remote that has them. Past either end of the list the
                            // press is still used, so focus never leaves the picture.
                            Key.DirectionUp -> {
                                if (request.isLive) onZap?.invoke(1)
                                true
                            }
                            // Films and shows have no station to change: Down opens the info sheet.
                            Key.DirectionDown -> {
                                if (request.isLive) onZap?.invoke(-1) else panel = PlayerPanel.Info
                                true
                            }
                            Key.Menu -> true
                            Key.DirectionLeft -> {
                                if (!request.isLive) {
                                    openedBySeek = true
                                    seekBy(-prefs.seekStepSec * 1000L)
                                }
                                true
                            }
                            Key.DirectionRight -> {
                                if (!request.isLive) {
                                    openedBySeek = true
                                    seekBy(prefs.seekStepSec * 1000L)
                                }
                                true
                            }
                            else -> false
                        }
                    }
                }
            },
    ) {
        // A one-pixel key sink holds focus while the dock is hidden. A full-screen
        // focusable root would swallow LEFT/RIGHT once the dock opens. It stands
        // down while a sheet is open, so UP from the sheet cannot land behind it.
        if (panel == PlayerPanel.None) {
            Box(
                Modifier
                    .size(1.dp)
                    .align(Alignment.TopStart)
                    .focusRequester(rootFocus)
                    .focusable(),
            )
        }

        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    isFocusable = false
                    // A film is not a reason for the TV to sleep.
                    keepScreenOn = true
                    player = exo
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    this.resizeMode = resizeMode
                }.also { playerView = it }
            },
            update = { view -> view.resizeMode = resizeMode },
            modifier = Modifier.fillMaxSize(),
        )

        // Until the first frame arrives the video surface is black, so the art
        // and the red glow show there instead. After that they are gone, and
        // nothing dims the film.
        if (!renderedFrame || failure != null) {
            val art = request.artUrl
            if (!art.isNullOrBlank()) {
                RemoteImage(
                    url = art,
                    label = "",
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { scaleX = 1.12f; scaleY = 1.12f; alpha = 0.45f }
                        .blur(14.dp),
                )
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Black.copy(alpha = 0.72f),
                                Color.Transparent,
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.92f),
                            ),
                        ),
                    ),
            )
            Canvas(Modifier.fillMaxSize()) {
                drawRect(
                    Brush.radialGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)),
                        center = Offset(size.width / 2f, size.height / 2f),
                        radius = size.maxDimension * 0.72f,
                    ),
                )
            }
        }

        // A light scrim over the picture, only while the controls are open, so
        // the dock and the title stay readable without washing out the film.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = if (failure != null) 1f else controlsAlpha }
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Black.copy(alpha = 0.55f),
                            Color.Transparent,
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.80f),
                        ),
                    ),
                ),
        )

        if (!playing && !buffering && failure == null) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(88.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.32f)),
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(Glyph.Play, 40.dp, PAPER)
            }
        }

        // Live sports: the scorebug sits top centre while the controls are away,
        // and the picture shows through it.
        val bug = if (prefs.scorebug) {
            (request.channelId ?: request.timeshiftOf)?.let { LocalLiveBugs.current[it] }
        } else {
            null
        }
        val bugAlpha by animateFloatAsState(
            if (bug != null && !uiVisible && panel == PlayerPanel.None && failure == null && !buffering) 1f else 0f,
            tween(400),
            label = "scorebug",
        )
        if (bug != null) {
            BroadcastBug(
                bug,
                BugSize.Large,
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = Overlay.edgeV)
                    // See-through, so the play behind the bug still reads.
                    .graphicsLayer { alpha = bugAlpha * 0.78f },
                flat = true,
            )
        }

        // Minimal overlay: the title, one line of context, nothing else. Every
        // number lives in the stats sheet, where a viewer asks for it.
        Column(
            Modifier
                .align(Alignment.TopStart)
                .padding(start = Overlay.edgeH, end = Overlay.edgeH, top = Overlay.edgeV)
                .graphicsLayer { alpha = if (failure == null && !buffering) infoAlpha else 0f; translationY = infoY },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(
                    request.title,
                    display(44.sp, PAPER).copy(shadow = Shadow(Color.Black, Offset(2f, 3f), 12f)),
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                )
                if (badge != null || !request.certification.isNullOrBlank()) {
                    Spacer(Modifier.width(Overlay.pad))
                    PlaybackBadges(badge, certification = request.certification)
                }
            }
            Spacer(Modifier.height(Overlay.gap))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val tag = when {
                    request.isLive -> "LIVE"
                    isTimeshift -> "PAUSED LIVE"
                    request.timeshiftOf != null -> "CATCH-UP"
                    request.mediaType == "video" -> "YOUTUBE"
                    else -> null
                }
                if (tag != null) {
                    Chip(tag, PAPER)
                    Spacer(Modifier.width(Overlay.gap))
                }
                Txt(
                    buildString {
                        append(request.subtitle)
                        if (durationMs > 0 && !request.isLive) {
                            append("  \u00B7  ")
                            append(durationLabel(durationMs / 1000))
                        }
                    }.uppercase(Locale.US),
                    cond(13.sp, PAPER_DIM, 1.6.sp),
                    maxLines = 1,
                )
            }
        }

        if (buffering && failure == null) {
            PlayerSpinner(Modifier.align(Alignment.Center))
        }

        failure?.let { message ->
            Column(
                Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth(0.72f)
                    .widthIn(max = 680.dp)
                    .clip(RoundedCornerShape(Radii.lg))
                    .background(Color.Black.copy(alpha = 0.92f))
                    .padding(Space.lg),
            ) {
                Txt("Playback stopped", display(30.sp, PAPER), maxLines = 1)
                Spacer(Modifier.height(Space.xs))
                Txt(message.take(220), body(21.sp, PAPER_DIM), maxLines = 4)
                Spacer(Modifier.height(Overlay.pad))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    ChromeButton(
                        "Try again",
                        glyph = Glyph.Refresh,
                        modifier = Modifier.focusRequester(errorFocus),
                        onClick = onRetry,
                    )
                    if (request.fallbackUrl != null) {
                        ChromeButton(
                            "Watch on YouTube",
                            glyph = Glyph.Broadcast,
                            onClick = { AppsRepository.openYouTube(context, request.fallbackUrl) },
                        )
                    }
                    ChromeButton("Close", glyph = Glyph.Close, onClick = onClose)
                }
            }
        }

        if (skip != null && skipVisible && failure == null && panel == PlayerPanel.None) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        end = Overlay.edgeH,
                        bottom = (if (uiVisible) Overlay.dockLift else Overlay.edgeV) + if (showNext) 136.dp else 0.dp,
                    )
                    .graphicsLayer { translationX = skipSlide },
            ) {
                SkipCard(skip) {
                    exo?.seekTo(skip.endMs)
                    handled.value = handled.value + skip.key
                    activeSkip = null
                    skipVisible = false
                }
            }
        }

        if (showNext && panel == PlayerPanel.None) {
            val label = nextTitle.orEmpty().uppercase(Locale.US)
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = Overlay.edgeH, bottom = if (uiVisible) Overlay.dockLift else Overlay.edgeV)
                    .graphicsLayer { alpha = if (showNext) 1f else 0f; translationY = nextSlide },
            ) {
                NextCard(
                    title = label,
                    artUrl = request.artUrl,
                    countdown = countdown,
                    autoplay = prefs.autoplayNext,
                    onPlay = onPlayNext,
                    onDismiss = { nextDismissed = true },
                )
            }
        }

        // The sheet owns the ring while it is open, so the dock, the timeline and
        // the cards leave with it. Nothing focusable is left behind the sheet.
        if (uiVisible && failure == null && panel == PlayerPanel.None) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = Overlay.edgeH, end = Overlay.edgeH, bottom = Overlay.edgeV)
                    .graphicsLayer { alpha = controlsAlpha; translationY = controlsY },
            ) {
                // The dock just composed: take the retained button as soon as one
                // of them can hold focus, and retry through the buffering frame.
                LaunchedEffect(Unit) {
                    repeat(10) {
                        // A sheet owns the ring while it is open.
                        if (panel != PlayerPanel.None) return@LaunchedEffect
                        if (openedBySeek && !request.isLive) {
                            if (runCatching { timelineFocus.requestFocus() }.isSuccess) {
                                return@LaunchedEffect
                            }
                        }
                        // The retained index can sit past the last button (the live
                        // button comes and goes), so fall back to Play/Pause then the first.
                        val wanted = dockIndex.coerceIn(0, dockFocus.lastIndex)
                        for (index in listOf(wanted, 2, 0)) {
                            if (runCatching { dockFocus[index].requestFocus() }.isSuccess) {
                                return@LaunchedEffect
                            }
                        }
                        delay(150)
                    }
                }

                Timeline(
                    positionMs = positionMs,
                    durationMs = durationMs,
                    bufferedMs = bufferedMs,
                    segments = segments,
                    isLive = request.isLive,
                    artUrl = request.artUrl,
                    focusRequester = timelineFocus,
                    onSeekBy = { dir -> seekBy(dir * prefs.seekStepSec * 1000L) },
                    onTogglePlay = { exo?.let { it.playWhenReady = !it.playWhenReady } },
                )
                Spacer(Modifier.height(Overlay.gap))
                                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Space.xs, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!request.isLive) {
                        PlayerIconButton(
                            Glyph.Restart,
                            "Restart",
                            modifier = dockModifier(0, dockFocus) { dockIndex = it },
                        ) {
                            exo?.seekTo(0)
                            exo?.playWhenReady = true
                        }
                    }

                    PlayerIconButton(
                        Glyph.Back,
                        "Back ${prefs.seekStepSec} seconds",
                        modifier = dockModifier(1, dockFocus) { dockIndex = it },
                    ) { seekBy(-prefs.seekStepSec * 1000L) }

                    PlayerIconButton(
                        glyph = if (playing) Glyph.Pause else Glyph.Play,
                        label = if (playing) "Pause" else "Play",
                        size = Overlay.row,
                        modifier = dockModifier(2, dockFocus) { dockIndex = it },
                    ) { exo?.let { it.playWhenReady = !it.playWhenReady } }

                    PlayerIconButton(
                        Glyph.Arrow,
                        "Forward ${prefs.seekStepSec} seconds",
                        modifier = dockModifier(3, dockFocus) { dockIndex = it },
                    ) { seekBy(prefs.seekStepSec * 1000L) }

                    if (nextTitle != null) {
                        PlayerIconButton(
                            Glyph.Arrow,
                            "Next episode",
                            modifier = dockModifier(4, dockFocus) { dockIndex = it },
                        ) { onPlayNext() }
                    }

                    DockDivider()

                    PlayerIconButton(
                        Glyph.Subtitles,
                        "Audio and subtitles",
                        modifier = dockModifier(5, dockFocus) { dockIndex = it },
                    ) { panel = PlayerPanel.Tracks }

                    PlayerIconButton(
                        Glyph.Info,
                        "More options",
                        modifier = dockModifier(6, dockFocus) { dockIndex = it },
                    ) { panel = PlayerPanel.More }

                    PlayerIconButton(
                        Glyph.Layers,
                        "Background play",
                        modifier = dockModifier(7, dockFocus) { dockIndex = it },
                    ) {
                        exo?.let { player ->
                            com.aussie.tv.data.MediaSessionBridge.parkMinimized(player, request)
                            onClose()
                        }
                    }

                    val goLive = onGoLive ?: if (request.isLive) ({ exo?.seekToDefaultPosition(); exo?.playWhenReady = true }) else null
                    if (goLive != null) {
                        DockDivider()
                        PlayerIconButton(
                            Glyph.Live,
                            "Go live",
                            modifier = dockModifier(8, dockFocus) { dockIndex = it },
                        ) { goLive() }
                    }
                }            }
        }

        toast?.let { message ->
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = Overlay.edgeV + Overlay.row + Overlay.gap)
                    .clip(RoundedCornerShape(Radii.sm))
                    .background(Color.Black.copy(alpha = 0.88f))
                    .padding(horizontal = Overlay.pad, vertical = Space.xs),
            ) {
                Txt(message, body(17.sp, PAPER), maxLines = 1)
            }
        }

        if (panel != PlayerPanel.None) {
            // The sheet takes the ring on the first control it shows, so one
            // press works and BACK still closes it.
            val firstRow = sheetFirst
            PlayerSheet(
                onClose = { panel = PlayerPanel.None },
                initialFocus = firstRow,
            ) {
                when (panel) {
                    PlayerPanel.Info -> InfoPanel(
                        request, scrobbleStatus, segments, positionMs, durationMs, prefs, speed, firstRow,
                    )
                    PlayerPanel.Tracks -> TracksPanel(
                        exo, tracks, trackTab, firstRow,
                        onTab = { trackTab = it },
                        onSelect = ::selectTrack,
                        onSubtitlesOff = ::setSubtitlesOff,
                    )
                    PlayerPanel.Sleep -> SleepPanel(
                        sleepRemaining, sleepEndAt, firstRow,
                        onSet = { setSleep(it); panel = PlayerPanel.None },
                    )
                    PlayerPanel.Speed -> SpeedPanel(
                        speed = speed,
                        firstFocus = firstRow,
                        onSet = {
                            speed = it
                            exo?.setPlaybackSpeed(it)
                            toast = "Speed ${speedText(it)}x"
                            panel = PlayerPanel.None
                        },
                    )
                    PlayerPanel.More -> MorePanel(
                        request = request,
                        prefs = prefs,
                        speed = speed,
                        resizeMode = resizeMode,
                        sleepActive = sleepEndAt > 0L,
                        hasNext = nextTitle != null,
                        onOpenTracks = { panel = PlayerPanel.Tracks },
                        onOpenSpeed = { panel = PlayerPanel.Speed },
                        onOpenSleep = { panel = PlayerPanel.Sleep },
                        onOpenStats = { panel = PlayerPanel.Stats },
                        onOpenInfo = { panel = PlayerPanel.Info },
                        onOpenSkip = { panel = PlayerPanel.Skip },
                        onCycleAspect = {
                            resizeMode = nextResizeMode(resizeMode)
                            toast = resizeLabel(resizeMode)
                        },
                        onRestart = { exo?.seekTo(0); exo?.playWhenReady = true; panel = PlayerPanel.None },
                        onNext = { panel = PlayerPanel.None; onPlayNext() },
                        firstFocus = firstRow,
                    )

                    PlayerPanel.Stats -> StatsPanel(
                        exo, positionMs, bufferedMs, speed, resizeMode,
                        bandwidthBps, droppedCount, bytesLoaded, reconnects, firstRow,
                    )
                    PlayerPanel.Skip -> SkipToolsPanel(
                        request, playback, progressKey, firstRow,
                        onEdit = { edit = it },
                        onClear = {
                            playback.saveManualSegments(progressKey, emptyList())
                            segments = emptyList()
                            fetchTick++
                            toast = "Manual ranges cleared"
                        },
                    )
                    else -> Unit
                }
            }
        }
    }
}

/** Dock button focus that also records which button the viewer is on. */
private fun dockModifier(index: Int, requesters: List<FocusRequester>, onFocused: (Int) -> Unit): Modifier =
    Modifier.focusRequester(requesters[index]).onFocusChanged { if (it.isFocused) onFocused(index) }

/** A CDN link that expired or lost its auth answers 401, 403 or 410. */
private fun linkExpired(error: PlaybackException): Boolean {
    val cause = error.cause
    if (cause is HttpDataSource.InvalidResponseCodeException) {
        return cause.responseCode == 401 || cause.responseCode == 403 || cause.responseCode == 410
    }
    return false
}

/** Player errors in plain words: the code name stays out of the viewer's way. */
private fun playErrorMessage(error: PlaybackException): String = when (error.errorCode) {
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
        "This stream was refused. Check the channel or playlist and try again."
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
        "The source isn't responding. Check your connection and try again."
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
        "This stream is no longer available."
    PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED ->
        "This stream can't play over an unsecured connection."
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ->
        "This device doesn't support this stream's format."
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ->
        "This stream is damaged or incomplete. Try another source."
    else -> "Playback couldn't start. Try another source."
}

@OptIn(UnstableApi::class)
private fun nextResizeMode(mode: Int): Int = when (mode) {
    AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
}

@OptIn(UnstableApi::class)
private fun resizeLabel(mode: Int): String = when (mode) {
    AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "Aspect: Zoom"
    AspectRatioFrameLayout.RESIZE_MODE_FILL -> "Aspect: Fill"
    else -> "Aspect: Fit"
}

@Composable
private fun SpeedPanel(
    speed: Float,
    firstFocus: FocusRequester,
    onSet: (Float) -> Unit,
) {
    PanelHeader("Playback speed", "Choose a speed for this video.")
    SPEEDS.forEachIndexed { index, option ->
        val selected = kotlin.math.abs(speed - option.value) < 0.01f
        SheetRow(
            option.label,
            selected = selected,
            modifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier,
        ) { onSet(option.value) }
    }
}

@Composable
private fun MorePanel(
    request: PlayRequest,
    prefs: Prefs,
    speed: Float,
    resizeMode: Int,
    sleepActive: Boolean,
    hasNext: Boolean,
    onOpenTracks: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenSleep: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenInfo: () -> Unit,
    onOpenSkip: () -> Unit,
    onCycleAspect: () -> Unit,
    onRestart: () -> Unit,
    onNext: () -> Unit,
    firstFocus: FocusRequester,
) {
    PanelHeader("Player options", request.title)
    SheetRow("Audio & subtitles", "Language and captions", modifier = Modifier.focusRequester(firstFocus), onClick = onOpenTracks)
    SheetRow("Speed", speedText(speed) + "x", onClick = onOpenSpeed)
    SheetRow("Aspect ratio", resizeLabel(resizeMode).removePrefix("Aspect: "), onClick = onCycleAspect)
    SheetRow("Sleep timer", if (sleepActive) "On" else "Off", onClick = onOpenSleep)
    if (!request.isLive) {
        SheetRow("Restart from beginning", null, onClick = onRestart)
    }
    if (hasNext) {
        SheetRow("Play next", request.subtitle, onClick = onNext)
    }

    SheetRow("Playback info", null, onClick = onOpenInfo)
    SheetRow("Playback stats", "Technical details", onClick = onOpenStats)
}

private fun speedText(speed: Float): String = String.format(Locale.US, "%.2f", speed)

/** Auto frame-rate match (no manual input). Best-effort on Android TV displays. */
private fun autoMatchFrameRate(activity: android.app.Activity?, fps: Float?) {
    val act = activity ?: return
    val window = act.window ?: return
    val display = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
        act.display
    } else {
        @Suppress("DEPRECATION")
        window.windowManager.defaultDisplay
    } ?: return
    val modes = display.supportedModes ?: return
    val current = display.mode ?: return
    val attrs = window.attributes
    if (fps == null || fps <= 0f) {
        if (attrs.preferredDisplayModeId != 0) {
            attrs.preferredDisplayModeId = 0
            window.attributes = attrs
        }
        return
    }
    val candidates = modes.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
    fun score(mode: android.view.Display.Mode): Float {
        val rate = mode.refreshRate
        val direct = kotlin.math.abs(rate - fps)
        val double = kotlin.math.abs(rate - fps * 2f)
        val ntsc = kotlin.math.abs(rate - fps * 1000f / 1001f)
        return minOf(direct, double, ntsc)
    }
    val best = candidates.minByOrNull { score(it) } ?: return
    if (score(best) > 0.08f) return
    if (best.modeId != current.modeId && attrs.preferredDisplayModeId != best.modeId) {
        attrs.preferredDisplayModeId = best.modeId
        window.attributes = attrs
    }
}

private fun mbps(bps: Long): String =
    if (bps <= 0) "-" else String.format(Locale.US, "%.1f Mb/s", bps / 1_000_000.0)

@Composable
private fun DockDivider() {
    Box(Modifier.width(1.dp).height(22.dp).background(Color.White.copy(alpha = 0.16f)))
}

/** The skip prompt: a quiet card, and one action that fills white on focus. */
@Composable
private fun SkipCard(segment: SkipSegment, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier
            .width(300.dp)
            .clip(RoundedCornerShape(Radii.md))
            .background(Color.Black.copy(alpha = 0.86f))
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(Overlay.pad),
    ) {
        Txt("Skip ${segment.label.lowercase(Locale.US)}", body(22.sp, PAPER), maxLines = 1)
        Spacer(Modifier.height(Space.xxs))
        Txt(
            "TO ${durationLabel(segment.endMs / 1000)}",
            cond(12.sp, PAPER_DIM, 1.6.sp),
            maxLines = 1,
        )
        Spacer(Modifier.height(Overlay.pad))
        Box(
            Modifier
                .fillMaxWidth()
                .height(Overlay.line)
                .clip(RoundedCornerShape(Radii.sm))
                .background(if (focused) PAPER else Color.White.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Txt("SKIP", cond(14.sp, if (focused) Color.Black else PAPER, 2.sp), maxLines = 1)
        }
    }
}

@Composable
private fun NextCard(
    title: String,
    artUrl: String?,
    countdown: Int,
    autoplay: Boolean,
    onPlay: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        Modifier
            .width(400.dp)
            .clip(RoundedCornerShape(Radii.md))
            .background(Color.Black.copy(alpha = 0.90f))
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(Radii.md)),
    ) {
        Box(Modifier.height(120.dp)) {
            RemoteImage(url = artUrl, label = "", modifier = Modifier.fillMaxSize())
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f)))),
            )
            Row(Modifier.align(Alignment.TopStart).padding(Overlay.pad)) {
                Chip("UP NEXT", PAPER)
            }
        }
        Column(Modifier.padding(Overlay.pad)) {
            Txt(title, display(24.sp, PAPER), maxLines = 2)
            Spacer(Modifier.height(Overlay.gap))
            Txt(
                when {
                    !autoplay -> "Ready to play next"
                    countdown >= 0 -> "Playing automatically in ${countdown}s"
                    else -> "Playing automatically..."
                },
                cond(12.sp, PAPER_DIM, 1.6.sp),
                maxLines = 1,
            )
            Spacer(Modifier.height(Overlay.gap))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                ChromeButton("Play now", glyph = Glyph.Play, onClick = onPlay)
                ChromeButton("Dismiss", glyph = Glyph.Close, onClick = onDismiss)
            }
        }
    }
}

@Composable
private fun Timeline(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    segments: List<SkipSegment>,
    isLive: Boolean,
    artUrl: String?,
    focusRequester: FocusRequester,
    onSeekBy: (Long) -> Unit,
    onTogglePlay: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var trackWidth by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val played = if (isLive || durationMs <= 0) 1f else positionMs.toFloat() / durationMs
    val buffered = if (durationMs <= 0) 0f else bufferedMs.toFloat() / durationMs

    Box(Modifier.fillMaxWidth()) {
        // The scrub preview sits above the line, outside the dock's own height.
        if (focused && !isLive && durationMs > 0 && trackWidth > 0f) {
            val startDp = 74.dp
            val trackDp = with(density) { trackWidth.toDp() }
            val thumbDp = startDp + with(density) { (trackWidth * played.coerceIn(0f, 1f)).toDp() }
            val maxOffset = (startDp + trackDp - 160.dp).coerceAtLeast(0.dp)
            Column(
                Modifier
                    .align(Alignment.TopStart)
                    .offset(x = (thumbDp - 80.dp).coerceIn(0.dp, maxOffset), y = (-104).dp)
                    .width(160.dp)
                    .clip(RoundedCornerShape(Radii.sm))
                    .background(Color.Black.copy(alpha = 0.94f)),
            ) {
                Box(Modifier.height(86.dp)) {
                    RemoteImage(url = artUrl, label = "", modifier = Modifier.fillMaxSize())
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)))),
                    )
                }
                Txt(
                    durationLabel(positionMs / 1000),
                    digits(14.sp, PAPER),
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = Space.xxs),
                    maxLines = 1,
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (isLive) {
                IconLabel(Glyph.Sensors, "LIVE", digits(15.sp, PAPER), PAPER, iconSize = 14.dp)
            } else {
                Txt(durationLabel(positionMs / 1000), digits(15.sp, PAPER), maxLines = 1)
            }
            Spacer(Modifier.width(Space.sm))
            Canvas(
                Modifier
                    .weight(1f)
                    .height(Overlay.line)
                    .onSizeChanged { trackWidth = it.width.toFloat() }
                    .focusRequester(focusRequester)
                    .focusable()
                    .onFocusChanged { focused = it.isFocused }
                    .clickable { onTogglePlay() }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.DirectionLeft -> if (!isLive) { onSeekBy(-1); true } else false
                            Key.DirectionRight -> if (!isLive) { onSeekBy(1); true } else false
                            Key.DirectionCenter, Key.Enter -> {
                                onTogglePlay()
                                true
                            }
                            else -> false
                        }
                    },
            ) {
                val width = size.width
                val centre = size.height / 2f
                // Thin at rest, a little thicker under the ring. Nothing more.
                val bar = if (focused) 5.dp.toPx() else 3.dp.toPx()
                val radius = CornerRadius(bar / 2f)
                drawRoundRect(
                    PAPER.copy(alpha = 0.24f),
                    topLeft = Offset(0f, centre - bar / 2f),
                    size = Size(width, bar),
                    cornerRadius = radius,
                )
                if (durationMs > 0 && !isLive) {
                    val seen = played.coerceIn(0f, 1f)
                    val ahead = buffered.coerceIn(0f, 1f)
                    if (ahead > seen) {
                        drawRoundRect(
                            PAPER.copy(alpha = 0.40f),
                            topLeft = Offset(width * seen, centre - bar / 2f),
                            size = Size(width * (ahead - seen), bar),
                            cornerRadius = radius,
                        )
                    }
                }
                drawRoundRect(
                    PAPER.copy(alpha = if (isLive) 0.55f else 1f),
                    topLeft = Offset(0f, centre - bar / 2f),
                    size = Size(width * played.coerceIn(0f, 1f), bar),
                    cornerRadius = radius,
                )
                // Skip ranges ride the line as dark marks, not as a second colour.
                if (durationMs > 0 && !isLive) {
                    segments.forEach { segment ->
                        val start = (segment.startMs.toFloat() / durationMs).coerceIn(0f, 1f)
                        val end = (segment.endMs.toFloat() / durationMs).coerceIn(0f, 1f)
                        drawRoundRect(
                            Color.Black.copy(alpha = 0.30f),
                            topLeft = Offset(width * start, centre - bar / 2f),
                            size = Size(width * (end - start).coerceAtLeast(0f), bar),
                            cornerRadius = radius,
                        )
                    }
                }
                if (focused) {
                    drawCircle(
                        PAPER,
                        radius = 5.dp.toPx(),
                        center = Offset(width * played.coerceIn(0f, 1f), centre),
                    )
                }
            }
            Spacer(Modifier.width(Space.sm))
            val rightLabel = when {
                isLive -> "LIVE"
                durationMs > 0 -> "-${durationLabel(((durationMs - positionMs).coerceAtLeast(0L)) / 1000)}"
                else -> durationLabel(durationMs / 1000)
            }
            Txt(
                rightLabel,
                digits(15.sp, PAPER_DIM),
                maxLines = 1,
            )
        }
    }
}

private val INFO_TIME_24 = java.time.format.DateTimeFormatter.ofPattern("HH:mm", Locale.US)
private val INFO_TIME_12 = java.time.format.DateTimeFormatter.ofPattern("h:mm a", Locale.US)

@Composable
private fun SkipToolsPanel(
    request: PlayRequest,
    playback: PlaybackStore,
    key: String,
    firstFocus: FocusRequester,
    onEdit: (SkipEdit) -> Unit,
    onClear: () -> Unit,
) {
    val manual = remember(key) { playback.manualSegments(key) }
    val mal = remember(key, request.malId) { playback.malId(key)?.toString() ?: request.malId?.toString() ?: "Not set" }
    val ep = remember(key, request.episode) { (request.episode ?: playback.episode(key))?.toString() ?: "Not set" }
    PanelHeader("Playback tools", "Skip intros and credits. Manual ranges take priority.")
    SheetRow("MAL ID", mal, modifier = Modifier.focusRequester(firstFocus)) { onEdit(SkipEdit.MalId) }
    SheetRow("Episode", ep) { onEdit(SkipEdit.Episode) }
    SheetRow(
        "Intro range",
        manual.firstOrNull { it.type == "intro" }
            ?.let { "${it.startMs / 1000}s - ${it.endMs / 1000}s" } ?: "Not set",
    ) { onEdit(SkipEdit.Intro) }
    SheetRow(
        "Outro range",
        manual.firstOrNull { it.type == "outro" }
            ?.let { "${it.startMs / 1000}s - ${it.endMs / 1000}s" } ?: "Not set",
    ) { onEdit(SkipEdit.Outro) }
    SheetRow("Clear manual ranges", "Use AniSkip timings instead") { onClear() }
}

@Composable
private fun InfoPanel(
    request: PlayRequest,
    scrobble: String,
    segments: List<SkipSegment>,
    position: Long,
    duration: Long,
    prefs: Prefs,
    speed: Float,
    firstFocus: FocusRequester,
) {
    val endsAt = if (!request.isLive && duration > position) {
        val remSec = (((duration - position) / speed.coerceAtLeast(0.25f)) / 1000.0).toLong().coerceAtLeast(0L)
        val end = java.time.LocalTime.now().plusSeconds(remSec)
        end.format(if (prefs.clock24) INFO_TIME_24 else INFO_TIME_12)
    } else null
    PanelHeader("Info", request.subtitle)
    SheetRow(
        "Position",
        "${durationLabel(position / 1000)} / ${durationLabel(duration / 1000)}",
        modifier = Modifier.focusRequester(firstFocus),
    )
    if (endsAt != null) SheetRow("Ends at", endsAt)
    SheetRow("Speed", speedText(speed) + "x")
    SheetRow("Skip markers", "${segments.size} - AniSkip ${if (prefs.aniskipEnabled) "on" else "off"}")
    SheetRow("Resume", if (prefs.resumeEnabled) "On" else "Off")
    SheetRow("Sync", scrobble.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() })
}

@Composable
private fun TracksPanel(
    exo: ExoPlayer?,
    tracks: Tracks?,
    tab: TrackTab,
    firstFocus: FocusRequester,
    onTab: (TrackTab) -> Unit,
    onSelect: (Tracks.Group, Int) -> Unit,
    onSubtitlesOff: (Boolean) -> Unit,
) {
    PanelHeader("Audio & subtitles", "Pick a language or track.")
    SheetTabs(
        listOf("Audio", "Subtitles"),
        if (tab == TrackTab.Audio) "Audio" else "Subtitles",
        firstFocus,
    ) { onTab(if (it == "Audio") TrackTab.Audio else TrackTab.Subtitles) }
    Spacer(Modifier.height(Overlay.gap))
    val type = if (tab == TrackTab.Audio) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
    val groups = tracks?.groups?.filter { it.type == type }.orEmpty()
    if (groups.isEmpty()) {
        Txt(
            "No ${if (tab == TrackTab.Audio) "audio" else "subtitle"} tracks for this title.",
            body(19.sp, PAPER_DIM),
            maxLines = 2,
        )
    } else {
        if (tab == TrackTab.Subtitles) {
            val off = exo?.trackSelectionParameters?.disabledTrackTypes?.contains(C.TRACK_TYPE_TEXT) == true
            SheetRow("Off", selected = off) { onSubtitlesOff(true) }
        }
        groups.forEach { group ->
            for (index in 0 until group.length) {
                val format = group.getTrackFormat(index)
                SheetRow(trackLabel(format, type), selected = group.isTrackSelected(index)) {
                    onSelect(group, index)
                }
            }
        }
        if (tab == TrackTab.Subtitles) {
            SheetRow("Turn subtitles on", "default") { onSubtitlesOff(false) }
        }
    }
}

private fun trackLabel(format: Format, type: Int): String {
    val name = format.label?.takeIf { it.isNotBlank() }
    val language = format.language?.takeIf { it.isNotBlank() && it != "und" }?.uppercase(Locale.US)
    return when (type) {
        C.TRACK_TYPE_AUDIO -> listOfNotNull(name, language, format.sampleMimeType?.substringAfter('/')?.uppercase(Locale.US))
            .joinToString(" - ").ifBlank { "Audio track" }
        else -> listOfNotNull(name, language, format.sampleMimeType?.substringAfter('/')?.uppercase(Locale.US))
            .joinToString(" - ").ifBlank { "Subtitle track" }
    }
}

@Composable
private fun SleepPanel(
    remaining: Long,
    endAt: Long,
    firstFocus: FocusRequester,
    onSet: (Int) -> Unit,
) {
    PanelHeader("Sleep timer", "Playback pauses when the timer ends.")
    if (endAt > 0L) {
        Txt("${ceil(remaining / 60_000.0).toInt()} min left", body(19.sp, PAPER), maxLines = 1)
        Spacer(Modifier.height(Overlay.gap))
    }
    // Two rows of chips: seven in one row would run off a sheet this wide.
    listOf("Off", "5", "10", "15", "30", "45", "60").chunked(4).forEachIndexed { row, options ->
        SheetTabs(options, "select", if (row == 0) firstFocus else null) {
            onSet(it.toIntOrNull() ?: 0)
        }
    }
    Spacer(Modifier.height(Space.xxs))
    Txt("Minutes. Off cancels the timer.", body(16.sp, PAPER_DIM), maxLines = 1)
}

@Composable
@OptIn(UnstableApi::class)
private fun StatsPanel(
    exo: ExoPlayer?,
    position: Long,
    buffered: Long,
    speed: Float,
    resizeMode: Int,
    bandwidth: Long,
    dropped: Long,
    loaded: Long,
    reconnects: Int,
    firstFocus: FocusRequester,
) {
    PanelHeader("Playback stats", "Stream health, updated as you watch.")
    val format = exo?.videoFormat
    val resolution = if (format != null && format.width > 0 && format.height > 0) {
        "${format.width} x ${format.height}"
    } else {
        "-"
    }
    val fps = format?.frameRate?.takeIf { it > 0f }?.let { String.format(Locale.US, "%.0f", it) } ?: "-"
    val bitrate = format?.bitrate?.takeIf { it > 0 }?.let { "${it / 1000} kb/s" } ?: "-"
    val codec = format?.codecs?.takeIf { it.isNotBlank() } ?: format?.sampleMimeType ?: "-"
    val buffer = ((buffered - position).coerceAtLeast(0L) / 1000L).toString() + " s ahead"
    val need = format?.bitrate?.takeIf { it > 0 }
    val headroom = if (need != null && bandwidth > 0) {
        val ratio = bandwidth.toDouble() / need
        if (ratio >= 1.0) String.format(Locale.US, "%.1fx the stream", ratio)
        else String.format(Locale.US, "%.0f%% of the stream", ratio * 100)
    } else {
        "-"
    }
    SheetRow("Resolution", resolution, modifier = Modifier.focusRequester(firstFocus))
    SheetRow("Frame rate", fps)
    SheetRow("Video codec", codec)
    SheetRow("Bitrate", bitrate)
    SheetRow("Bandwidth", mbps(bandwidth))
    SheetRow("Required bitrate", need?.let { mbps(it.toLong()) } ?: "-")
    SheetRow("Headroom", headroom)
    SheetRow("Buffer", buffer)
    SheetRow("Dropped frames", dropped.toString())
    SheetRow("Data used", if (loaded > 0) bytesLabel(loaded) else "-")
    SheetRow("Reconnections", reconnects.toString())
    SheetRow("Speed", speedText(speed))
    SheetRow(
        "Scaling",
        when (resizeMode) {
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "zoom"
            AspectRatioFrameLayout.RESIZE_MODE_FILL -> "fill"
            else -> "fit"
        },
    )
}
