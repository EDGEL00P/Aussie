@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.aussie.tv.ui

import android.annotation.SuppressLint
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
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.stringResource
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.extractor.metadata.Chapter
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.common.util.UnstableApi
import com.aussie.tv.R
import com.aussie.tv.data.ARCHIVE_LEAD_MS
import com.aussie.tv.data.AniSkip
import com.aussie.tv.data.AppSleepTimer
import com.aussie.tv.data.AppsRepository
import com.aussie.tv.data.AudioDelaySink
import com.aussie.tv.data.AvSync
import com.aussie.tv.data.BufferBudget
import com.aussie.tv.data.DisplayModePicker
import com.aussie.tv.data.ExternalPlayerBridge
import com.aussie.tv.data.FrameRateProbe
import com.aussie.tv.data.IntroDb
import com.aussie.tv.data.MkvSeekHeadFixDataSource
import com.aussie.tv.data.Net
import com.aussie.tv.data.OnDemandLoadControl
import com.aussie.tv.data.PlayRequest
import com.aussie.tv.data.PlaybackStore
import com.aussie.tv.data.PlayerControls
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.ScrubSteps
import com.aussie.tv.data.SettingsStore
import com.aussie.tv.data.SkipSegment
import com.aussie.tv.data.SubtitleDelayRenderer
import com.aussie.tv.data.TraktScrobbler
import com.aussie.tv.data.VideoFit
import com.aussie.tv.data.attempt
import com.aussie.tv.data.bytesLabel
import com.aussie.tv.data.durationLabel
import com.aussie.tv.data.timecodeLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import java.util.Locale
import kotlin.math.ceil

// The chrome colours and widgets live in PlayerChrome.kt, because the
// multiview wall and the YouTube overlay draw the same dock, sheets and spinner.

@OptIn(UnstableApi::class)
internal fun createPlayer(
    context: Context,
    request: PlayRequest,
    muted: Boolean = false,
    hdmiPassthrough: Boolean = false,
    probe: FrameRateProbe? = null,
    subtitlesOn: Boolean = false,
): ExoPlayer {
    // Net.mediaHeaders: default UA, and scraper headers stripped to printable ASCII.
    val headers = Net.mediaHeaders(request.headers)
    // Live IPTV streams can pause 8-12s between bursts; give them a 30s read timeout.
    val timeoutMs = if (request.isLive) 30_000L else 20_000L
    val client = if (request.mediaKey?.startsWith("yt:") == true) {
        com.aussie.tv.data.TubeHttp.playerClient(timeoutMs)
    } else {
        com.aussie.tv.data.Http.client(timeoutMs)
    }
    val http: DataSource.Factory = OkHttpDataSource.Factory(client)
        .setDefaultRequestProperties(headers)
    val dataFactory: DataSource.Factory = if (!request.isLive && !muted) {
        MkvSeekHeadFixDataSource.Factory(http)
    } else {
        http
    }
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
    // media3's own TS defaults expose CEA-608 and CEA-708; a custom list here would
    // replace them and silently drop 708 captions on US IPTV.
    val mediaFactory = DefaultMediaSourceFactory(context)
        .setDataSourceFactory(dataFactory)
        .setLoadErrorHandlingPolicy(loadPolicy)
    // A failed hardware decoder must fall back, not stop the film.
    val avSync = AvSync()
    val renderers = audioSafeRenderers(context, muted = muted, hdmiPassthrough = hdmiPassthrough, avSync = avSync)
        .setEnableDecoderFallback(true)
    // ExoPlayer takes audio focus itself, so two apps never play at once.
    val audioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
        .build()
    // Subtitles are off unless the viewer opted in - or the system captions are on,
    // which is how an accessibility setting reaches the player.
    val captioning = context.getSystemService(Context.CAPTIONING_SERVICE) as? android.view.accessibility.CaptioningManager
    val captionsOn = (subtitlesOn || captioning?.isEnabled == true) && !muted
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
    val metered = cm?.isActiveNetworkMetered == true
    val trackSelector = androidx.media3.exoplayer.trackselection.DefaultTrackSelector(context).apply {
        setParameters(
            buildUponParameters()
                .setPreferredAudioLanguage("en")
                .setPreferredTextLanguage("en")
                .setSelectUndeterminedTextLanguage(true)
                // Forced-translation subs stay selectable; only "default" subs are suppressed.
                .setIgnoredTextSelectionFlags(if (captionsOn) 0 else C.SELECTION_FLAG_DEFAULT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !captionsOn)
                .setAllowVideoMixedMimeTypeAdaptiveness(true)
                .setAllowAudioMixedMimeTypeAdaptiveness(true)
                .setAudioOffloadPreferences(
                    TrackSelectionParameters.AudioOffloadPreferences.Builder()
                        .setAudioOffloadMode(TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED)
                        .setIsSpeedChangeSupportRequired(true)
                        .build()
                )
                .apply {
                    if (metered) setMaxVideoBitrate(6_000_000)
                }
        )
    }
    val baseLoadBuilder = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            if (muted) 5_000 else 90_000,
            if (muted) 15_000 else 120_000,
            500,
            500,
        )
    BufferBudget.apply(
        context,
        baseLoadBuilder,
        if (muted) BufferBudget.TEXTURE_PLAYER_BYTES else BufferBudget.MAIN_PLAYER_BYTES,
        alwaysCap = muted,
    )
    val loadControl = OnDemandLoadControl(
        delegate = baseLoadBuilder.build(),
        onDemand = !request.isLive && !muted,
        onDemandBytes = if (muted) 0L else BufferBudget.onDemandBytes(context),
        minBufferUs = if (muted) 5_000_000L else 90_000_000L,
    )
    val exo = ExoPlayer.Builder(context)
        .setMediaSourceFactory(mediaFactory)
        .setRenderersFactory(renderers)
        .setTrackSelector(trackSelector)
        .setLoadControl(loadControl)
        .setAudioAttributes(audioAttributes, !muted)
        .setHandleAudioBecomingNoisy(true)
        .build()
    probe?.let { exo.setVideoFrameMetadataListener(it) }
    AvSync.attach(exo, avSync)

    val video = MediaItem.Builder()
        .setUri(request.url)
        .apply { mimeHint(request.url)?.let { setMimeType(it) } }
        .build()
    val audioUrl = request.audioUrl
    if (!audioUrl.isNullOrBlank()) {
        val progressive = ProgressiveMediaSource.Factory(dataFactory)
            .setLoadErrorHandlingPolicy(loadPolicy)
        val videoSource = progressive.createMediaSource(video)
        val audioSource = progressive.createMediaSource(MediaItem.fromUri(audioUrl))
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
private fun audioSafeRenderers(
    context: Context,
    muted: Boolean = false,
    hdmiPassthrough: Boolean = false,
    avSync: AvSync,
): DefaultRenderersFactory {
    // Muted monitors (Live preview / Multiview) stay PCM without context capabilities so volume=0 works.
    // Full-screen defaults to safe PCM unless opt-in HDMI surround passthrough is enabled.
    val pcm = AudioCapabilities(
        intArrayOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT),
        if (muted) MIN_PCM_CHANNELS else pcmChannelCount(context),
    )
    return object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(
            context: Context,
            enableFloatOutput: Boolean,
            enableAudioTrackPlaybackParams: Boolean,
        ): AudioSink {
            val builder = if (muted) {
                DefaultAudioSink.Builder().setAudioCapabilities(pcm)
            } else if (hdmiPassthrough) {
                DefaultAudioSink.Builder(context)
            } else {
                // Omit context so AudioCapabilitiesReceiver doesn't overwrite our safe PCM cap with HDMI Dolby caps.
                DefaultAudioSink.Builder().setAudioCapabilities(pcm)
            }
            val sink = builder
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .build()
            return if (muted) sink else AudioDelaySink.wrap(sink, avSync)
        }

        override fun buildTextRenderers(
            context: Context,
            output: TextOutput,
            outputLooper: android.os.Looper,
            extensionRendererMode: Int,
            out: java.util.ArrayList<Renderer>,
        ) {
            if (muted) {
                super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, out)
            } else {
                out.add(SubtitleDelayRenderer.create(output, outputLooper, avSync))
            }
        }
    }.apply {
        // Prefer the vendored dav1d software AV1 renderer over the platform's
        // libgav1 decoder; it claims only video/av1, so H.264/HEVC/VP9 still go
        // to the Shield's hardware MediaCodec paths.
        setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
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

private enum class PlayerPanel { None, Info, Skip, Tracks, Sync, Stats, Sleep, Speed, Chapters, More }
private enum class SkipEdit { MalId, Episode, Intro, Outro }

/** Scrub preview cadence: at most one frame-seeking seek per gap, even while held. */
private const val SCRUB_PREVIEW_GAP_MS = 400L
private enum class TrackTab { Audio, Subtitles }

private data class SpeedOption(val label: String, val value: Float)
private val SPEEDS = listOf(
    SpeedOption("0.5x", 0.5f),
    SpeedOption("0.75x", 0.75f),
    SpeedOption("1x", 1f),
    SpeedOption("1.25x", 1.25f),
    SpeedOption("1.5x", 1.5f),
    SpeedOption("2x", 2f),
    SpeedOption("2.5x", 2.5f),
    SpeedOption("3x", 3f),
)

@SuppressLint("LocalContextGetResourceValueCall")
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
    /** True when alternate stream sources exist for this title so More > Switch source is shown. */
    hasSources: Boolean = false,
) {
    KeepScreenOn()
    val context = LocalContext.current
    val activity = remember(context) {
        generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
            .filterIsInstance<android.app.Activity>()
            .firstOrNull()
    }
    // Keep display refresh mode across live retries and only restore when leaving PlayerScreen.
    DisposableEffect(activity) {
        onDispose { DisplayModePicker.apply(activity, null, enabled = false) }
    }

    var attempt by remember(request) { mutableIntStateOf(0) }
    // Live TV recovery: the channel's own feed first, then its other copies.
    val feeds = remember(request) { listOf(request.url) + request.alternates }
    var feedIndex by remember(request) { mutableIntStateOf(0) }
    var reconnectsOnFeed by remember(request) { mutableIntStateOf(0) }
    var totalReconnects by remember(request) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val currentRequest = rememberUpdatedState(request)
    var reconnectJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    DisposableEffect(request) {
        reconnectJob?.cancel()
        reconnectJob = null
        onDispose {
            reconnectJob?.cancel()
            reconnectJob = null
        }
    }
    val safeFeedIndex = feedIndex.coerceIn(0, (feeds.size - 1).coerceAtLeast(0))
    // The backup-feed toast belongs to the feed switch, not to each reconnect:
    // this flag lives outside key(), which rebuilds PlayerSession on every retry.
    var backupToastFor by remember(request) { mutableStateOf<String?>(null) }
    val current = if (safeFeedIndex == 0) {
        request
    } else {
        val altUrl = feeds[safeFeedIndex]
        val isTs = altUrl.substringBefore('?').endsWith(".ts", ignoreCase = true)
        request.copy(url = altUrl, startPositionMs = if (isTs) 0L else request.startPositionMs)
    }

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
        val expected = request
        if (request.isLive && hadFrame && reconnectsOnFeed < LIVE_RECONNECTS) {
            reconnectJob?.cancel()
            reconnectJob = scope.launch {
                delay(LIVE_RECONNECT_DELAY_MS)
                if (currentRequest.value === expected) {
                    reconnectsOnFeed++
                    totalReconnects++
                    attempt++
                }
            }
            return true
        }
        if (safeFeedIndex + 1 < feeds.size) {
            val nextIndex = safeFeedIndex + 1
            reconnectJob?.cancel()
            reconnectJob = scope.launch {
                delay(LIVE_RECONNECT_DELAY_MS / 3)
                if (currentRequest.value === expected && nextIndex < feeds.size) {
                    totalReconnects++
                    feedIndex = nextIndex
                    reconnectsOnFeed = 0
                }
            }
            return true
        }
        return false
    }

    key(request, attempt, safeFeedIndex) {
        val feedLabel = if (request.isLive && feeds.size > 1) context.getString(R.string.player_feed, safeFeedIndex + 1, feeds.size) else null
        PlayerSession(
            current, prefs, store, playback, nextTitle, onPlayNext, onClose,
            onSources, notice, onNoticeShown, onStreamFailed, focusTick,
            onRetry = { totalReconnects++; attempt++ },
            onLiveStable = { reconnectsOnFeed = 0 },
            onLiveDrop = if (request.isLive || feeds.size > 1) ::onLiveDrop else null,
            feedLabel = feedLabel,
            backupToastPending = feedLabel != null && backupToastFor != feedLabel,
            onBackupToastShown = { backupToastFor = feedLabel },
            onTimeshift = onTimeshift,
            onGoLive = onGoLive,
            onZap = onZap,
            hasSources = hasSources,
            priorReconnects = totalReconnects,
            activity = activity,
        )
    }
}

