package com.aussie.tv.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aussie.tv.R
import com.aussie.tv.data.MediaSessionBridge
import com.aussie.tv.data.NowPlaying
import com.aussie.tv.data.PlayRequest
import com.aussie.tv.data.timecodeLabel
import kotlinx.coroutines.delay

/**
 * Compact spinning-vinyl Now Playing pill shown in [TopNav] whenever playback
 * is active (or minimized in the background).
 */
@Composable
fun NowPlayingPill(
    nowPlaying: NowPlaying,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val fill by animateColorAsState(
        if (focused) MaterialTheme.colorScheme.focus else MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
        tween(140),
        label = "np-pill-fill",
    )
    val ink = if (focused) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface
    val angle = if (nowPlaying.isPlaying) {
        val spinTransition = rememberInfiniteTransition(label = "vinyl-spin")
        spinTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart),
            label = "vinyl-angle",
        ).value
    } else {
        0f
    }
    Focusable(
        modifier = Modifier.height(28.dp).widthIn(max = 172.dp),
        shape = RoundedCornerShape(Radii.pill),
        baseBorder = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
        focusBorder = Color.Transparent,
        background = fill,
        scaleTo = FocusScale.card,
        onFocus = { focused = it },
        onClick = onClick,
    ) {
        Row(
            Modifier.fillMaxHeight().padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Canvas(
                Modifier
                    .size(14.dp)
                    .graphicsLayer { rotationZ = angle },
            ) {
                drawCircle(ink.copy(alpha = 0.25f))
                drawCircle(ink, style = Stroke(width = 1.6.dp.toPx()))
                drawCircle(ink, radius = size.minDimension * 0.16f)
            }
            Txt(
                nowPlaying.title,
                cond(12.sp, ink, 0.2.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Glass Media Mini-Player overlay: controls an active or minimized playback
 * session (or resumes the last played item when nothing is active).
 */
@Composable
fun MiniPlayerDialog(
    nowPlaying: NowPlaying?,
    lastPlayed: PlayRequest?,
    onOpenFullScreen: (PlayRequest) -> Unit,
    onDismiss: () -> Unit,
    seekStepSec: Int = 10,
) {
    KeepScreenOn()
    // Poll live position while open so the seek bar glides smoothly.
    LaunchedEffect(nowPlaying != null) {
        while (nowPlaying != null) {
            MediaSessionBridge.refreshState()
            delay(1_000L)
        }
    }

    DialogFrame(onDismiss = onDismiss, width = 620.dp) {
        Txt(
            stringResource(R.string.mini_player_title).uppercase(),
            labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.4.sp),
            maxLines = 1,
        )
        Spacer(Modifier.height(14.dp))

        if (nowPlaying != null) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                RemoteImage(
                    url = nowPlaying.artUrl,
                    label = nowPlaying.title,
                    modifier = Modifier
                        .size(88.dp)
                        .clip(RoundedCornerShape(Radii.md)),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip(
                            if (nowPlaying.isLive) "LIVE" else if (nowPlaying.isPlaying) "PLAYING" else "PAUSED",
                            if (nowPlaying.isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.muted,
                        )
                        if (nowPlaying.minimized) {
                            Chip("BACKGROUND", MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Txt(nowPlaying.title, display(22.sp), maxLines = 1)
                    if (nowPlaying.subtitle.isNotBlank()) {
                        Txt(nowPlaying.subtitle, body(14.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 1)
                    }
                }
            }

            if (!nowPlaying.isLive && nowPlaying.durationMs > 0L) {
                Spacer(Modifier.height(14.dp))
                val fraction = (nowPlaying.positionMs.toFloat() / nowPlaying.durationMs.toFloat()).coerceIn(0f, 1f)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.outline),
                ) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(fraction)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Txt(timecodeLabel(nowPlaying.positionMs / 1000L), digits(12.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 1)
                    Txt(timecodeLabel(nowPlaying.durationMs / 1000L), digits(12.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                }
            }

            Spacer(Modifier.height(18.dp))
            androidx.compose.foundation.layout.FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PrimaryButton(
                    text = if (nowPlaying.isPlaying) stringResource(R.string.action_pause) else stringResource(R.string.action_play),
                    glyph = if (nowPlaying.isPlaying) Glyph.Pause else Glyph.Play,
                    onClick = { MediaSessionBridge.togglePlayPause() },
                )
                if (!nowPlaying.isLive) {
                    val step = seekStepSec.coerceAtLeast(5)
                    GhostButton("-${step}s", { MediaSessionBridge.seekBy(-step * 1000L) }, glyph = Glyph.Back)
                    GhostButton("+${step}s", { MediaSessionBridge.seekBy(step * 1000L) }, glyph = Glyph.Arrow)
                }
                GhostButton(
                    text = stringResource(R.string.mini_player_fullscreen),
                    glyph = Glyph.Cinema,
                    onClick = {
                        onDismiss()
                        onOpenFullScreen(nowPlaying.request)
                    },
                )
                GhostButton(
                    text = stringResource(R.string.action_stop),
                    glyph = Glyph.Close,
                    onClick = {
                        MediaSessionBridge.stopMinimized()
                        onDismiss()
                    },
                )
            }
        } else if (lastPlayed != null) {
            Txt(lastPlayed.title, display(22.sp), maxLines = 1)
            if (lastPlayed.subtitle.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Txt(lastPlayed.subtitle, body(15.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 2)
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton(
                    text = stringResource(R.string.action_resume),
                    glyph = Glyph.Play,
                    onClick = {
                        onDismiss()
                        onOpenFullScreen(lastPlayed)
                    },
                )
                GhostButton(stringResource(R.string.action_close), onDismiss, glyph = Glyph.Close)
            }
        } else {
            Txt(
                stringResource(R.string.mini_player_empty),
                body(16.sp, MaterialTheme.colorScheme.onSurfaceVariant),
                maxLines = 3,
            )
            Spacer(Modifier.height(16.dp))
            GhostButton(stringResource(R.string.action_close), onDismiss, glyph = Glyph.Close)
        }
    }
}
