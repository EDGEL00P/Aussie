package com.aussie.tv.ui

import android.content.Context
import android.graphics.Color as AndroidColor
import android.media.AudioAttributes as AndroidAudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import androidx.media3.common.util.UnstableApi
import com.aussie.tv.R
import com.aussie.tv.data.AppState
import com.aussie.tv.data.Channel
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.Stalker
import com.aussie.tv.data.toPlayRequest
import kotlinx.coroutines.delay

/**
 * Up to four live channels at once. Every tile plays muted except the one
 * under the remote, which carries the sound. OK opens that tile full screen,
 * Menu (or a long OK) takes it off the wall, Back leaves.
 */
@Composable
fun MultiviewScreen(state: AppState, modifier: Modifier = Modifier, prefs: Prefs? = null) {
    KeepScreenOn()
    val channels = state.multiview.mapNotNull { state.channel(it) }
    var audioId by remember { mutableStateOf(channels.firstOrNull()?.id) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val firstFocus = remember { FocusRequester() }
    var focusTick by remember { mutableIntStateOf(0) }

    BackHandler { state.multiviewOpen = false }
    LaunchedEffect(Unit) {
        // Stop background mini-player so its audio doesn't play on top of Multiview.
        com.aussie.tv.data.MediaSessionBridge.stopMinimized()
        delay(120)
        runCatching { firstFocus.requestFocus() }
    }
    FocusReturn(focusTick, firstFocus)
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    LaunchedEffect(channels) {
        if (channels.isEmpty()) {
            state.multiviewOpen = false
        } else if (channels.none { it.id == audioId }) {
            audioId = channels.first().id
        }
    }

    val guideById = remember(state.guide) { state.guide.associateBy { it.channel.id } }
    val rows = if (channels.size <= 2) listOf(channels) else channels.chunked(2)

    Column(
        // Safe frame owned by pagePadding()/TvLayout.
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim)
            .pagePadding(),
        verticalArrangement = Arrangement.spacedBy(Overlay.gap),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ChromeButton(stringResource(R.string.action_back_short), glyph = Glyph.Back) { state.multiviewOpen = false }
            Spacer(Modifier.width(Overlay.pad))
            Txt(stringResource(R.string.multiview_title), display(24.sp, MaterialTheme.colorScheme.onSurface), maxLines = 1)
            Spacer(Modifier.width(Overlay.gap))
            Txt("${channels.size} channels - sound follows focus", cond(12.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.8.sp), maxLines = 1)
        }
        rows.forEachIndexed { rowIndex, row ->
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(Overlay.gap)) {
                row.forEachIndexed { columnIndex, channel ->
                    val program = guideById[channel.id]?.programs?.firstOrNull { now >= it.start && now < it.stop }
                    key(channel.id) {
                        MultiviewTile(
                            channel = channel,
                            prefs = prefs,
                            programTitle = program?.title,
                            audible = audioId == channel.id,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxSize()
                                .then(if (rowIndex == 0 && columnIndex == 0) Modifier.focusRequester(firstFocus) else Modifier),
                            onFocus = { audioId = channel.id },
                            onOpen = { state.play(channel.toPlayRequest()) },
                            onRemove = {
                                state.toggleMultiview(channel.id)
                                focusTick++
                            },
                        )
                    }
                }
                // Three channels: the fourth cell stays an honest empty slot.
                if (rows.size > 1 && row.size == 1) {
                    Box(
                        Modifier.weight(1f).fillMaxSize().background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(Radii.lg)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Txt(stringResource(R.string.multiview_add_channels), cond(12.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.8.sp), maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(UnstableApi::class)
private fun MultiviewTile(
    channel: Channel,
    prefs: Prefs?,
    programTitle: String?,
    audible: Boolean,
    modifier: Modifier,
    onFocus: () -> Unit,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
) {
    val context = LocalContext.current
    val isStalker = channel.url.startsWith(Stalker.MARK)
    var resolvedUrl by remember(channel.id) { mutableStateOf(if (isStalker) null else channel.url) }
    var failed by remember(channel.id) { mutableStateOf(false) }
    var buffering by remember(channel.id) { mutableStateOf(true) }
    LaunchedEffect(channel.id, channel.url, isStalker, prefs?.stalkerUrl, prefs?.stalkerMac) {
        if (!isStalker || resolvedUrl != null) return@LaunchedEffect
        val link = if (prefs == null) null else com.aussie.tv.data.attempt { Stalker.resolve(prefs, channel.url) }.getOrNull()
        if (link == null) failed = true else resolvedUrl = link
    }
    val playUrl = resolvedUrl
    var player by remember(channel.id, playUrl) { mutableStateOf<androidx.media3.exoplayer.ExoPlayer?>(null) }
    DisposableEffect(channel.id, playUrl) {
        val created = if (playUrl == null) null
        else runCatching { createPlayer(context, channel.toPlayRequest().copy(url = playUrl), muted = true) }.getOrNull()
        player = created
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                failed = true
                if (player === created) player = null
                Monitors.release(created)
            }

            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
            }
        }
        created?.addListener(listener)
        Monitors.track(created, listener)
        onDispose {
            if (player === created) player = null
            Monitors.release(created)
        }
    }
    // Only the highlighted tile is heard, and it holds audio focus while it is.
    // The other tiles drop their request, so the wall never plays over another
    // app and never shares focus with itself.
    var focusGranted by remember(channel.id) { mutableStateOf(false) }
    val focus = remember(channel.id) { WallAudioFocus(context) { focusGranted = it } }
    DisposableEffect(channel.id) { onDispose { focus.drop() } }
    LaunchedEffect(audible, player) {
        if (audible && player != null) {
            focusGranted = focus.take()
        } else {
            focus.drop()
            focusGranted = false
        }
    }
    // Sound follows focus: a tile that loses focus to another app goes silent
    // and keeps playing, because a frozen picture reads as a dead stream.
    LaunchedEffect(audible, focusGranted, player) {
        runCatching { player?.volume = if (audible && focusGranted) 1f else 0f }
    }

    // Menu and a long OK take the tile off the wall; Focusable owns the long press.
    Focusable(
        modifier = modifier,
        shape = RoundedCornerShape(Radii.lg),
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        background = MaterialTheme.colorScheme.scrim,
        scaleTo = FocusScale.none,
        onFocus = { if (it) onFocus() },
        onLongClick = onRemove,
        onClick = onOpen,
    ) {
        ChannelLogo(channel, Modifier.fillMaxSize(), RoundedCornerShape(Radii.lg))
        if (player != null && !failed) {
            AndroidView(
                factory = { ctx ->
                    (LayoutInflater.from(ctx).inflate(R.layout.live_preview_player, android.widget.FrameLayout(ctx), false) as PlayerView).apply {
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
            if (buffering) PlayerSpinner(Modifier.align(Alignment.Center), 36.dp)
        }
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, MaterialTheme.colorScheme.scrim.copy(alpha = 0.8f))))
                .padding(horizontal = Overlay.pad, vertical = Space.xs),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (audible) {
                    GlyphIcon(Glyph.Audio, 14.dp, MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.width(7.dp))
                }
                Txt(channel.name, cond(15.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 1)
                if (failed) {
                    Spacer(Modifier.width(10.dp))
                    Txt(stringResource(R.string.multiview_no_signal), cond(11.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.8.sp), maxLines = 1)
                }
            }
            if (programTitle != null) {
                Spacer(Modifier.height(2.dp))
                Txt(programTitle, cond(12.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.sp), maxLines = 1)
            }
        }
    }
}

/**
 * Audio focus for the wall. Only the tile under the remote asks for it, so the
 * sound never plays over another app. A tile that loses focus goes silent and
 * keeps playing, because a frozen picture reads as a dead stream. When the
 * service denies focus, the tile stays silent.
 */
private class WallAudioFocus(context: Context, private val onGranted: (Boolean) -> Unit) {
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val request: AudioFocusRequest? = if (audio == null) {
        null
    } else {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AndroidAudioAttributes.Builder()
                    .setUsage(AndroidAudioAttributes.USAGE_MEDIA)
                    .setContentType(AndroidAudioAttributes.CONTENT_TYPE_MOVIE)
                    .build(),
            )
            // Full loss instead of a duck, so the tile is silent or at one volume.
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener { change ->
                onGranted(change == AudioManager.AUDIOFOCUS_GAIN)
            }
            .build()
    }
    private var held = false

    /** Ask for focus now. True when the tile may play sound. */
    fun take(): Boolean {
        val manager = audio ?: return false
        val ask = request ?: return false
        if (!held) {
            held = runCatching {
                manager.requestAudioFocus(ask) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }.getOrDefault(false)
        }
        return held
    }

    fun drop() {
        if (!held) return
        held = false
        val ask = request ?: return
        runCatching { audio?.abandonAudioFocusRequest(ask) }
    }
}