private const val LIVE_RECONNECTS = 2
private const val LIVE_RECONNECT_DELAY_MS = 1_500L

/** Shorter pauses just resume the live buffer. */
private const val TIMESHIFT_MIN_PAUSE_MS = 60_000L

/** A timeshift this close to the present hands over to live. */
private const val TIMESHIFT_CATCH_UP_MS = 2 * 60_000L

@SuppressLint("LocalContextGetResourceValueCall")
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
    backupToastPending: Boolean = false,
    onBackupToastShown: () -> Unit = {},
    onTimeshift: ((Long) -> Boolean)? = null,
    onGoLive: (() -> Unit)? = null,
    onZap: ((Int) -> Boolean)? = null,
    hasSources: Boolean = false,
    priorReconnects: Int = 0,
    activity: android.app.Activity? = null,
) {
    val context = LocalContext.current
    // Templates are read in composition (lint LocalContextGetResourceValueCall);
    // the callbacks below only format the captured value.
    val speedToastTemplate = stringResource(R.string.player_speed_toast)
    val pictureToastTemplate = stringResource(R.string.player_picture_toast)
    val manualRangesClearedToast = stringResource(R.string.player_manual_ranges_cleared)
    val probe = remember { FrameRateProbe() }
    val trackScopeKey = remember(request) { playback.trackScopeKey(request) }
    val delayScopeKey = remember(request) { playback.delayScopeKey(request) }
    val reclaimedPlayer = remember {
        Monitors.releaseAll()
        com.aussie.tv.data.MediaSessionBridge.takeMinimized(request)?.also {
            runCatching { it.setVideoFrameMetadataListener(probe) }
        }
    }
    val exo = remember {
        reclaimedPlayer ?: runCatching {
            createPlayer(
                context,
                request,
                muted = false,
                hdmiPassthrough = prefs.hdmiPassthrough,
                probe = probe,
                subtitlesOn = prefs.subtitlesByDefault,
            )
        }.getOrNull()
    }
    val ioScope = remember { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    val uiScope = rememberCoroutineScope()
    val progressKey = request.progressKey
    val identity = remember { if (request.transient) null else TraktScrobbler.identityOf(request) }
    val canScrobble = !request.transient && prefs.scrobbleEnabled && (prefs.hasTrakt || prefs.hasSimkl) && identity != null

    var failure by remember { mutableStateOf(if (exo == null) "Playback couldn't start." else null) }
    var failoverTried by remember { mutableStateOf(false) }
    // After the first frame a source switch would cut the film, so failover
    // stays a startup action, as the other players do it.
    var renderedFrame by remember { mutableStateOf(reclaimedPlayer != null) }
    var uiVisible by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(reclaimedPlayer?.isPlaying == true) }
    var buffering by remember { mutableStateOf(reclaimedPlayer?.let { it.playbackState == Player.STATE_BUFFERING } ?: true) }
    var ended by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(reclaimedPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L) }
    var durationMs by remember { mutableLongStateOf(reclaimedPlayer?.duration?.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L) }
    var bufferedMs by remember { mutableLongStateOf(reclaimedPlayer?.bufferedPosition?.coerceAtLeast(0L) ?: 0L) }
    var bandwidthBps by remember { mutableLongStateOf(0L) }
    var droppedCount by remember { mutableLongStateOf(0L) }
    var bytesLoaded by remember { mutableLongStateOf(0L) }
    var reconnects by remember { mutableIntStateOf(priorReconnects) }
    var speed by remember { mutableFloatStateOf(if (request.isLive) 1f else playback.playbackSpeed(trackScopeKey)) }
    var videoFit by remember { mutableStateOf(VideoFit.byId(prefs.videoFit)) }
    var subDelayMs by remember(delayScopeKey) { mutableIntStateOf(playback.subtitleDelayMs(delayScopeKey)) }
    var audDelayMs by remember(delayScopeKey) { mutableIntStateOf(playback.audioDelayMs(delayScopeKey)) }
    var subtitlesDisabled by remember { mutableStateOf(!prefs.subtitlesByDefault) }
    var trackPrefsApplied by remember(trackScopeKey) { mutableStateOf(false) }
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
    // Debounced hold-accelerating seek: avoids HTTP range abort thrashing.
    val scrubSteps = remember { ScrubSteps() }
    var scrubTargetMs by remember { mutableStateOf<Long?>(null) }
    var scrubCommitJob by remember { mutableStateOf<Job?>(null) }
    // Live DVR scrubbing: hold LEFT/RIGHT to walk the catch-up archive from wall clock.
    var liveAnchorMs by remember { mutableLongStateOf(0L) }
    var liveOffsetMs by remember { mutableLongStateOf(0L) }
    var liveScrubJob by remember { mutableStateOf<Job?>(null) }
    // Held Fast-Forward trick play: 2x -> 4x -> 8x while the key is down.
    var trickStep by remember { mutableIntStateOf(0) }
    // True from the moment a seek or trick-play moved us, until playback settles again.
    var openedBySeek by remember { mutableStateOf(false) }
    // A-B repeat marks (session only).
    var abA by remember { mutableStateOf<Long?>(null) }
    var abB by remember { mutableStateOf<Long?>(null) }
    // Chapter points: media3 1.11 rides chapters as `Chapter` metadata on the
    // track formats (MKV and MP4 alike), so they arrive without any text track.
    // Classic MP4 `chap` text tracks still come in as cues below.
    var cueChapters by remember { mutableStateOf(emptyList<Pair<Long, String>>()) }
    var metaChapters by remember { mutableStateOf(emptyList<Pair<Long, String>>()) }
    val chapters = remember(cueChapters, metaChapters) {
        PlayerControls.normalizeChapters(metaChapters + cueChapters)
    }
    var chapterTrackSelected by remember { mutableStateOf(false) }
    // "Load subtitles from URL" dialog.
    var subUrlEdit by remember { mutableStateOf(false) }
    var lastPreviewSeekAt by remember { mutableLongStateOf(0L) }
    // Per-player A/V sync session; a parked mini-player keeps its own values.
    val avSync = remember(exo) { AvSync.of(exo) }
    // Apply saved per-title A/V sync & playback speed on open.
    LaunchedEffect(avSync, trackScopeKey) {
        avSync?.setSubtitleDelayMs(subDelayMs)
        avSync?.setAudioDelayMs(audDelayMs)
        if (!request.isLive && exo != null && kotlin.math.abs(speed - 1f) >= 0.01f) {
            exo.setPlaybackSpeed(speed)
        }
    }
    // After a switch to a backup copy, say so once per feed - same-feed
    // reconnects rebuild this composition but must stay quiet.
    LaunchedEffect(Unit) {
        onBackupToastShown()
        if (feedLabel != null && backupToastPending) toast = context.getString(R.string.player_backup_feed, feedLabel)
    }
    var scrobbleStatus by remember { mutableStateOf(if (canScrobble) "ready" else "off") }
    var scrobbleStarted by remember { mutableStateOf(false) }
    var scrobblePaused by remember { mutableStateOf(false) }
    var scrobbleStopped by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(reclaimedPlayer != null || request.transient) }
    var nextDismissed by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(-1) }
    var interaction by remember { mutableIntStateOf(0) }
    var zapCardVisible by remember { mutableStateOf(false) }
    var zapTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(request.channelId, request.title, zapTick) {
        if (!request.isLive) {
            zapCardVisible = false
            return@LaunchedEffect
        }
        zapCardVisible = true
        delay(3_500)
        zapCardVisible = false
    }
    val sleepEndAt by AppSleepTimer.endAtMs.collectAsState()
    val sleepSelectedMin by AppSleepTimer.selectedMinutes.collectAsState()
    var sleepRemaining by remember { mutableLongStateOf(AppSleepTimer.remainingMs()) }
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
        val next = exo?.let { player ->
            val decHdr = probe.decoderHdr(player.videoFormat)
            runCatching { readPlaybackBadge(player, decHdr) }.getOrNull()
        }?.takeUnless { it.isEmpty }
        if (next != badge) badge = next
    }

    fun applySavedTrackPrefs(next: Tracks) {
        if (trackPrefsApplied || next.groups.isEmpty()) return
        val player = exo ?: return
        val audPref = playback.audioPref(trackScopeKey)
        val subPref = playback.subtitlePref(trackScopeKey)
        if (audPref == null && subPref == null) {
            trackPrefsApplied = true
            subtitlesDisabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
            return
        }
        val builder = player.trackSelectionParameters.buildUpon()
        var changed = false
        if (audPref != null) {
            findSavedTrack(next, C.TRACK_TYPE_AUDIO, audPref)?.let { (group, idx) ->
                builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, idx))
                changed = true
            }
        }
        if (subPref == "off") {
            builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            subtitlesDisabled = true
            changed = true
        } else if (subPref != null) {
            findSavedTrack(next, C.TRACK_TYPE_TEXT, subPref)?.let { (group, idx) ->
                builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, idx))
                subtitlesDisabled = false
                changed = true
            }
        }
        trackPrefsApplied = true
        if (changed) {
            player.trackSelectionParameters = builder.build()
        }
        subtitlesDisabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
    }

    fun applyTracks(next: Tracks) {
        tracks = next
        // Chapter metadata rides on the track formats (MKV & MP4); refresh on
        // every tracks change so a language switch keeps the list intact.
        metaChapters = chaptersFromTracks(next)
        applySavedTrackPrefs(next)
        refreshBadge()
    }

    /** [heartbeat] marks the periodic progress update, which Simkl forbids: only Trakt gets it. */
    fun fireScrobble(state: String, progress: Float, heartbeat: Boolean = false, detached: Boolean = false) {
        val id = identity ?: return
        if (request.transient || !prefs.scrobbleEnabled) return
        // Detached calls outlive the screen (final dispose) so they use a one-shot scope.
        val targetScope = if (detached) CoroutineScope(SupervisorJob() + Dispatchers.IO) else ioScope
        if (prefs.hasTrakt) targetScope.launch {
            // TraktScrobbler.send already wraps TraktSession.call (no double retry).
            attempt { TraktScrobbler.send(prefs, id, state, progress) }
                .onSuccess {
                    if (!detached) kotlinx.coroutines.withContext(Dispatchers.Main) {
                        if (scrobbleStatus != "scrobbling") scrobbleStatus = "scrobbling"
                    }
                }
                .onFailure { error ->
                    val status = if (error is com.aussie.tv.data.TraktExpiredException) "expired" else "error"
                    if (!detached) kotlinx.coroutines.withContext(Dispatchers.Main) { scrobbleStatus = status }
                }
        }
        if (prefs.hasSimkl && !heartbeat) targetScope.launch {
            attempt { com.aussie.tv.data.Simkl.scrobble(prefs, id, state, progress) }
                .onSuccess {
                    if (!detached) kotlinx.coroutines.withContext(Dispatchers.Main) {
                        if (scrobbleStatus != "scrobbling") scrobbleStatus = "scrobbling"
                    }
                }
                .onFailure { error ->
                    val status = if (error is com.aussie.tv.data.SimklExpiredException) "expired" else "error"
                    if (!detached) kotlinx.coroutines.withContext(Dispatchers.Main) { scrobbleStatus = status }
                }
        }
    }

    /** A stream is done: watched locally, no resume state, no Watch Next entry. */
    fun completePlayback(key: String, req: PlayRequest) {
        playback.markWatched(key)
        playback.clearPosition(key)
        playback.clearRemoteFraction(key)
        com.aussie.tv.data.WatchNextPublisher.remove(context, req)
    }

    /** Debounced hold-accelerating seek: previews target and commits once. */
    fun nudgeSeek(direction: Int, repeat: Boolean? = null, immediate: Boolean = false) {
        if (request.isLive) return
        val player = exo ?: return
        val max = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: Long.MAX_VALUE
        if (immediate) {
            scrubCommitJob?.cancel()
            scrubSteps.reset()
            val base = scrubTargetMs ?: player.currentPosition
            val target = (base + direction * prefs.seekStepSec * 1000L).coerceIn(0L, (max - 1L).coerceAtLeast(0L))
            scrubTargetMs = null
            positionMs = target
            player.seekTo(target)
            return
        }
        val step = scrubSteps.nextMs(prefs.seekStepSec, repeat) ?: return
        val base = scrubTargetMs ?: player.currentPosition
        val target = (base + direction * step).coerceIn(0L, (max - 1L).coerceAtLeast(0L))
        scrubTargetMs = target
        positionMs = target
        scrubCommitJob?.cancel()
        scrubCommitJob = uiScope.launch {
            delay(ScrubSteps.COMMIT_DELAY_MS)
            val commitAt = scrubTargetMs ?: return@launch
            scrubTargetMs = null
            scrubSteps.reset()
            exo.seekTo(commitAt)
        }
    }

    /**
     * Live DVR scrubbing on a channel with a catch-up archive. The anchor is
     * wall-clock now; holding LEFT/RIGHT walks back through the ladder and the
     * committed target either opens the archive (timeshift) or, inside the
     * tail, hands back to the live feed.
     */
    fun dvrSeek(direction: Int, repeat: Boolean? = null) {
        val shift = onTimeshift ?: return
        val step = scrubSteps.nextMs(prefs.seekStepSec, repeat) ?: return
        val now = System.currentTimeMillis()
        if (liveAnchorMs == 0L) liveAnchorMs = now
        liveOffsetMs += direction * step
        positionMs = (liveAnchorMs + liveOffsetMs).coerceAtLeast(0L)
        uiVisible = true
        liveScrubJob?.cancel()
        liveScrubJob = uiScope.launch {
            delay(ScrubSteps.COMMIT_DELAY_MS)
            val target = PlayerControls.liveTargetMs(liveAnchorMs, liveOffsetMs, System.currentTimeMillis())
            liveAnchorMs = 0L
            liveOffsetMs = 0L
            scrubSteps.reset()
            if (PlayerControls.liveAtPresent(target, System.currentTimeMillis())) {
                onGoLive?.invoke()
                toast = context.getString(R.string.player_back_to_live)
            } else if (shift(target)) {
                toast = context.getString(R.string.player_catching_up, wallClockLabel(target))
            }
        }
    }

    /** Held Fast-Forward: climb 2x/4x/8x while the key stays down. */
    fun trickPlayForward() {
        val player = exo ?: return
        if (request.isLive) return
        trickStep++
        openedBySeek = true
        uiVisible = true
        val rate = PlayerControls.nextTrickSpeed(trickStep)
        player.setPlaybackSpeed(rate)
        toast = context.getString(R.string.player_fast_forward, speedText(rate))
    }

    /** Key released: restore the viewer's chosen speed. */
    fun endTrickPlay() {
        val player = exo ?: return
        if (trickStep == 0) return
        trickStep = 0
        player.setPlaybackSpeed(if (request.isLive) 1f else speed)
    }

    /** A-B repeat: first press sets A, second sets B, third clears. */
    fun cycleAbRepeat() {
        if (request.isLive) return
        val at = exo?.currentPosition ?: positionMs
        when {
            abA == null -> {
                abA = at
                abB = null
                toast = context.getString(R.string.player_ab_start, timecodeLabel(at / 1000))
            }
            abB == null && abA != null -> {
                val a = abA ?: return
                if (at <= a) {
                    toast = context.getString(R.string.player_ab_end_after_start)
                } else {
                    abB = at
                    toast = context.getString(R.string.player_ab_set, timecodeLabel(a / 1000), timecodeLabel(at / 1000))
                }
            }
            else -> {
                abA = null
                abB = null
                toast = context.getString(R.string.player_ab_off)
            }
        }
    }

    /** Side-load a subtitle file from a URL onto the playing item. */
    fun loadSubtitles(url: String) {
        val player = exo ?: return
        if (request.audioUrl != null) {
            toast = context.getString(R.string.player_not_available_source)
            return
        }
        val uri = android.net.Uri.parse(url.trim())
        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme != "http" && scheme != "https") {
            toast = context.getString(R.string.player_sub_url_hint)
            return
        }
        val config = MediaItem.SubtitleConfiguration.Builder(uri)
            .setMimeType(subtitleMime(url.trim()))
            .setLabel("External")
            .build()
        val item = (player.currentMediaItem ?: MediaItem.fromUri(request.url))
            .buildUpon()
            .setSubtitleConfigurations(listOf(config))
            .build()
        val at = player.currentPosition
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()
        player.setMediaItem(item, at)
        player.prepare()
        player.playWhenReady = true
        subtitlesDisabled = false
        toast = context.getString(R.string.player_subtitles_loaded)
    }

    fun saveManual(type: String, value: String) {
        val numbers = value.split(',', ':', ' ', '-').mapNotNull { it.trim().toDoubleOrNull() }
        if (numbers.size < 2 || numbers[1] <= numbers[0]) {
            toast = context.getString(R.string.player_enter_start_end)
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
        val format = group.getTrackFormat(index)
        val params = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
        if (group.type == C.TRACK_TYPE_TEXT) {
            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            subtitlesDisabled = false
            playback.saveSubtitlePref(trackScopeKey, encodeTrackPref(format))
        } else if (group.type == C.TRACK_TYPE_AUDIO) {
            playback.saveAudioPref(trackScopeKey, encodeTrackPref(format))
        }
        player.trackSelectionParameters = params.build()
        applyTracks(player.currentTracks)
        toast = context.getString(R.string.player_track_changed)
    }

    fun setSubtitlesOff(off: Boolean) {
        val player = exo ?: return
        val builder = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, off)
        if (off) {
            builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
            playback.saveSubtitlePref(trackScopeKey, "off")
        } else {
            playback.saveSubtitlePref(trackScopeKey, "")
        }
        player.trackSelectionParameters = builder.build()
        subtitlesDisabled = off
        applyTracks(player.currentTracks)
        toast = context.getString(if (off) R.string.player_subtitles_off else R.string.player_subtitles_on)
    }

    fun setSleep(minutes: Int) {
        AppSleepTimer.setMinutes(minutes)
        sleepRemaining = AppSleepTimer.remainingMs()
        toast = if (minutes <= 0) context.getString(R.string.player_sleep_off) else context.getString(R.string.player_sleep_set, minutes)
    }

    fun adjustSubtitleDelay(deltaMs: Int) {
        val sync = avSync ?: return
        val next = if (deltaMs == 0) 0 else (subDelayMs + deltaMs).coerceIn(-SubtitleDelayRenderer.MAX_MS, SubtitleDelayRenderer.MAX_MS)
        subDelayMs = next
        sync.setSubtitleDelayMs(next)
        playback.saveSubtitleDelayMs(delayScopeKey, next)
        toast = if (next == 0) context.getString(R.string.player_sub_sync_reset) else context.getString(R.string.player_sub_sync_value, formatOffsetMs(next))
    }

    fun adjustAudioDelay(deltaMs: Int) {
        val sync = avSync ?: return
        val next = if (deltaMs == 0) 0 else (audDelayMs + deltaMs).coerceIn(-AudioDelaySink.MAX_MS, AudioDelaySink.MAX_MS)
        audDelayMs = next
        sync.setAudioDelayMs(next)
        playback.saveAudioDelayMs(delayScopeKey, next)
        toast = if (next == 0) context.getString(R.string.player_audio_sync_reset) else context.getString(R.string.player_audio_sync_value, formatOffsetMs(next))
    }

    fun openExternalPlayer() {
        val act = activity ?: run { toast = context.getString(R.string.player_no_external); return }
        val pos = exo?.currentPosition?.coerceAtLeast(0L) ?: positionMs
        exo?.pause()
        val launched = ExternalPlayerBridge.open(
            activity = act,
            request = request,
            positionMs = if (request.isLive) 0L else pos,
            packageName = prefs.externalPlayerPkg.ifBlank { null },
        ) { req, outcome ->
            if (!req.isLive && !req.transient) {
                // External players report unreliable numbers, so the locally known
                // duration wins when we have it, and a position past the end (a bogus
                // extra or a different file) is dropped rather than persisted.
                val dur = durationMs.takeIf { it > 0L }
                    ?: outcome.durationMs?.takeIf { it > 0L }
                    ?: 0L
                val endPos = outcome.positionMs
                    ?.takeIf { it > 0L && (dur <= 0L || it <= dur + dur / 10) }
                    ?.let { if (dur > 0L) it.coerceAtMost(dur) else it }
                if (outcome.completed || (endPos != null && dur > 0L && endPos >= (dur * 0.90f).toLong())) {
                    completePlayback(req.progressKey, req)
                    fireScrobble("stop", 100f, detached = true)
                } else if (endPos != null && endPos > 5_000L && dur > 0L) {
                    playback.savePosition(req.progressKey, endPos, dur)
                    com.aussie.tv.data.WatchNextPublisher.publishProgress(context, req, endPos, dur, prefs.watchNext, force = true)
                    fireScrobble("pause", endPos * 100f / dur, detached = true)
                }
            }
        }
        if (launched) {
            onClose()
        } else {
            toast = context.getString(R.string.player_no_external_app)
        }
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
    val latestScrobbleStopped = rememberUpdatedState(scrobbleStopped)
    val latestCompletedMarked = rememberUpdatedState(completedMarked)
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
                    toast = if (renderedFrame) context.getString(R.string.player_reconnecting) else context.getString(R.string.player_trying_backup)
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
                    if (!request.isLive && !request.transient && at > 0 && durationMs > 0) {
                        playback.savePosition(progressKey, at, durationMs)
                    }
                    onStreamFailed(expired)
                }
            }

            override fun onRenderedFirstFrame() {
                renderedFrame = true
                refreshBadge()
            }

            override fun onTracksChanged(tracks: Tracks) {
                // Only a selected chapter track feeds the cue path below; subtitle
                // cues carry ordinary dialogue and must not become chapters.
                chapterTrackSelected = tracks.groups.any { group ->
                    group.type == C.TRACK_TYPE_TEXT && (0 until group.length).any { i ->
                        group.isTrackSelected(i) &&
                            group.getTrackFormat(i).sampleMimeType == "application/x-mp4-chapter"
                    }
                }
                applyTracks(tracks)
            }

            // Classic MP4 `chap` text tracks deliver their points as timed-text
            // cues. Media3 moved cue timing to the group: one wall time per delivery.
            override fun onCues(cueGroup: CueGroup) {
                if (!chapterTrackSelected) return
                val parsed = cueGroup.cues.mapNotNull { cue ->
                    val title = cue.text?.toString()?.trim().orEmpty()
                    if (title.isNotBlank() && cueGroup.presentationTimeUs >= 0L) {
                        (cueGroup.presentationTimeUs / 1000L) to title
                    } else {
                        null
                    }
                }
                cueChapters = PlayerControls.normalizeChapters(parsed)
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                refreshBadge()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                com.aussie.tv.data.MediaSessionBridge.refreshState()
                // Only scrobble genuine user pause/resume; never spam "start" on network rebuffer recovery (M27).
                val intendedPlaying = exo?.playWhenReady == true
                if (scrobbleStarted && !scrobbleStopped) {
                    if (!isPlaying && !intendedPlaying && !scrobblePaused) {
                        scrobblePaused = true
                        fireScrobble("pause", progressNow())
                    } else if (isPlaying && scrobblePaused) {
                        scrobblePaused = false
                        fireScrobble("start", progressNow())
                    }
                }
            }

            // Live pause: a channel with an archive resumes from the moment it
            // was paused instead of jumping to the present.
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!request.isLive) return
                if (!playWhenReady) {
                    livePausedAt = System.currentTimeMillis()
                    if (onTimeshift != null) toast = context.getString(R.string.player_paused_resume)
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
                    if (!request.transient) {
                        completedMarked = true
                        completePlayback(progressKey, request)
                        if (scrobbleStarted && !scrobbleStopped) {
                            scrobbleStopped = true
                            fireScrobble("stop", 100f)
                        }
                    }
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
            scrubCommitJob?.cancel()
            liveScrubJob?.cancel()
            val parked = com.aussie.tv.data.MediaSessionBridge.isParked(exo)
            val at = exo?.currentPosition ?: positionMs
            val total = exo?.duration?.takeIf { it != C.TIME_UNSET && it > 0 } ?: latestDurationMs.value
            if (!parked && !request.isLive && !request.transient) {
                if (!latestCompletedMarked.value && at > 0 && total > 0 && at < total - 5_000L) {
                    playback.savePosition(progressKey, at, total)
                    playback.clearRemoteFraction(progressKey)
                    com.aussie.tv.data.WatchNextPublisher.publishProgress(context, request, at, total, prefs.watchNext, force = true)
                }
                if (latestScrobbleStarted.value && !latestScrobbleStopped.value) {
                    val progress = if (total > 0) (at * 100f / total) else 0f
                    fireScrobble(if (progress >= 80f) "stop" else "pause", progress, detached = true)
                }
            }
            exo?.removeListener(listener)
            exo?.removeAnalyticsListener(analytics)
            latestPlayerView.value?.player = null
            if (!parked) {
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
        var fpsMatched = false
        refreshBadge()
        while (true) {
            exo?.let { player ->
                val curPos = player.currentPosition
                val curBuf = player.bufferedPosition
                val total = player.duration
                val curDur = if (total != C.TIME_UNSET && total > 0) total else durationMs
                // Keep playing/buffering synced (e.g. after reclaiming a minimized player).
                if (playing != player.isPlaying) playing = player.isPlaying
                val isBuf = player.playbackState == Player.STATE_BUFFERING
                if (buffering != isBuf) buffering = isBuf

                // Apply frame-rate match once PTS probe settles (handles live TS with frameRate == -1).
                if (!fpsMatched && prefs.matchFrameRate) {
                    val measured = probe.fps.takeIf { it > 0.0 }
                        ?: player.videoFormat?.frameRate?.takeIf { it > 0f }?.toDouble()
                    if (measured != null) {
                        fpsMatched = true
                        val vf = player.videoFormat
                        DisplayModePicker.apply(
                            activity = activity,
                            fps = measured,
                            width = vf?.width ?: 0,
                            height = vf?.height ?: 0,
                            enabled = prefs.matchFrameRate,
                            only5060 = prefs.matchFrameRateOnly5060,
                        )
                    }
                }

                // Only write Compose snapshot states while HUD/panels are open (or near Up Next)
                // so full-screen playback doesn't recompose 4x/sec. Never overwrite active scrub preview.
                if (scrubTargetMs == null) {
                    if (uiVisible || panel == PlayerPanel.Info || panel == PlayerPanel.Stats || (nextTitle != null && curDur > 0L && curPos >= curDur - 25_000L)) {
                        if (positionMs != curPos) positionMs = curPos
                        if (curBuf > 0 && bufferedMs != curBuf) bufferedMs = curBuf
                        if (durationMs != curDur) durationMs = curDur
                    } else if (curDur != durationMs) {
                        durationMs = curDur
                    }
                } else {
                    // Scrub preview: show the actual frame while the viewer moves
                    // along the line. Throttled so a slow HTTP source never sees
                    // range-request thrash; the debounced commit still lands after.
                    val previewAt = scrubTargetMs
                    if (previewAt != null && System.currentTimeMillis() - lastPreviewSeekAt >= SCRUB_PREVIEW_GAP_MS) {
                        lastPreviewSeekAt = System.currentTimeMillis()
                        player.seekTo(previewAt)
                    }
                }

                // A-B repeat: loop back to A the moment playback passes B.
                PlayerControls.abLoopJumpMs(abA, abB, curPos)?.let { player.seekTo(it) }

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
                        if (!request.isLive && !request.transient && !completedMarked && curPos > 0 && curDur > 0 && curPos < curDur - 2_000L) {
                            playback.savePosition(progressKey, curPos, curDur)
                            playback.clearRemoteFraction(progressKey)
                            com.aussie.tv.data.WatchNextPublisher.publishProgress(context, request, curPos, curDur, prefs.watchNext)
                        }
                    }
                    // Auto-complete once near the end, from live curPos/curDur rather than the throttled positionMs.
                    if (!request.isLive && !request.transient && !completedMarked && curDur > 0 && curPos >= (curDur * 0.92f).toLong()) {
                        completedMarked = true
                        completePlayback(progressKey, request)
                    }
                    // Use live curPos (not frozen positionMs) so scrobbling starts even if initial buffer > 4.5s.
                    if (canScrobble && !scrobbleStarted && curPos > 500L) {
                        scrobbleStarted = true
                        scrobblePaused = false
                        scrobbleStatus = "scrobbling"
                        fireScrobble("start", if (curDur > 0L) curPos * 100f / curDur else 0f)
                    }
                    if (scrobbleStarted && !scrobbleStopped && scrobbleTicks >= 240) {
                        scrobbleTicks = 0
                        fireScrobble("pause", if (curDur > 0L) curPos * 100f / curDur else 0f, heartbeat = true)
                    }
                } else {
                    liveStableTicks = 0
                }
            }

            // App-wide sleep timer: closes player so TV standby engages and live connections release.
            if (AppSleepTimer.isExpired()) {
                AppSleepTimer.clear()
                sleepRemaining = 0L
                exo?.pause()
                toast = context.getString(R.string.player_sleep_ended)
                onClose()
                break
            } else {
                val left = AppSleepTimer.remainingMs()
                if (left != sleepRemaining) sleepRemaining = left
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
                    toast = context.getString(R.string.player_skipped_label, current.label.lowercase(Locale.US).removePrefix("skip "))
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

            // Auto stall watchdog: recover when playback stops advancing (never misfire while user paused).
            val posNow = exo?.currentPosition ?: positionMs
            val intendedPlaying = exo?.playWhenReady == true
            if (posNow != lastAdvancePos || !intendedPlaying) {
                if (posNow != lastAdvancePos) {
                    lastAdvancePos = posNow
                    lastAdvanceAt = System.currentTimeMillis()
                    stallRecovery = false
                } else {
                    lastAdvanceAt = System.currentTimeMillis()
                }
            }
            val stalledFor = System.currentTimeMillis() - lastAdvanceAt
            val keyPrefix = request.mediaKey.orEmpty()
            val canFailover = keyPrefix.startsWith("yt:") ||
                keyPrefix.startsWith("imdb:") ||
                keyPrefix.startsWith("tmdb:") ||
                keyPrefix.startsWith("xv:")
            if (!stallRecovery && failure == null && intendedPlaying) {
                if (request.isLive) {
                    // A live stream can buffer forever with no onPlayerError (half-open socket / dead upstream).
                    if (buffering && stalledFor > 25_000) {
                        stallRecovery = true
                        lastAdvanceAt = System.currentTimeMillis()
                        val drop = onLiveDrop
                        if (drop != null && drop(renderedFrame)) {
                            toast = if (renderedFrame) context.getString(R.string.player_reconnecting) else context.getString(R.string.player_trying_backup)
                        } else {
                            failure = context.getString(R.string.player_buffering_next)
                            reconnects++
                        }
                    }
                } else if (canFailover) {
                    if (playing && stalledFor > 15_000) {
                        // Latch like the live branch: one recovery attempt per wedge,
                        // released when the position advances again.
                        stallRecovery = true
                        lastAdvanceAt = System.currentTimeMillis()
                        if (!request.transient && posNow > 0 && durationMs > 0) playback.savePosition(progressKey, posNow, durationMs)
                        toast = context.getString(R.string.player_stalled_next)
                        onStreamFailed(false)
                    } else if (buffering && stalledFor > 25_000) {
                        stallRecovery = true
                        lastAdvanceAt = System.currentTimeMillis()
                        if (!request.transient && posNow > 0 && durationMs > 0) playback.savePosition(progressKey, posNow, durationMs)
                        toast = context.getString(R.string.player_buffering_next)
                        onStreamFailed(false)
                    }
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
        if (resumed || durationMs <= 0 || exo == null || request.isLive || request.transient) return@LaunchedEffect
        resumed = true
        val localSaved = playback.position(progressKey)
        val remoteFrac = if (localSaved <= 0L) playback.remoteFraction(progressKey) else 0f
        val saved = if (localSaved > 0L) localSaved else (durationMs * remoteFrac).toLong()
        if (prefs.resumeEnabled && saved > 5_000L && saved < durationMs - 10_000L) {
            exo.seekTo(saved)
            toast = context.getString(R.string.player_resuming_from, timecodeLabel(saved / 1000))
        }
    }

    LaunchedEffect(request, durationMs, fetchTick) {
        if (durationMs <= 0 || request.isLive || request.transient) return@LaunchedEffect
        if (request.mediaType == "video") return@LaunchedEffect
        val manual = playback.manualSegments(progressKey)
        if (manual.isNotEmpty()) {
            segments = manual
            return@LaunchedEffect
        }

        var found = request.segments.ifEmpty { playback.fetchedSegments(progressKey) }
        // Skip lookups are opt-in (decisions.md): one toggle gates every provider.
        // Manual ranges above stay the viewer's own entries and need no toggle.
        if (found.isEmpty() && prefs.aniskipEnabled) {
            // 1. PublicMetaDB community skips (a key the viewer supplied).
            if (request.tmdbId != null && prefs.publicMetaDbKey.isNotBlank()) {
                found = attempt {
                    com.aussie.tv.data.Integrations.skips(prefs, request.tmdbId, request.season != null, request.season, request.episode)
                }.getOrDefault(emptyList())
            }
            // 2. Keyless IntroDB for TV episodes.
            if (found.isEmpty() && request.season != null && request.episode != null) {
                found = attempt {
                    IntroDb.fetch(prefs, request.imdbId, request.tmdbId, request.season, request.episode)
                }.getOrDefault(emptyList())
            }
            // 3. AniSkip (anime / explicit MAL id only).
            if (found.isEmpty()) {
                var mal = request.malId ?: playback.malId(progressKey)
                val isAnime = request.mediaType.equals("anime", true) ||
                    request.subtitle.contains("anime", ignoreCase = true)
                if (mal == null && isAnime) mal = AniSkip.resolveMalId(request.title)
                if (mal != null) {
                    playback.saveMalId(progressKey, mal)
                    val episode = request.episode ?: playback.episode(progressKey) ?: 1
                    playback.saveEpisode(progressKey, episode)
                    found = AniSkip.fetch(mal, episode, durationMs / 1000.0)
                }
            }
        }
        if (found.isNotEmpty()) playback.saveFetchedSegments(progressKey, found)
        segments = found
    }

    LaunchedEffect(panel) {
        if (panel == PlayerPanel.Tracks) {
            tracks = exo?.currentTracks
            subtitlesDisabled = exo?.trackSelectionParameters?.disabledTrackTypes?.contains(C.TRACK_TYPE_TEXT) == true
        }
    }

    LaunchedEffect(uiVisible, panel, interaction) {
        if (uiVisible && panel == PlayerPanel.None && failure == null && scrubTargetMs == null) {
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

    LaunchedEffect(tracks, prefs.matchFrameRate, prefs.matchFrameRateOnly5060) {
        val measured = probe.fps.takeIf { it > 0.0 }
            ?: exo?.videoFormat?.frameRate?.takeIf { it > 0f }?.toDouble()
            ?: return@LaunchedEffect
        val vf = exo?.videoFormat
        DisplayModePicker.apply(
            activity = activity,
            fps = measured,
            width = vf?.width ?: 0,
            height = vf?.height ?: 0,
            enabled = prefs.matchFrameRate,
            only5060 = prefs.matchFrameRateOnly5060,
        )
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
        (ended || (durationMs > 0 && durationMs - positionMs <= 20_000L))
    LaunchedEffect(showNext, countdown, prefs.autoplayNext) {
        if (!showNext || !prefs.autoplayNext) {
            countdown = -1
            return@LaunchedEffect
        }
        if (countdown < 0) countdown = prefs.autoplayCountdownSec.coerceIn(3, 20)
        if (countdown == 0) {
            onPlayNext()
            // Close the card either way: with a resolved next episode the whole
            // screen changes request; without one, the card would sit at 0.
            nextDismissed = true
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
            .background(PlayerInk)
            .onPreviewKeyEvent { event ->
                if (event.key == Key.Back || event.key == Key.Escape) {
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when {
                        edit != null -> { edit = null; true }
                        panel != PlayerPanel.None -> { panel = PlayerPanel.None; true }
                        else -> false
                    }
                } else if (event.type == KeyEventType.KeyUp) {
                    // Releasing a held media key ends trick play and restores the chosen speed.
                    when (event.key) {
                        Key.MediaFastForward, Key.MediaRewind -> {
                            endTrickPlay()
                            true
                        }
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
                            interaction++; uiVisible = true
                            if (request.isLive) dvrSeek(-1, repeat = event.nativeKeyEvent.repeatCount > 0)
                            else nudgeSeek(-1, repeat = event.nativeKeyEvent.repeatCount > 0)
                            return@onPreviewKeyEvent true
                        }
                        Key.MediaFastForward -> {
                            interaction++
                            if (request.isLive) {
                                openedBySeek = false
                                dvrSeek(1, repeat = event.nativeKeyEvent.repeatCount > 0)
                            } else {
                                // Hold to climb 2x -> 4x -> 8x; release restores speed.
                                trickPlayForward()
                            }
                            return@onPreviewKeyEvent true
                        }
                        else -> Unit
                    }
                    val controlsOpen = uiVisible
                    interaction++
                    // When a SkipCard prompt is visible over the clean picture, OK skips immediately.
                    if (!controlsOpen && skipVisible && skip != null &&
                        (event.key == Key.DirectionCenter || event.key == Key.Enter)
                    ) {
                        exo?.seekTo(skip.endMs)
                        handled.value = handled.value + skip.key
                        activeSkip = null
                        skipVisible = false
                        toast = context.getString(R.string.player_skipped_label, skip.label.lowercase(Locale.US).removePrefix("skip "))
                        return@onPreviewKeyEvent true
                    }
                    uiVisible = true
                    if (controlsOpen) {
                        false
                    } else {
                        when (event.key) {
                            // With nothing on screen, OK only brings the controls up.
                            Key.DirectionCenter, Key.Enter, Key.Spacebar -> true
                            // Live: the arrows change station, the way CH+ and CH- do on
                            // a remote that has them. Past either end of the list the
                            // press is still used, so focus never leaves the picture.
                            Key.DirectionUp -> {
                                if (request.isLive) {
                                    if (onZap?.invoke(1) == true) zapTick++
                                }
                                true
                            }
                            // Films and shows have no station to change: Down opens the info sheet.
                            Key.DirectionDown -> {
                                if (request.isLive) {
                                    if (onZap?.invoke(-1) == true) zapTick++
                                } else {
                                    panel = PlayerPanel.Info
                                }
                                true
                            }
                            Key.Menu -> {
                                panel = PlayerPanel.Info
                                true
                            }
                            Key.DirectionLeft -> {
                                if (request.isLive) {
                                    // DVR: walk the catch-up archive backwards.
                                    dvrSeek(-1, repeat = event.nativeKeyEvent.repeatCount > 0)
                                } else {
                                    openedBySeek = true
                                    nudgeSeek(-1, repeat = event.nativeKeyEvent.repeatCount > 0)
                                }
                                true
                            }
                            Key.DirectionRight -> {
                                if (request.isLive) {
                                    dvrSeek(1, repeat = event.nativeKeyEvent.repeatCount > 0)
                                } else {
                                    openedBySeek = true
                                    nudgeSeek(1, repeat = event.nativeKeyEvent.repeatCount > 0)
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

        val viewResizeMode = videoFitResizeMode(videoFit)
        val viewScale = videoFitScale(videoFit)
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    isFocusable = false
                    // A film is not a reason for the TV to sleep.
                    keepScreenOn = true
                    player = exo
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    this.resizeMode = viewResizeMode
                }.also { playerView = it }
            },
            update = { view -> view.resizeMode = viewResizeMode },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = viewScale
                    scaleY = viewScale
                },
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
                if (size.maxDimension <= 0f) return@Canvas
                drawRect(
                    Brush.radialGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)),
                        center = Offset(size.width / 2f, size.height / 2f),
                        radius = (size.maxDimension * 0.72f).coerceAtLeast(1f),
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
                GlyphIcon(Glyph.Play, 40.dp, PlayerPaper)
            }
        }

        // Live sports: the scorebug sits top right while the controls are away,
        // and rotates through the current match, same-league games, and all other live major sports.
        val activeChannelId = request.channelId ?: request.timeshiftOf
        val primaryBug = if (prefs.scorebug) {
            activeChannelId?.let { LocalLiveBugs.current[it] }
        } else {
            null
        }
        val activeLeagueKey = remember(activeChannelId, primaryBug, request.title) {
            primaryBug?.leagueKey
                ?: com.aussie.tv.data.SportsEngine.leagueForText(request.title)?.key
        }
        val onSportsChannel = remember(activeChannelId, primaryBug, activeLeagueKey, request.title) {
            primaryBug != null || activeLeagueKey != null ||
                (activeChannelId != null && com.aussie.tv.data.SportsEngine.isSportsChannel(
                    com.aussie.tv.data.Channel(
                        id = activeChannelId,
                        name = request.title,
                        url = request.url,
                        logo = null,
                        group = "",
                    ),
                ))
        }
        val relatedBugs = if (prefs.scorebug && onSportsChannel) {
            relatedLiveBugs(primaryBug, activeLeagueKey, LocalLiveSportCards.current)
        } else {
            emptyList()
        }
        val bugAlpha by animateFloatAsState(
            if (relatedBugs.isNotEmpty() && !uiVisible && panel == PlayerPanel.None && failure == null && !buffering) 1f else 0f,
            tween(400),
            label = "scorebug",
        )
        if (relatedBugs.isNotEmpty()) {
            RotatingScorebug(
                cards = relatedBugs,
                size = BugSize.Large,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = Overlay.edgeV, end = Overlay.edgeH)
                    // See-through, so the play behind the bug still reads.
                    .graphicsLayer { alpha = bugAlpha * 0.78f },
                flat = true,
            )
        }

        // Zap info card: brief channel & programme banner when tuning or zapping live TV.
        val zapAlpha by animateFloatAsState(
            if (request.isLive && zapCardVisible && !uiVisible && panel == PlayerPanel.None && failure == null) 1f else 0f,
            tween(260),
            label = "zapCard",
        )
        if (zapAlpha > 0.01f) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = Overlay.edgeH, bottom = Overlay.edgeV)
                    .graphicsLayer { alpha = zapAlpha }
                    .clip(RoundedCornerShape(Radii.md))
                    .background(PlayerInk.copy(alpha = 0.84f))
                    .border(1.dp, PlayerPaper.copy(alpha = 0.16f), RoundedCornerShape(Radii.md))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(modifier = Modifier.widthIn(max = 520.dp)) {
                    Txt(stringResource(R.string.player_live), labelCaps(10.sp, PlayerPaperDim, 2.0.sp), maxLines = 1)
                    Spacer(Modifier.height(2.dp))
                    Txt(request.title, display(24.sp, PlayerPaper, 0.4.sp), maxLines = 1)
                    val prog = request.subtitle.trim()
                    if (prog.isNotEmpty() && !prog.equals(request.title, ignoreCase = true)) {
                        Spacer(Modifier.height(2.dp))
                        Txt(prog, body(15.sp, PlayerPaperDim), maxLines = 1)
                    }
                }
                if (onZap != null) {
                    Txt(stringResource(R.string.player_channel_hint), labelCaps(10.sp, PlayerPaperDim, 1.4.sp), maxLines = 1)
                }
            }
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
                    display(44.sp, PlayerPaper).copy(shadow = Shadow(Color.Black, Offset(2f, 3f), 12f)),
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
                    Chip(tag, PlayerPaper)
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
                    cond(13.sp, PlayerPaperDim, 1.6.sp),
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
                Txt(stringResource(R.string.player_playback_stopped), display(30.sp, PlayerPaper), maxLines = 1)
                Spacer(Modifier.height(Space.xs))
                Txt(message.take(220), body(21.sp, PlayerPaperDim), maxLines = 4)
                Spacer(Modifier.height(Overlay.pad))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    ChromeButton(
                        stringResource(R.string.action_try_again),
                        glyph = Glyph.Refresh,
                        modifier = Modifier.focusRequester(errorFocus),
                        onClick = onRetry,
                    )
                    if (request.fallbackUrl != null) {
                        ChromeButton(
                            stringResource(R.string.player_watch_youtube),
                            glyph = Glyph.Broadcast,
                            onClick = { AppsRepository.openYouTube(context, request.fallbackUrl) },
                        )
                    }
                    ChromeButton(stringResource(R.string.player_close), glyph = Glyph.Close, onClick = onClose)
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
                    positionMs = scrubTargetMs ?: positionMs,
                    durationMs = durationMs,
                    bufferedMs = bufferedMs,
                    segments = segments,
                    chapters = chapters,
                    isLive = request.isLive,
                    artUrl = request.artUrl,
                    focusRequester = timelineFocus,
                    onSeekBy = { dir, isRepeat -> nudgeSeek(dir, repeat = isRepeat) },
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
                            scrubCommitJob?.cancel()
                            scrubTargetMs = null
                            exo?.seekTo(0)
                            exo?.playWhenReady = true
                        }

                        PlayerIconButton(
                            Glyph.Back,
                            "Back ${prefs.seekStepSec} seconds",
                            modifier = dockModifier(1, dockFocus) { dockIndex = it },
                        ) { nudgeSeek(-1, immediate = true) }
                    }

                    PlayerIconButton(
                        glyph = if (playing) Glyph.Pause else Glyph.Play,
                        label = stringResource(if (playing) R.string.player_pause else R.string.player_play),
                        size = Overlay.row,
                        modifier = dockModifier(2, dockFocus) { dockIndex = it },
                    ) { exo?.let { it.playWhenReady = !it.playWhenReady } }

                    if (!request.isLive) {
                        PlayerIconButton(
                            Glyph.Arrow,
                            "Forward ${prefs.seekStepSec} seconds",
                            modifier = dockModifier(3, dockFocus) { dockIndex = it },
                        ) { nudgeSeek(1, immediate = true) }
                    }

                    if (nextTitle != null) {
                        PlayerIconButton(
                            Glyph.ChevronRight,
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
                            com.aussie.tv.data.MediaSessionBridge.parkMinimized(player, request) { req, pos, dur, didEnd ->
                                if (!req.isLive && !req.transient) {
                                    if (didEnd || (dur > 0L && pos >= (dur * 0.92f).toLong())) {
                                        completePlayback(req.progressKey, req)
                                        if (scrobbleStarted && !scrobbleStopped) {
                                            fireScrobble("stop", 100f, detached = true)
                                        }
                                    } else if (pos > 0L && dur > 0L && pos < dur - 5_000L) {
                                        playback.savePosition(req.progressKey, pos, dur)
                                        com.aussie.tv.data.WatchNextPublisher.publishProgress(context, req, pos, dur, prefs.watchNext, force = true)
                                        if (scrobbleStarted && !scrobbleStopped) {
                                            fireScrobble("pause", pos * 100f / dur, detached = true)
                                        }
                                    }
                                }
                            }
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
                }
            }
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
                Txt(message, body(17.sp, PlayerPaper), maxLines = 1)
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
                        request, scrobbleStatus, segments, positionMs, durationMs, prefs, speed,
                    )
                    PlayerPanel.Tracks -> TracksPanel(
                        tracks = tracks,
                        subtitlesDisabled = subtitlesDisabled,
                        tab = trackTab,
                        firstFocus = firstRow,
                        onTab = { trackTab = it },
                        onSelect = ::selectTrack,
                        onSubtitlesOff = ::setSubtitlesOff,
                        onLoadSubUrl = { subUrlEdit = true },
                    )
                    PlayerPanel.Sync -> SyncPanel(
                        subDelayMs = subDelayMs,
                        audDelayMs = audDelayMs,
                        firstFocus = firstRow,
                        onSubDelta = ::adjustSubtitleDelay,
                        onAudDelta = ::adjustAudioDelay,
                    )
                    PlayerPanel.Sleep -> SleepPanel(
                        remaining = sleepRemaining,
                        endAt = sleepEndAt,
                        selectedMinutes = sleepSelectedMin,
                        firstFocus = firstRow,
                        onSet = { setSleep(it); panel = PlayerPanel.None },
                    )
                    PlayerPanel.Speed -> SpeedPanel(
                        speed = speed,
                        firstFocus = firstRow,
                        onSet = { chosen ->
                            speed = chosen
                            exo?.setPlaybackSpeed(chosen)
                            if (!request.isLive) playback.savePlaybackSpeed(trackScopeKey, chosen)
                            toast = speedToastTemplate.format(speedText(chosen))
                            panel = PlayerPanel.None
                        },
                    )
                    PlayerPanel.More -> MorePanel(
                        request = request,
                        prefs = prefs,
                        speed = speed,
                        videoFit = videoFit,
                        subDelayMs = subDelayMs,
                        audDelayMs = audDelayMs,
                        sleepActive = sleepEndAt > 0L,
                        nextTitle = nextTitle,
                        hasSources = hasSources,
                        chapters = chapters,
                        abA = abA,
                        abB = abB,
                        onOpenTracks = { panel = PlayerPanel.Tracks },
                        onOpenSync = { panel = PlayerPanel.Sync },
                        onOpenSpeed = { panel = PlayerPanel.Speed },
                        onOpenSleep = { panel = PlayerPanel.Sleep },
                        onOpenStats = { panel = PlayerPanel.Stats },
                        onOpenInfo = { panel = PlayerPanel.Info },
                        onOpenSkip = { panel = PlayerPanel.Skip },
                        onOpenChapters = { panel = PlayerPanel.Chapters },
                        onCycleAb = ::cycleAbRepeat,
                        onOpenSources = { panel = PlayerPanel.None; onSources() },
                        onOpenExternal = { panel = PlayerPanel.None; openExternalPlayer() },
                        onCycleAspect = {
                            val next = videoFit.next()
                            videoFit = next
                            store.update { it.copy(videoFit = next.id) }
                            toast = pictureToastTemplate.format(next.label)
                        },
                        onRestart = { exo?.seekTo(0); exo?.playWhenReady = true; panel = PlayerPanel.None },
                        onNext = { panel = PlayerPanel.None; onPlayNext() },
                        firstFocus = firstRow,
                    )

                    PlayerPanel.Chapters -> ChaptersPanel(
                        chapters = chapters,
                        positionMs = positionMs,
                        firstFocus = firstRow,
                        onJump = { at ->
                            scrubCommitJob?.cancel()
                            scrubTargetMs = null
                            exo?.seekTo(at)
                            panel = PlayerPanel.None
                        },
                    )
                    PlayerPanel.Stats -> StatsPanel(
                        exo, probe, positionMs, bufferedMs, speed, videoFit,
                        bandwidthBps, droppedCount, bytesLoaded, reconnects,
                    )
                    PlayerPanel.Skip -> SkipToolsPanel(
                        request, playback, progressKey, firstRow,
                        onEdit = { edit = it },
                        onClear = {
                            playback.saveManualSegments(progressKey, emptyList())
                            segments = emptyList()
                            fetchTick++
                            toast = manualRangesClearedToast
                        },
                    )
                    else -> Unit
                }
            }
        }

        edit?.let { kind ->
            val title = when (kind) {
                SkipEdit.MalId -> stringResource(R.string.player_edit_mal_id)
                SkipEdit.Episode -> stringResource(R.string.player_edit_episode)
                SkipEdit.Intro -> stringResource(R.string.player_edit_intro)
                SkipEdit.Outro -> stringResource(R.string.player_edit_outro)
            }
            val initial = when (kind) {
                SkipEdit.MalId -> (playback.malId(progressKey) ?: request.malId)?.toString().orEmpty()
                SkipEdit.Episode -> (request.episode ?: playback.episode(progressKey))?.toString().orEmpty()
                SkipEdit.Intro -> playback.manualSegments(progressKey).firstOrNull { it.type == "intro" }
                    ?.let { "${it.startMs / 1000}, ${it.endMs / 1000}" }.orEmpty()
                SkipEdit.Outro -> playback.manualSegments(progressKey).firstOrNull { it.type == "outro" }
                    ?.let { "${it.startMs / 1000}, ${it.endMs / 1000}" }.orEmpty()
            }
            TextInputDialog(
                title = title,
                hint = if (kind == SkipEdit.Intro || kind == SkipEdit.Outro) "e.g. 85, 175" else "Number",
                initial = initial,
                onDismiss = { edit = null },
                allowOverPlayer = true,
            ) { value ->
                    when (kind) {
                        SkipEdit.MalId -> value.trim().toIntOrNull()?.takeIf { it > 0 }?.let {
                            playback.saveMalId(progressKey, it)
                            fetchTick++
                            toast = context.getString(R.string.player_mal_saved)
                        }
                        SkipEdit.Episode -> value.trim().toIntOrNull()?.takeIf { it > 0 }?.let {
                            playback.saveEpisode(progressKey, it)
                            fetchTick++
                            toast = context.getString(R.string.player_episode_saved)
                        }
                        SkipEdit.Intro -> saveManual("intro", value)
                        SkipEdit.Outro -> saveManual("outro", value)
                    }
                edit = null
            }
        }

        if (subUrlEdit) {
            TextInputDialog(
                title = stringResource(R.string.player_subtitle_url),
                hint = "https://example.com/subtitles.srt",
                initial = "",
                onDismiss = { subUrlEdit = false },
                allowOverPlayer = true,
            ) { value ->
                val url = value.trim()
                if (url.isNotEmpty()) loadSubtitles(url)
                subUrlEdit = false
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
private fun videoFitResizeMode(fit: VideoFit): Int = when (fit) {
    VideoFit.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
    VideoFit.CROP -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    VideoFit.FIT_HEIGHT -> AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT
    VideoFit.FIT_WIDTH -> AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH
    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
}

private fun videoFitScale(fit: VideoFit): Float = when (fit) {
    VideoFit.ZOOM -> VideoFit.ZOOM_FACTOR
    VideoFit.CINEMA -> VideoFit.CINEMA_SCALE
    else -> 1f
}

private fun formatOffsetMs(ms: Int): String {
    if (ms == 0) return "0 ms"
    val sign = if (ms > 0) "+" else "-"
    val absMs = kotlin.math.abs(ms)
    return if (absMs % 1000 == 0) "$sign${absMs / 1000}s" else "$sign$absMs ms"
}

private fun encodeTrackPref(format: Format): String {
    val lang = format.language?.trim()?.lowercase(Locale.US).orEmpty()
    val label = format.label?.trim().orEmpty()
    return "$lang|$label"
}

private fun findSavedTrack(tracks: Tracks, type: Int, encoded: String): Pair<Tracks.Group, Int>? {
    val wantedLang = encoded.substringBefore('|').lowercase(Locale.US)
    val wantedLabel = encoded.substringAfter('|', "")
    var langOnlyMatch: Pair<Tracks.Group, Int>? = null
    for (group in tracks.groups) {
        if (group.type != type) continue
        for (i in 0 until group.length) {
            val f = group.getTrackFormat(i)
            val lang = f.language?.trim()?.lowercase(Locale.US).orEmpty()
            val label = f.label?.trim().orEmpty()
            if (lang == wantedLang && label.equals(wantedLabel, ignoreCase = true)) {
                return group to i
            }
            if (wantedLang.isNotBlank() && lang == wantedLang && langOnlyMatch == null) {
                langOnlyMatch = group to i
            }
        }
    }
    return langOnlyMatch
}

@Composable
private fun SpeedPanel(
    speed: Float,
    firstFocus: FocusRequester,
    onSet: (Float) -> Unit,
) {
    PanelHeader(stringResource(R.string.player_speed_title), stringResource(R.string.player_speed_subtitle))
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
private fun SyncPanel(
    subDelayMs: Int,
    audDelayMs: Int,
    firstFocus: FocusRequester,
    onSubDelta: (Int) -> Unit,
    onAudDelta: (Int) -> Unit,
) {
    PanelHeader(stringResource(R.string.player_sync_title), stringResource(R.string.player_sync_subtitle))
    val subEarlier = stringResource(R.string.player_sync_sub_earlier)
    val subLater = stringResource(R.string.player_sync_sub_later)
    val subReset = stringResource(R.string.player_sync_sub_reset)
    val audEarlier = stringResource(R.string.player_sync_aud_earlier)
    val audLater = stringResource(R.string.player_sync_aud_later)
    val audReset = stringResource(R.string.player_sync_aud_reset)
    SheetRow(
        subEarlier,
        formatOffsetMs(subDelayMs),
        modifier = Modifier.focusRequester(firstFocus),
        onClick = { onSubDelta(-250) },
    )
    SheetRow(subLater, formatOffsetMs(subDelayMs), onClick = { onSubDelta(250) })
    SheetRow(subReset, null, onClick = { onSubDelta(0) })
    SheetRow(audEarlier, formatOffsetMs(audDelayMs), onClick = { onAudDelta(-50) })
    SheetRow(audLater, formatOffsetMs(audDelayMs), onClick = { onAudDelta(50) })
    SheetRow(audReset, null, onClick = { onAudDelta(0) })
}

@Composable
private fun MorePanel(
    request: PlayRequest,
    prefs: Prefs,
    speed: Float,
    videoFit: VideoFit,
    subDelayMs: Int,
    audDelayMs: Int,
    sleepActive: Boolean,
    nextTitle: String?,
    hasSources: Boolean,
    chapters: List<Pair<Long, String>>,
    abA: Long?,
    abB: Long?,
    onOpenTracks: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenSleep: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenInfo: () -> Unit,
    onOpenSkip: () -> Unit,
    onOpenChapters: () -> Unit,
    onCycleAb: () -> Unit,
    onOpenSources: () -> Unit,
    onOpenExternal: () -> Unit,
    onCycleAspect: () -> Unit,
    onRestart: () -> Unit,
    onNext: () -> Unit,
    firstFocus: FocusRequester,
) {
    PanelHeader(stringResource(R.string.player_more_title), request.title)
    val audioSubsRow = stringResource(R.string.player_row_audio_subs)
    val audioSubsDetail = stringResource(R.string.player_row_audio_subs_detail)
    val syncRow = stringResource(R.string.player_row_audio_sub_sync)
    val syncNoteSub = stringResource(R.string.player_sync_note_sub)
    val syncNoteAudio = stringResource(R.string.player_sync_note_audio)
    val chaptersRow = stringResource(R.string.player_row_chapters)
    val abRepeatRow = stringResource(R.string.player_row_ab_repeat)
    val abStartSet = stringResource(R.string.player_ab_start_set)
    val pictureFitRow = stringResource(R.string.player_row_picture_fit)
    val stateOn = stringResource(R.string.player_state_on)
    val stateOff = stringResource(R.string.player_state_off)
    val sleepRow = stringResource(R.string.player_sleep_title)
    val switchSourceRow = stringResource(R.string.player_row_switch_source)
    val switchSourceDetail = stringResource(R.string.player_switch_source_detail)
    val skipRangesRow = stringResource(R.string.player_row_skip_ranges)
    val skipRangesDetail = stringResource(R.string.player_skip_ranges_detail)
    val externalRow = stringResource(R.string.player_row_external)
    val externalDetail = stringResource(R.string.player_external_detail)
    SheetRow(audioSubsRow, audioSubsDetail, modifier = Modifier.focusRequester(firstFocus), onClick = onOpenTracks)
    val syncNote = listOfNotNull(
        subDelayMs.takeIf { it != 0 }?.let { syncNoteSub.format(formatOffsetMs(it)) },
        audDelayMs.takeIf { it != 0 }?.let { syncNoteAudio.format(formatOffsetMs(it)) },
    ).joinToString(" \u00B7 ").ifBlank { "0 ms" }
    SheetRow(syncRow, syncNote, onClick = onOpenSync)
    if (chapters.isNotEmpty()) {
        SheetRow(chaptersRow, "${chapters.size}", onClick = onOpenChapters)
    }
    if (!request.isLive) {
        val abLabel = when {
            abA != null && abB != null -> "${timecodeLabel(abA / 1000)} \u2013 ${timecodeLabel(abB / 1000)}"
            abA != null -> abStartSet
            else -> stateOff
        }
        SheetRow(abRepeatRow, abLabel, onClick = onCycleAb)
        SheetRow(stringResource(R.string.player_speed_title), speedText(speed) + "x", onClick = onOpenSpeed)
    }
    SheetRow(pictureFitRow, videoFit.label, onClick = onCycleAspect)
    SheetRow(sleepRow, if (sleepActive) stateOn else stateOff, onClick = onOpenSleep)
    if (hasSources) {
        SheetRow(switchSourceRow, switchSourceDetail, onClick = onOpenSources)
    }
    if (!request.isLive) {
        SheetRow(skipRangesRow, skipRangesDetail, onClick = onOpenSkip)
        SheetRow(stringResource(R.string.player_restart_row), null, onClick = onRestart)
    }
    if (nextTitle != null) {
        SheetRow(stringResource(R.string.player_play_next_row), nextTitle, onClick = onNext)
    }
    SheetRow(externalRow, externalDetail, onClick = onOpenExternal)
    SheetRow(stringResource(R.string.player_info_title), null, onClick = onOpenInfo)
    SheetRow(stringResource(R.string.player_stats_title), stringResource(R.string.player_stats_subtitle), onClick = onOpenStats)
}

private fun speedText(speed: Float): String = String.format(Locale.US, "%.2f", speed)

private fun mbps(bps: Long): String =
    if (bps <= 0) "-" else String.format(Locale.US, "%.1f Mb/s", bps / 1_000_000.0)

@Composable
private fun DockDivider() {
    Box(Modifier.width(1.dp).height(22.dp).background(MaterialTheme.colorScheme.outline))
}

/** The skip prompt: a quiet card, and one action that fills white on focus. Press OK anytime to skip. */
@Composable
private fun SkipCard(segment: SkipSegment, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val hoverFocus = remember { FocusRequester() }
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val context = androidx.compose.ui.platform.LocalContext.current
    val soundsOn = LocalClickSounds.current
    val kindName = segment.label.lowercase(Locale.US).removePrefix("skip ")
    val shape = RoundedCornerShape(Radii.md)
    Column(
        Modifier
            .width(300.dp)
            .focusRequester(hoverFocus)
            .pointerHoverFocus(hoverFocus)
            .clip(shape)
            .background(Color.Black.copy(alpha = 0.86f))
            .border(
                if (focused) 2.dp else 1.dp,
                if (focused) MaterialTheme.colorScheme.focus else MaterialTheme.colorScheme.outlineVariant,
                shape,
            )
            .onFocusChanged {
                val now = it.isFocused
                if (now && !focused) UiFeedback.playFocusMove(context, soundsOn)
                focused = now
            }
            .clickable(interactionSource = interaction, indication = null) {
                UiFeedback.playClick(context, soundsOn)
                onClick()
            }
            .padding(Overlay.pad),
    ) {
        Txt(stringResource(R.string.player_skip_kind, kindName), body(22.sp, PlayerPaper), maxLines = 1)
        Spacer(Modifier.height(Space.xxs))
        val pressOk = stringResource(R.string.player_skip_press_ok)
        Txt(
            pressOk.format(timecodeLabel(segment.endMs / 1000)),
            cond(12.sp, PlayerPaperDim, 1.6.sp),
            maxLines = 1,
        )
        Spacer(Modifier.height(Overlay.pad))
        Box(
            Modifier
                .fillMaxWidth()
                .height(Overlay.line)
                .clip(RoundedCornerShape(Radii.sm))
                .background(if (focused) PlayerPaper else MaterialTheme.colorScheme.outline),
            contentAlignment = Alignment.Center,
        ) {
            Txt(stringResource(R.string.player_skip), cond(14.sp, if (focused) Color.Black else PlayerPaper, 2.sp), maxLines = 1)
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
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(Radii.md)),
    ) {
        Box(Modifier.height(120.dp)) {
            RemoteImage(url = artUrl, label = "", modifier = Modifier.fillMaxSize())
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f)))),
            )
            Row(Modifier.align(Alignment.TopStart).padding(Overlay.pad)) {
                Chip("UP NEXT", PlayerPaper)
            }
        }
        Column(Modifier.padding(Overlay.pad)) {
            Txt(title, display(24.sp, PlayerPaper), maxLines = 2)
            Spacer(Modifier.height(Overlay.gap))
            Txt(
                when {
                    !autoplay -> "Ready to play next"
                    countdown >= 0 -> "Playing automatically in ${countdown}s"
                    else -> "Playing automatically..."
                },
                cond(12.sp, PlayerPaperDim, 1.6.sp),
                maxLines = 1,
            )
            Spacer(Modifier.height(Overlay.gap))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                ChromeButton(stringResource(R.string.player_play_now), glyph = Glyph.Play, onClick = onPlay)
                ChromeButton(stringResource(R.string.action_dismiss), glyph = Glyph.Close, onClick = onDismiss)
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
    chapters: List<Pair<Long, String>>,
    isLive: Boolean,
    artUrl: String?,
    focusRequester: FocusRequester,
    onSeekBy: (Int, Boolean) -> Unit,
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
                    timecodeLabel(positionMs / 1000),
                    digits(14.sp, PlayerPaper),
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = Space.xxs),
                    maxLines = 1,
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (isLive) {
                IconLabel(Glyph.Sensors, "LIVE", digits(15.sp, PlayerPaper), PlayerPaper, iconSize = 14.dp)
            } else {
                Txt(timecodeLabel(positionMs / 1000), digits(15.sp, PlayerPaper), maxLines = 1)
            }
            Spacer(Modifier.width(Space.sm))
            val timelineInteraction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            Canvas(
                Modifier
                    .weight(1f)
                    .height(Overlay.line)
                    .onSizeChanged { trackWidth = it.width.toFloat() }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val rep = event.nativeKeyEvent.repeatCount > 0
                        when (event.key) {
                            Key.DirectionLeft -> if (!isLive) { onSeekBy(-1, rep); true } else false
                            Key.DirectionRight -> if (!isLive) { onSeekBy(1, rep); true } else false
                            Key.DirectionCenter, Key.Enter -> {
                                onTogglePlay()
                                true
                            }
                            else -> false
                        }
                    }
                    .focusRequester(focusRequester)
                    .pointerHoverFocus(focusRequester)
                    .onFocusChanged { focused = it.isFocused }
                    .clickable(interactionSource = timelineInteraction, indication = null) { onTogglePlay() },
            ) {
                val width = size.width
                val centre = size.height / 2f
                // Thin at rest, a little thicker under the ring. Nothing more.
                val bar = if (focused) 5.dp.toPx() else 3.dp.toPx()
                val radius = CornerRadius(bar / 2f)
                drawRoundRect(
                    PlayerPaper.copy(alpha = 0.24f),
                    topLeft = Offset(0f, centre - bar / 2f),
                    size = Size(width, bar),
                    cornerRadius = radius,
                )
                if (durationMs > 0 && !isLive) {
                    val seen = played.coerceIn(0f, 1f)
                    val ahead = buffered.coerceIn(0f, 1f)
                    if (ahead > seen) {
                        drawRoundRect(
                            PlayerPaper.copy(alpha = 0.40f),
                            topLeft = Offset(width * seen, centre - bar / 2f),
                            size = Size(width * (ahead - seen), bar),
                            cornerRadius = radius,
                        )
                    }
                }
                drawRoundRect(
                    PlayerPaper.copy(alpha = if (isLive) 0.55f else 1f),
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
                // Chapter points are short ticks that ride above the line.
                if (durationMs > 0 && !isLive) {
                    chapters.forEach { (chapterMs, _) ->
                        val x = (chapterMs.toFloat() / durationMs).coerceIn(0f, 1f)
                        drawRoundRect(
                            PlayerPaper.copy(alpha = 0.85f),
                            topLeft = Offset(width * x - 1.dp.toPx() / 2f, centre - bar / 2f - 3.dp.toPx()),
                            size = Size(2.dp.toPx(), bar + 6.dp.toPx()),
                            cornerRadius = CornerRadius(1.dp.toPx()),
                        )
                    }
                }
                if (focused) {
                    drawCircle(
                        PlayerPaper,
                        radius = 5.dp.toPx(),
                        center = Offset(width * played.coerceIn(0f, 1f), centre),
                    )
                }
            }
            Spacer(Modifier.width(Space.sm))
            val rightLabel = when {
                isLive -> "LIVE"
                durationMs > 0 -> "-${timecodeLabel(((durationMs - positionMs).coerceAtLeast(0L)) / 1000)}"
                else -> timecodeLabel(durationMs / 1000)
            }
            Txt(
                rightLabel,
                digits(15.sp, PlayerPaperDim),
                maxLines = 1,
            )
        }
    }
}

