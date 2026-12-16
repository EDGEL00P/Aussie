package com.aussie.tv.ui

import android.graphics.Color as AndroidColor
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.res.stringResource
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import androidx.media3.common.util.UnstableApi
import com.aussie.tv.R
import com.aussie.tv.data.Channel
import com.aussie.tv.data.Program
import com.aussie.tv.data.Stalker
import com.aussie.tv.data.toPlayRequest

/**
 * Muted monitors while they are on screen: the Live preview and the multiview
 * tiles. The full player releases them before it opens its own connection. On
 * a one-connection line the panel would otherwise see two streams for a frame
 * and drop one (V3).
 */
internal object Monitors {
    private class Entry(
        var view: java.lang.ref.WeakReference<PlayerView>? = null,
        var listener: Player.Listener? = null,
        var released: Boolean = false,
    )

    private val entries = java.util.concurrent.ConcurrentHashMap<Player, Entry>()

    fun track(player: Player?, listener: Player.Listener? = null) {
        if (player == null) return
        entries.compute(player) { _, existing ->
            (existing ?: Entry()).apply { if (listener != null) this.listener = listener }
        }
    }

    fun attachView(player: Player?, view: PlayerView?) {
        if (player == null) return
        entries[player]?.view = view?.let { java.lang.ref.WeakReference(it) }
    }

    fun release(player: Player?) {
        if (player == null) return
        val entry = entries.remove(player) ?: Entry()
        if (entry.released) return
        entry.released = true
        entry.view?.get()?.let { view ->
            if (view.player === player) runCatching { view.player = null }
        }
        entry.listener?.let { l -> runCatching { player.removeListener(l) } }
        runCatching { player.release() }
    }

    fun forget(player: Player?) {
        if (player != null) entries.remove(player)
    }

    /** Detaches views and releases every monitor now. Safe to call during composition. */
    fun releaseAll() {
        val held = entries.keys.toList()
        held.forEach { release(it) }
    }
}

/**
 * The station under the remote, playing muted in a small monitor.
 *
 * It is deliberately cheap: the shared player with no audio focus and no
 * sound, one low buffer, and it is released the moment the highlight moves or
 * the tab leaves. The card is not focusable, so the D-pad never lands in it.
 */
@Composable
@OptIn(UnstableApi::class)
fun LivePreviewBox(
    channel: Channel,
    program: Program?,
    modifier: Modifier = Modifier,
    /** Draw the station caption under the picture. Off when the caller owns it. */
    caption: Boolean = true,
) {
    KeepScreenOn()
    val context = LocalContext.current
    var failed by remember(channel.id) { mutableStateOf(false) }
    // True once the stream has drawn a picture. Until then the logo carries a tuning mark.
    var tuned by remember(channel.id) { mutableStateOf(false) }
    var player by remember(channel.id) { mutableStateOf<androidx.media3.exoplayer.ExoPlayer?>(null) }

    DisposableEffect(channel.id) {
        // A portal link is fetched when the channel opens: this muted monitor
        // shows the logo instead of asking the portal for a second connection.
        val created = if (channel.url.startsWith(Stalker.MARK)) null
        else runCatching { createPlayer(context, channel.toPlayRequest(), muted = true) }.getOrNull()
        player = created
        var released = false
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                tuned = true
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                // Radio has no picture to wait for: ready is tuned.
                if (playbackState == Player.STATE_READY && created?.videoSize?.width == 0) tuned = true
            }

            override fun onPlayerError(error: PlaybackException) {
                failed = true
                // Detach view and listener before releasing so MediaCodec surface never hits a released player.
                if (player === created) player = null
                if (!released) {
                    released = true
                    Monitors.release(created)
                }
            }
        }
        created?.addListener(listener)
        Monitors.track(created, listener)
        onDispose {
            if (player === created) player = null
            // Frees the provider connection: most panels allow only one.
            if (!released) {
                released = true
                Monitors.release(created)
            }
        }
    }

    Column(
        modifier.then(
            if (caption) {
                Modifier
                    .clip(RoundedCornerShape(Radii.lg))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.38f), RoundedCornerShape(Radii.lg))
            } else {
                Modifier
            },
        ),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(MaterialTheme.colorScheme.background),
        ) {
            // Drawn under the surface: it shows while the stream tunes, then
            // the first video frame covers it, so the box is never blank.
            ChannelLogo(channel, Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
            if (player != null && !failed) {
                AndroidView(
                    factory = { ctx ->
                        (LayoutInflater.from(ctx)
                            .inflate(R.layout.live_preview_player, android.widget.FrameLayout(ctx), false) as PlayerView).apply {
                            this.player = player
                            Monitors.attachView(player, this)
                            useController = false
                            setShutterBackgroundColor(AndroidColor.TRANSPARENT)
                            isFocusable = false
                            isClickable = false
                            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                        }
                    },
                    update = { view ->
                        if (view.player !== player) {
                            view.player = player
                            Monitors.attachView(player, view)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { view -> runCatching { view.player = null } },
                )
                // Between the stream opening and its first frame there is only the
                // logo. A tuning mark says the monitor is working, not stuck.
                if (!tuned) {
                    Row(
                        Modifier.align(Alignment.BottomEnd).padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Txt(stringResource(R.string.player_tuning), labelCaps(11.sp, MaterialTheme.colorScheme.muted, 1.8.sp), maxLines = 1)
                        Spacer(Modifier.width(6.dp))
                        PlayerSpinner(size = 14.dp)
                    }
                }
            } else if (failed) {
                Txt(
                    "No signal",
                    labelCaps(11.sp, MaterialTheme.colorScheme.muted, 1.8.sp),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
                    maxLines = 1,
                )
            }
        }
        if (!caption) return@Column
        Column(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconLabel(Glyph.Sensors, "LIVE", labelCaps(10.sp, MaterialTheme.colorScheme.secondary, 1.6.sp), MaterialTheme.colorScheme.secondary, iconSize = 9.dp)
                Spacer(Modifier.width(8.dp))
                Txt(
                    channel.name,
                    cond(11.sp, MaterialTheme.colorScheme.onSurface, 0.5.sp),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(1.dp))
            Txt(
                program?.title ?: channel.group.uppercase(),
                labelCaps(10.sp, MaterialTheme.colorScheme.muted, 0.9.sp),
                maxLines = 1,
            )
        }
    }
}
