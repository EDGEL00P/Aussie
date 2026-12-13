package com.aussie.tv.data

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class NowPlaying(
    val request: PlayRequest,
    val title: String,
    val subtitle: String,
    val artUrl: String?,
    val isLive: Boolean,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val minimized: Boolean,
)

/**
 * Owns AUSSIE's platform [MediaSession] and optionally holds a minimized
 * [ExoPlayer] when the viewer sends playback to the background mini-player.
 *
 * Exposes live metadata and transport controls to the Android TV system,
 * Shield remote media keys, HDMI-CEC, the TopNav mini-player pill, and the
 * DreamService screensaver.
 */
object MediaSessionBridge {

    private val main = Handler(Looper.getMainLooper())
    private var session: MediaSession? = null
    private var boundPlayer: ExoPlayer? = null
    private var boundRequest: PlayRequest? = null
    private var onNextCallback: (() -> Unit)? = null
    private var onStopCallback: (() -> Unit)? = null

    /** Non-null when a player was detached from full-screen into the mini-player. */
    @Volatile
    private var minimizedPlayer: ExoPlayer? = null

    @Volatile
    private var minimizedRequest: PlayRequest? = null

    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying

    private val actions =
        PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_FAST_FORWARD or
            PlaybackState.ACTION_REWIND or
            PlaybackState.ACTION_SKIP_TO_NEXT

    private fun ensureSession(context: Context): MediaSession {
        session?.let { return it }
        return MediaSession(context.applicationContext, "AussiePlayerSession").apply {
            setCallback(
                object : MediaSession.Callback() {
                    override fun onPlay() {
                        main.post { boundPlayer?.playWhenReady = true; refreshState() }
                    }

                    override fun onPause() {
                        main.post { boundPlayer?.playWhenReady = false; refreshState() }
                    }

                    override fun onStop() {
                        main.post {
                            val cb = onStopCallback
                            if (cb != null) {
                                cb()
                            } else {
                                stopMinimized()
                            }
                        }
                    }

                    override fun onSeekTo(pos: Long) {
                        main.post {
                            boundPlayer?.let { p ->
                                if (!boundRequest?.isLive.orFalse()) p.seekTo(pos.coerceAtLeast(0L))
                            }
                            refreshState()
                        }
                    }

                    override fun onFastForward() {
                        main.post { seekBy(10_000L) }
                    }

                    override fun onRewind() {
                        main.post { seekBy(-10_000L) }
                    }

                    override fun onSkipToNext() {
                        main.post { onNextCallback?.invoke() }
                    }
                },
                main,
            )
            isActive = true
            session = this
        }
    }

    private fun Boolean?.orFalse(): Boolean = this == true

    /**
     * Reclaims a previously minimized [ExoPlayer] if the user returns to the
     * exact same [PlayRequest]. Otherwise releases any stale minimized player.
     */
    fun takeMinimized(request: PlayRequest): ExoPlayer? {
        val held = minimizedPlayer ?: return null
        val heldReq = minimizedRequest
        return if (heldReq != null && heldReq.url == request.url && heldReq.progressKey == request.progressKey) {
            minimizedPlayer = null
            minimizedRequest = null
            held
        } else {
            stopMinimized()
            null
        }
    }

    /** Moves an active player into background mini-player mode without releasing it. */
    fun parkMinimized(player: ExoPlayer, request: PlayRequest) {
        if (minimizedPlayer != null && minimizedPlayer !== player) {
            runCatching { minimizedPlayer?.release() }
        }
        minimizedPlayer = player
        minimizedRequest = request
        boundPlayer = player
        boundRequest = request
        onStopCallback = { stopMinimized() }
        refreshState(minimized = true)
    }

    fun isParked(player: ExoPlayer?): Boolean = player != null && minimizedPlayer === player