private val INFO_TIME_24 = java.time.format.DateTimeFormatter.ofPattern("HH:mm", Locale.US)
private val INFO_TIME_12 = java.time.format.DateTimeFormatter.ofPattern("h:mm a", Locale.US)

/** A wall-clock moment as a short clock label, for catch-up toasts. */
private fun wallClockLabel(epochMs: Long): String =
    INFO_TIME_12.format(java.time.Instant.ofEpochMilli(epochMs).atZone(java.time.ZoneId.systemDefault()))

/** Mime type for a side-loaded subtitle URL; media3 sniffs when unknown. */
private fun subtitleMime(url: String): String? {
    val ext = url.substringBefore('?').substringAfterLast('.').lowercase(Locale.US)
    return when (ext) {
        "srt" -> MimeTypes.APPLICATION_SUBRIP
        "vtt" -> MimeTypes.TEXT_VTT
        "ssa", "ass" -> MimeTypes.TEXT_SSA
        "ttml", "xml", "dfxp" -> MimeTypes.APPLICATION_TTML
        else -> null
    }
}

/**
 * Chapter points carried as `Chapter` metadata on the track formats (media3 1.11:
 * Matroska chapters and Nero/QuickTime MP4 chapters). The same list can ride on
 * several tracks, so duplicates are fine - [PlayerControls.normalizeChapters] dedupes.
 */
