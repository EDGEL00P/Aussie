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

    @Volatile
    private var minimizedListener: Player.Listener? = null

    @Volatile
    private var minimizedOnCleanup: ((PlayRequest, Long, Long, Boolean) -> Unit)? = null

    private var lastMetaKey: String? = null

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
            minimizedListener?.let { runCatching { held.removeListener(it) } }
            minimizedListener = null
            minimizedOnCleanup = null
            minimizedPlayer = null
            minimizedRequest = null
            held
        } else {
            stopMinimized()
            null
        }
    }

    /** Moves an active player into background mini-player mode without releasing it. */
    fun parkMinimized(
        player: ExoPlayer,
        request: PlayRequest,
        onCleanup: ((PlayRequest, Long, Long, Boolean) -> Unit)? = null,
    ) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { parkMinimized(player, request, onCleanup) }
            return
        }
        if (minimizedPlayer != null && minimizedPlayer !== player) {
            stopMinimized()
        }
        minimizedListener?.let { runCatching { player.removeListener(it) } }
        val bgListener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                refreshState(minimized = true)
                if (state == Player.STATE_ENDED && minimizedPlayer === player) {
                    val dur = runCatching { player.duration.takeIf { it > 0L } ?: 0L }.getOrDefault(0L)
                    val cb = minimizedOnCleanup
                    minimizedOnCleanup = null
                    try {
                        runCatching { cb?.invoke(request, dur, dur, true) }
                    } finally {
                        stopMinimized()
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                refreshState(minimized = true)
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (minimizedPlayer === player) stopMinimized()
            }
        }
        player.addListener(bgListener)
        minimizedListener = bgListener
        minimizedOnCleanup = onCleanup
        minimizedPlayer = player
        minimizedRequest = request
        boundPlayer = player
        boundRequest = request
        onNextCallback = null
        onStopCallback = { stopMinimized() }
        refreshState(minimized = true)
    }

    fun isParked(player: ExoPlayer?): Boolean = player != null && minimizedPlayer === player

    fun stopMinimized() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { stopMinimized() }
            return
        }
        val held = minimizedPlayer
        val req = minimizedRequest
        val cb = minimizedOnCleanup
        val listener = minimizedListener
        minimizedPlayer = null
        minimizedRequest = null
        minimizedOnCleanup = null
        minimizedListener = null
        if (held != null) {
            if (req != null && cb != null) {
                val pos = runCatching { held.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
                val dur = runCatching { held.duration.takeIf { it > 0L } ?: 0L }.getOrDefault(0L)
                val ended = runCatching { held.playbackState == Player.STATE_ENDED }.getOrDefault(false)
                runCatching { cb(req, pos, dur, ended) }
            }
            listener?.let { runCatching { held.removeListener(it) } }
            if (boundPlayer === held) {
                boundPlayer = null
                boundRequest = null
            }
            runCatching { held.release() }
        }
        if (boundPlayer == null) {
            onNextCallback = null
            onStopCallback = null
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
        val key = "${request.title}|${request.subtitle}|${request.artUrl}|${if (request.isLive) -1L else durationMs}"
        if (key == lastMetaKey) return
        lastMetaKey = key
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
        val stateCode = runCatching {
            when {
                player.playbackState == Player.STATE_BUFFERING -> PlaybackState.STATE_BUFFERING
                player.playbackState == Player.STATE_ENDED -> PlaybackState.STATE_STOPPED
                player.isPlaying -> PlaybackState.STATE_PLAYING
                else -> PlaybackState.STATE_PAUSED
            }
        }.getOrElse { return }
        val pos = runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
        val dur = runCatching { player.duration.takeIf { it > 0L } ?: 0L }.getOrDefault(0L)
        val playing = runCatching { player.isPlaying }.getOrDefault(false)
        val buffering = runCatching { player.playbackState == Player.STATE_BUFFERING }.getOrDefault(false)
        val speed = if (playing) runCatching { player.playbackParameters.speed }.getOrDefault(1f) else 0f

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
            isPlaying = playing,
            isBuffering = buffering,
            positionMs = pos,
            durationMs = dur,
            minimized = minimized,
        )
    }

    fun togglePlayPause() {
        main.post {
            boundPlayer?.let { p ->
                runCatching { p.playWhenReady = !p.playWhenReady }
                refreshState()
            }
        }
    }

    fun seekBy(deltaMs: Long) {
        main.post {
            val player = boundPlayer ?: return@post
            val req = boundRequest ?: return@post
            if (req.isLive) return@post
            runCatching {
                val dur = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                val target = (player.currentPosition + deltaMs).coerceIn(0L, dur)
                player.seekTo(target)
            }
            refreshState()
        }
    }

    private fun clearSession() {
        lastMetaKey = null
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