    fun stopMinimized() {
        val held = minimizedPlayer
        minimizedPlayer = null
        minimizedRequest = null
        if (held != null) {
            if (boundPlayer === held) {
                boundPlayer = null
                boundRequest = null
            }
            runCatching { held.release() }
        }
        if (boundPlayer == null) {
            clearSession()
        }
    }

    /** Attaches the full-screen player to the system [MediaSession]. */
    fun attach(
        context: Context,
        player: ExoPlayer,
        request: PlayRequest,
        onNext: (() -> Unit)? = null,
        onStop: (() -> Unit)? = null,
    ) {
        val ms = ensureSession(context)
        boundPlayer = player
        boundRequest = request
        onNextCallback = onNext
        onStopCallback = onStop
        ms.isActive = true
        updateMetadata(request, player.duration.takeIf { it > 0L } ?: 0L)
        refreshState(minimized = false)
    }

    /** Detaches the full-screen player unless it was parked as minimized. */
    fun detach(player: ExoPlayer?) {
        if (player == null || isParked(player)) return
        if (boundPlayer === player) {
            boundPlayer = null
            boundRequest = null
            onNextCallback = null
            onStopCallback = null
            clearSession()
        }
    }

    fun updateMetadata(request: PlayRequest, durationMs: Long) {
        val ms = session ?: return
        val meta = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, request.title)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, request.title)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, request.subtitle)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, request.subtitle.ifBlank { "AUSSIE" })
            .apply {
                if (!request.isLive && durationMs > 0L) {
                    putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
                }
                request.artUrl?.takeIf { it.isNotBlank() }?.let {
                    putString(MediaMetadata.METADATA_KEY_ART_URI, it)
                    putString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI, it)
                }
            }
            .build()
        runCatching { ms.setMetadata(meta) }
    }

    fun refreshState(minimized: Boolean = minimizedPlayer != null && minimizedPlayer === boundPlayer) {
        val player = boundPlayer
        val req = boundRequest
        if (player == null || req == null) {
            _nowPlaying.value = null
            return
        }
        val stateCode = when {
            player.playbackState == Player.STATE_BUFFERING -> PlaybackState.STATE_BUFFERING
            player.playbackState == Player.STATE_ENDED -> PlaybackState.STATE_STOPPED
            player.isPlaying -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_PAUSED
        }
        val pos = player.currentPosition.coerceAtLeast(0L)
        val dur = player.duration.takeIf { it > 0L } ?: 0L
        val speed = if (player.isPlaying) player.playbackParameters.speed else 0f

        session?.let { ms ->
            val pb = PlaybackState.Builder()
                .setActions(actions)
                .setState(stateCode, pos, speed)
                .build()
            runCatching { ms.setPlaybackState(pb) }
            if (!req.isLive && dur > 0L) updateMetadata(req, dur)
        }

        _nowPlaying.value = NowPlaying(
            request = req,
            title = req.title,
            subtitle = req.subtitle,
            artUrl = req.artUrl,
            isLive = req.isLive,
            isPlaying = player.isPlaying,
            isBuffering = player.playbackState == Player.STATE_BUFFERING,
            positionMs = pos,
            durationMs = dur,
            minimized = minimized,
        )
    }

    fun togglePlayPause() {
        main.post {
            boundPlayer?.let { p ->
                p.playWhenReady = !p.playWhenReady
                refreshState()
            }
        }
    }

    fun seekBy(deltaMs: Long) {
        main.post {
            val player = boundPlayer ?: return@post
            val req = boundRequest ?: return@post
            if (req.isLive) return@post
            val dur = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
            val target = (player.currentPosition + deltaMs).coerceIn(0L, dur)
            player.seekTo(target)
            refreshState()
        }
    }

    private fun clearSession() {
        _nowPlaying.value = null
        session?.let { ms ->
            val stopped = PlaybackState.Builder()
                .setActions(actions)
                .setState(PlaybackState.STATE_STOPPED, 0L, 0f)
                .build()
            runCatching {
                ms.setPlaybackState(stopped)
                ms.isActive = false
            }
        }
    }
}