@OptIn(UnstableApi::class)
private fun chaptersFromTracks(tracks: Tracks?): List<Pair<Long, String>> {
    if (tracks == null) return emptyList()
    val out = ArrayList<Pair<Long, String>>(16)
    for (group in tracks.groups) {
        for (i in 0 until group.length) {
            val meta = group.getTrackFormat(i).metadata ?: continue
            for (j in 0 until meta.length()) {
                val entry = meta.get(j)
                if (entry !is Chapter || entry.isHidden) continue
                val at = entry.startTimeMs
                val title = entry.title?.value?.trim().orEmpty()
                if (at >= 0L && title.isNotBlank()) out.add(at to title)
            }
        }
    }
    return out
}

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
    PanelHeader(stringResource(R.string.player_tools_title), stringResource(R.string.player_tools_subtitle))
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
    SheetRow(stringResource(R.string.player_clear_manual_ranges), stringResource(R.string.player_use_aniskip)) { onClear() }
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
) {
    val endsAt = if (!request.isLive && duration > position) {
        val remSec = (((duration - position) / speed.coerceAtLeast(0.25f)) / 1000.0).toLong().coerceAtLeast(0L)
        val end = java.time.LocalTime.now().plusSeconds(remSec)
        end.format(if (prefs.clock24) INFO_TIME_24 else INFO_TIME_12)
    } else null
    PanelHeader(stringResource(R.string.player_info_title), request.subtitle)
    SheetInfoRow(
        stringResource(R.string.player_row_position),
        "${timecodeLabel(position / 1000)} / ${timecodeLabel(duration / 1000)}",
    )
    if (endsAt != null) SheetInfoRow(stringResource(R.string.player_row_ends_at), endsAt)
    SheetInfoRow(stringResource(R.string.player_row_speed), speedText(speed) + "x")
    SheetInfoRow(stringResource(R.string.player_row_skip_markers), stringResource(R.string.player_row_skip_markers_value, segments.size, if (prefs.aniskipEnabled) stringResource(R.string.player_state_on) else stringResource(R.string.player_state_off)))
    SheetInfoRow(stringResource(R.string.player_row_resume), if (prefs.resumeEnabled) "On" else "Off")
    SheetInfoRow(stringResource(R.string.player_row_sync), scrobble.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() })
}

