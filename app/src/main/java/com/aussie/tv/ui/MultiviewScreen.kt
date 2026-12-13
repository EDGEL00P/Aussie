package com.aussie.tv.ui

import android.graphics.Color as AndroidColor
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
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
    val channels = state.multiview.mapNotNull { state.channel(it) }
    var audioId by remember { mutableStateOf(channels.firstOrNull()?.id) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val firstFocus = remember { FocusRequester() }

    BackHandler { state.multiviewOpen = false }
    LaunchedEffect(Unit) {
        delay(120)
        runCatching { firstFocus.requestFocus() }
    }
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
            .background(Color.Black)
            .pagePadding(),
        verticalArrangement = Arrangement.spacedBy(Overlay.gap),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ChromeButton("back", glyph = Glyph.Back) { state.multiviewOpen = false }
            Spacer(Modifier.width(Overlay.pad))
            Txt("Multiview", display(24.sp, PAPER), maxLines = 1)
            Spacer(Modifier.width(Overlay.gap))
            Txt("${channels.size} channels - sound follows focus", cond(12.sp, PAPER_DIM, 1.8.sp), maxLines = 1)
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
                                runCatching { firstFocus.requestFocus() }
                            },
                        )
                    }
                }
                // Three channels: the fourth cell stays an honest empty slot.
                if (rows.size > 1 && row.size == 1) {
                    Box(
                        Modifier.weight(1f).fillMaxSize().background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(Radii.lg)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Txt("Add channels from Live TV", cond(12.sp, PAPER_DIM, 1.8.sp), maxLines = 1)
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
    LaunchedEffect(channel.id, isStalker, prefs) {
        if (!isStalker) return@LaunchedEffect
        val link = if (prefs == null) null else Stalker.resolve(prefs, channel.url)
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
                created?.let { p ->
                    Monitors.forget(p)
                    runCatching { p.release() }
                }
                if (player === created) player = null
            }

            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
            }
        }
        created?.addListener(listener)
        Monitors.track(created)
        onDispose {
            created?.removeListener(listener)
            Monitors.forget(created)
            runCatching { created?.release() }
            if (player === created) player = null
        }
    }
    // Only the highlighted tile is heard.
    LaunchedEffect(audible, player) { player?.volume = if (audible) 1f else 0f }

    var longPress by remember { mutableStateOf(false) }
    Focusable(
        modifier = modifier.onPreviewKeyEvent { event ->
            val center = event.key == Key.DirectionCenter || event.key == Key.Enter
            when {
                event.type == KeyEventType.KeyDown && event.key == Key.Menu -> {
                    onRemove(); true
                }
                event.type == KeyEventType.KeyDown && center && event.nativeKeyEvent.repeatCount > 0 -> {
                    if (!longPress) {
                        longPress = true
                        onRemove()
                    }
                    true
                }
                // The release after a long press must not also open the tile.
                event.type == KeyEventType.KeyUp && center && longPress -> {
                    longPress = false; true
                }
                else -> false
            }
        },
        shape = RoundedCornerShape(Radii.lg),
        baseBorder = Color.White.copy(alpha = 0.06f),
        focusBorder = PAPER,
        background = Color.Black,
        scaleTo = 1.0f,
        onFocus = { if (it) onFocus() },
        onClick = onOpen,
    ) {
        ChannelLogo(channel, Modifier.fillMaxSize(), RoundedCornerShape(Radii.lg))
        if (player != null && !failed) {
            AndroidView(
                factory = { ctx ->
                    (LayoutInflater.from(ctx).inflate(R.layout.live_preview_player, android.widget.FrameLayout(ctx), false) as PlayerView).apply {
                        this.player = player
                        useController = false
                        setShutterBackgroundColor(AndroidColor.TRANSPARENT)
                        isFocusable = false
                        isClickable = false
                        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    }
                },
                update = { view -> if (view.player !== player) view.player = player },
                modifier = Modifier.fillMaxSize(),
                onRelease = { view -> view.player = null },
            )
            if (buffering) PlayerSpinner(Modifier.align(Alignment.Center), 36.dp)
        }
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
                .padding(horizontal = Overlay.pad, vertical = Space.xs),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (audible) {
                    GlyphIcon(Glyph.Audio, 14.dp, PAPER)
                    Spacer(Modifier.width(7.dp))
                }
                Txt(channel.name, cond(15.sp, PAPER, 0.6.sp), maxLines = 1)
                if (failed) {
                    Spacer(Modifier.width(10.dp))
                    Txt("No signal", cond(11.sp, PAPER_DIM, 1.8.sp), maxLines = 1)
                }
            }
            if (programTitle != null) {
                Spacer(Modifier.height(2.dp))
                Txt(programTitle, cond(12.sp, PAPER_DIM, 1.sp), maxLines = 1)
            }
        }
    }
}