@Composable
private fun TracksPanel(
    tracks: Tracks?,
    subtitlesDisabled: Boolean,
    tab: TrackTab,
    firstFocus: FocusRequester,
    onTab: (TrackTab) -> Unit,
    onSelect: (Tracks.Group, Int) -> Unit,
    onSubtitlesOff: (Boolean) -> Unit,
    onLoadSubUrl: () -> Unit,
) {
    PanelHeader(stringResource(R.string.player_tracks_title), stringResource(R.string.player_tracks_subtitle))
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
            body(19.sp, PlayerPaperDim),
            maxLines = 2,
        )
    } else {
        if (tab == TrackTab.Subtitles) {
            SheetRow(stringResource(R.string.player_state_off), selected = subtitlesDisabled) { onSubtitlesOff(true) }
        }
        groups.forEach { group ->
            for (index in 0 until group.length) {
                val format = group.getTrackFormat(index)
                val selected = group.isTrackSelected(index) && (tab != TrackTab.Subtitles || !subtitlesDisabled)
                SheetRow(trackLabel(format, type), selected = selected) {
                    onSelect(group, index)
                }
            }
        }
        if (tab == TrackTab.Subtitles && subtitlesDisabled) {
            SheetRow(stringResource(R.string.player_row_auto_subs), stringResource(R.string.player_tracks_default)) { onSubtitlesOff(false) }
        }
    }
    if (tab == TrackTab.Subtitles) {
        SheetRow(stringResource(R.string.player_row_load_sub_url), stringResource(R.string.player_load_sub_url_detail), onClick = onLoadSubUrl)
    }
}

/** The chapter list: one row per chapter, the current one highlighted. */
@Composable
private fun ChaptersPanel(
    chapters: List<Pair<Long, String>>,
    positionMs: Long,
    firstFocus: FocusRequester,
    onJump: (Long) -> Unit,
) {
    PanelHeader(stringResource(R.string.player_chapters_title), stringResource(R.string.player_chapters_subtitle))
    if (chapters.isEmpty()) {
        Txt(stringResource(R.string.player_no_chapters), body(19.sp, PlayerPaperDim), maxLines = 2)
        return
    }
    chapters.forEachIndexed { index, (atMs, title) ->
        val nextAt = chapters.getOrNull(index + 1)?.first ?: Long.MAX_VALUE
        val selected = positionMs >= atMs && positionMs < nextAt
        SheetRow(
            title,
            timecodeLabel(atMs / 1000),
            selected = selected,
            modifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier,
        ) { onJump(atMs) }
    }
}

@OptIn(UnstableApi::class)
private fun subtitleCodecLabel(format: Format): String? {
    val raw = if (format.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES) {
        format.codecs?.takeIf { it.isNotBlank() }
    } else {
        format.sampleMimeType
    } ?: return null
    val lower = raw.lowercase(Locale.US)
    return when {
        "subrip" in lower || "srt" in lower -> "SRT"
        "ssa" in lower || "ass" in lower -> "ASS"
        "vtt" in lower -> "WebVTT"
        "pgs" in lower -> "PGS"
        "vobsub" in lower || "dvd" in lower -> "VobSub"
        "cea-608" in lower || "cea608" in lower -> "CC (608)"
        "cea-708" in lower || "cea708" in lower -> "CC (708)"
        "ttml" in lower -> "TTML"
        "dvbsubs" in lower -> "DVB"
        else -> raw.substringAfter('/').substringBefore(';').uppercase(Locale.US).ifBlank { null }
    }
}

@OptIn(UnstableApi::class)
private fun trackLabel(format: Format, type: Int): String {
    val name = format.label?.takeIf { it.isNotBlank() }
    val lang = languageLabel(format.language)
    val forced = (format.selectionFlags and C.SELECTION_FLAG_FORCED) != 0
    return when (type) {
        C.TRACK_TYPE_AUDIO -> {
            val codec = audioLabel(format)
            val ch = channelLabel(format.channelCount)
            val tech = listOfNotNull(codec, ch).joinToString(" ").ifBlank { null }
            val parts = buildList {
                if (lang != null) add(lang)
                if (name != null && !name.equals(lang, ignoreCase = true)) add(name)
                if (tech != null) add(tech)
            }
            parts.joinToString(" \u00B7 ").ifBlank { "Audio track" }
        }
        else -> {
            val codec = subtitleCodecLabel(format)
            val parts = buildList {
                if (lang != null) add(lang)
                if (name != null && !name.equals(lang, ignoreCase = true)) add(name)
                if (forced) add("Forced")
                if (codec != null) add(codec)
            }
            parts.joinToString(" \u00B7 ").ifBlank { "Subtitle track" }
        }
    }
}

@Composable
private fun SleepPanel(
    remaining: Long,
    endAt: Long,
    selectedMinutes: Int,
    firstFocus: FocusRequester,
    onSet: (Int) -> Unit,
) {
    PanelHeader(stringResource(R.string.player_sleep_title), stringResource(R.string.player_sleep_subtitle))
    if (endAt > 0L && remaining > 0L) {
        Txt(stringResource(R.string.player_sleep_minutes_left, ceil(remaining / 60_000.0).toInt()), body(19.sp, PlayerPaper), maxLines = 1)
        Spacer(Modifier.height(Overlay.gap))
    }
    val off = stringResource(R.string.player_sleep_off_short)
    val activeChip = if (endAt <= 0L) off else selectedMinutes.toString()
    // Two rows of chips: seven in one row would run off a sheet this wide.
    listOf(off, "5", "10", "15", "30", "45", "60").chunked(4).forEachIndexed { row, options ->
        SheetTabs(options, activeChip, if (row == 0) firstFocus else null) {
            onSet(it.toIntOrNull() ?: 0)
        }
    }
    Spacer(Modifier.height(Space.xxs))
    Txt(stringResource(R.string.player_sleep_hint), body(16.sp, PlayerPaperDim), maxLines = 1)
}

@Composable
@OptIn(UnstableApi::class)
private fun StatsPanel(
    exo: ExoPlayer?,
    probe: FrameRateProbe,
    position: Long,
    buffered: Long,
    speed: Float,
    videoFit: VideoFit,
    bandwidth: Long,
    dropped: Long,
    loaded: Long,
    reconnects: Int,
) {
    PanelHeader(stringResource(R.string.player_stats_title), stringResource(R.string.player_stats_subtitle))
    val format = exo?.videoFormat
    val resolution = if (format != null && format.width > 0 && format.height > 0) {
        "${format.width} x ${format.height}"
    } else {
        "-"
    }
    val measuredFps = format?.frameRate?.takeIf { it > 0f }?.toDouble() ?: probe.fps.takeIf { it > 0.0 }
    val fps = measuredFps?.let { String.format(Locale.US, "%.2f", it).removeSuffix(".00") } ?: "-"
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
    SheetInfoRow(stringResource(R.string.player_row_resolution), resolution)
    SheetInfoRow(stringResource(R.string.player_row_frame_rate), fps)
    SheetInfoRow(stringResource(R.string.player_row_video_codec), codec)
    SheetInfoRow(stringResource(R.string.player_row_bitrate), bitrate)
    SheetInfoRow(stringResource(R.string.player_row_bandwidth), mbps(bandwidth))
    SheetInfoRow(stringResource(R.string.player_row_required_bitrate), need?.let { mbps(it.toLong()) } ?: "-")
    SheetInfoRow(stringResource(R.string.player_row_headroom), headroom)
    SheetInfoRow(stringResource(R.string.player_row_buffer), buffer)
    SheetInfoRow(stringResource(R.string.player_row_dropped_frames), dropped.toString())
    SheetInfoRow(stringResource(R.string.player_row_data_used), if (loaded > 0) bytesLabel(loaded) else "-")
    SheetInfoRow(stringResource(R.string.player_row_reconnections), reconnects.toString())
    SheetInfoRow(stringResource(R.string.player_row_speed), speedText(speed))
    SheetInfoRow(stringResource(R.string.player_row_scaling), videoFit.label)
}