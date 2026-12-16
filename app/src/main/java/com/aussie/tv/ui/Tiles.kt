package com.aussie.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aussie.tv.R
import com.aussie.tv.data.AppEntry
import com.aussie.tv.data.Channel
import com.aussie.tv.data.DayForecast
import com.aussie.tv.data.DebridItem
import com.aussie.tv.data.bytesLabel
import com.aussie.tv.data.durationLabel
import com.aussie.tv.data.toImageBitmap
import com.aussie.tv.data.weatherText

/**
 * Station plate: the playlist logo on a dark card, the way a real TV lists its
 * channels. Used by the guide column, the live wall and every channel tile, so
 * a channel looks the same wherever it appears.
 */
@Composable
fun ChannelLogo(
    channel: Channel,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(Radii.md),
) {
    // One shared plate, painted by RemoteImage from the theme palette, so a
    // station looks the same here, in the guide and on the live wall.
    val set = ChannelLogoState.current
    val logosReady = TvLogos.ready
    val own = set.overrides[channel.id]
    val panel = set.forChannel(channel)
    // The viewer's own choice wins; otherwise a real index logo replaces the
    // country-flag artwork some panels ship.
    val real = remember(channel.id, channel.name, own, logosReady) {
        if (own != null || !logosReady) null else TvLogos.logoFor(channel)
    }
    // A flag is worse than initials: it names a country, not a station.
    val flag = remember(own, panel) { own == null && TvLogos.isFlag(panel) }
    val primary = real ?: panel.takeUnless { flag }
    Box(modifier.clip(shape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)) {
        RemoteImage(
            primary,
            channel.name,
            Modifier.fillMaxSize(),
            ContentScale.Fit,
            fallbackUrl = if (real != null && !flag && panel != real) panel else null,
        )
    }
}

@Composable
fun ChannelTile(
    channel: Channel,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Focusable(
        modifier = modifier,
        shape = RoundedCornerShape(Radii.lg),
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.prominent,
        onClick = onClick,
    ) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                ChannelLogo(channel, Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.35f to Color.Transparent,
                            1f to MaterialTheme.colorScheme.background.copy(alpha = 0.78f),
                        )
                    )
                )
                LocalLiveBugs.current[channel.id]?.let { bug ->
                    BroadcastBug(
                        bug,
                        BugSize.Small,
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp),
                        fill = true,
                    )
                }
            }
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Txt(channel.name, cond(18.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp), maxLines = 1)
                Spacer(Modifier.height(3.dp))
                Txt(channel.group.uppercase(), labelCaps(10.sp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f), 1.4.sp), maxLines = 1)
            }
        }
    }
}

/**
 * Live tab card: the channel plate carries what is on now, the progress bar
 * shows how much is left, and the caption names the station. The guide is
 * optional, so a playlist with no EPG falls back to the group name.
 */
@Composable
fun LiveChannelCard(
    channel: Channel,
    now: com.aussie.tv.data.Program?,
    nowMs: Long,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onFocus: ((Boolean) -> Unit)? = null,
    favourite: Boolean = false,
) {
    Focusable(
        modifier = modifier,
        shape = RoundedCornerShape(Radii.lg),
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        background = MaterialTheme.colorScheme.surfaceContainer,
        scaleTo = FocusScale.prominent,
        onFocus = onFocus,
        onClick = onClick,
    ) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                ChannelLogo(channel, Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.40f to Color.Transparent,
                            1f to MaterialTheme.colorScheme.background.copy(alpha = 0.92f),
                        )
                    )
                )
                Row(
                    Modifier.align(Alignment.TopStart).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.error)
                    )
                    Spacer(Modifier.width(6.dp))
                    Txt(stringResource(R.string.live_badge_live), labelCaps(10.sp, MaterialTheme.colorScheme.onSurface, 1.2.sp), maxLines = 1)
                    if (favourite) {
                        Spacer(Modifier.width(6.dp))
                        Txt("\u2605", cond(11.sp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f), 0.sp), maxLines = 1)
                    }
                }
                Txt(
                    channel.group.uppercase().take(14),
                    labelCaps(10.sp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f), 1.4.sp),
                    modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
                    maxLines = 1,
                )
                val bug = LocalLiveBugs.current[channel.id]
                if (bug != null) {
                    // A live game shows its scorebug in place of the programme band.
                    BroadcastBug(
                        bug,
                        BugSize.Small,
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                        fill = true,
                    )
                } else if (now != null) {
                    // The programme sits on a solid band. Type never covers the logo.
                    Box(
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(30.dp)
                            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.88f)),
                    ) {
                        Row(
                            Modifier.fillMaxSize().padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Txt(
                                com.aussie.tv.data.hhmm(now.start),
                                labelCaps(10.sp, MaterialTheme.colorScheme.onSurfaceVariant, 0.6.sp),
                                maxLines = 1,
                            )
                            Spacer(Modifier.width(8.dp))
                            Txt(
                                now.title,
                                cond(12.sp, MaterialTheme.colorScheme.onSurface, 0.2.sp),
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                            )
                        }
                    }
                    val fraction = ((nowMs - now.start).toFloat() / (now.stop - now.start).coerceAtLeast(1L).toFloat())
                        .coerceIn(0f, 1f)
                    Box(
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(3.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Box(Modifier.fillMaxWidth(fraction).height(3.dp).background(MaterialTheme.colorScheme.accentStrong))
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
                Txt(channel.name, cond(16.sp, MaterialTheme.colorScheme.onSurface, 0.8.sp), maxLines = 1)
                Spacer(Modifier.height(2.dp))
                Txt(
                    if (now != null) {
                        val left = ((now.stop - nowMs) / 60_000L).coerceAtLeast(1L)
                        "${channel.group.uppercase()}  -  ${stringResource(R.string.live_minutes_left, left)}"
                    } else {
                        channel.group.uppercase()
                    },
                    labelCaps(10.sp, MaterialTheme.colorScheme.muted, 1.4.sp),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun MovieTile(
    channel: Channel,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Focusable(
        modifier = modifier,
        shape = RoundedCornerShape(Radii.lg),
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.prominent,
        onClick = onClick,
    ) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                ChannelLogo(channel, Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.45f to Color.Transparent,
                            1f to MaterialTheme.colorScheme.background.copy(alpha = 0.90f),
                        )
                    )
                )
                Box(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                    Chip("Movie", MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
                Txt(channel.name, cond(17.sp, MaterialTheme.colorScheme.onSurface, 0.8.sp), maxLines = 1)
                Spacer(Modifier.height(3.dp))
                Txt(channel.group.uppercase(), labelCaps(10.sp, MaterialTheme.colorScheme.muted, 1.4.sp), maxLines = 1)
            }
        }
    }
}

@Composable
fun DebridTile(
    item: DebridItem,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Focusable(
        modifier = modifier.height(196.dp),
        shape = RoundedCornerShape(Radii.lg),
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.chip,
        onClick = onClick,
    ) {
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.surfaceContainer)))) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp),
            ) {
                val providerLabel = when (item.provider) {
                    "rd" -> "Real-Debrid"
                    "pm" -> "Premiumize"
                    else -> "TorBox"
                }
                Chip(providerLabel, MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Txt(item.title, display(20.sp, MaterialTheme.colorScheme.onSurface, 0.2.sp), maxLines = 3)
                Column {
                    Txt(bytesLabel(item.bytes), cond(13.sp, MaterialTheme.colorScheme.onSurfaceVariant, 0.6.sp), maxLines = 1)
                    Spacer(Modifier.height(6.dp))
                    Txt(item.status.replace('_', ' ').uppercase(), labelCaps(10.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.2.sp), maxLines = 1)
                }
            }
        }
    }
}

private val appIconCache = android.util.LruCache<String, androidx.compose.ui.graphics.ImageBitmap>(128)

@Composable
fun AppTile(
    entry: AppEntry,
    modifier: Modifier = Modifier,
    badge: String? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Focusable(
        modifier = modifier.height(142.dp),
        shape = RoundedCornerShape(Radii.lg),
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.card,
        onLongClick = onLongClick,
        onClick = onClick,
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                val icon = entry.icon
                // The icon plate is fixed, so names of different lengths keep the
                // icons on one line and the grid reads as a single sheet of marks.
                val bitmap = androidx.compose.runtime.remember(entry.packageName, icon) {
                    if (icon == null) null
                    else {
                        val iconKey = "${entry.packageName}@${System.identityHashCode(icon)}"
                        appIconCache.get(iconKey) ?: runCatching { icon.toImageBitmap(144) }.getOrNull()?.also {
                            appIconCache.put(iconKey, it)
                        }
                    }
                }
                if (bitmap != null) {
                    androidx.compose.foundation.Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        modifier = Modifier.size(60.dp),
                    )
                } else {
                    GlyphIcon(Glyph.Apps, 46.dp, MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(12.dp))
                Txt(
                    entry.label,
                    cond(15.sp, MaterialTheme.colorScheme.onSurface, 0.8.sp),
                    maxLines = 2,
                    align = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
            if (!badge.isNullOrBlank()) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(7.dp)
                        .clip(RoundedCornerShape(Radii.pill))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f))
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), RoundedCornerShape(Radii.pill))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Txt(badge, labelCaps(8.sp, MaterialTheme.colorScheme.primary, 1.sp), maxLines = 1)
                }
            }
        }
    }
}

/**
 * Folder tile for the App Library: 2x2 mini-icon mosaic, folder name, and app count badge.
 */
@Composable
fun FolderTile(
    folder: com.aussie.tv.data.AppFolder,
    entries: List<AppEntry>,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Focusable(
        modifier = modifier.height(142.dp),
        shape = RoundedCornerShape(Radii.lg),
        baseBorder = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.card,
        onLongClick = onLongClick,
        onClick = onClick,
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    Modifier
                        .size(60.dp)
                        .clip(RoundedCornerShape(Radii.md))
                        .background(MaterialTheme.colorScheme.outlineVariant)
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(Radii.md))
                        .padding(6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val preview = entries.take(4)
                    if (preview.isEmpty()) {
                        GlyphIcon(Glyph.Folder, 28.dp, MaterialTheme.colorScheme.primary)
                    } else {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            preview.chunked(2).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    row.forEach { app ->
                                        val bmp = androidx.compose.runtime.remember(app.packageName, app.icon) {
                                            val icon = app.icon ?: return@remember null
                                            val iconKey = "${app.packageName}@${System.identityHashCode(icon)}"
                                            appIconCache.get(iconKey) ?: runCatching { icon.toImageBitmap(144) }.getOrNull()?.also {
                                                appIconCache.put(iconKey, it)
                                            }
                                        }
                                        if (bmp != null) {
                                            androidx.compose.foundation.Image(
                                                bitmap = bmp,
                                                contentDescription = null,
                                                modifier = Modifier.size(20.dp).clip(RoundedCornerShape(Radii.xs)),
                                            )
                                        } else {
                                            GlyphIcon(Glyph.Apps, 18.dp, MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Txt(
                    folder.name,
                    cond(15.sp, MaterialTheme.colorScheme.onSurface, 0.8.sp),
                    maxLines = 2,
                    align = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(7.dp)
                    .clip(RoundedCornerShape(Radii.pill))
                    .background(MaterialTheme.colorScheme.outline)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Txt("${entries.size}", digits(11.sp, MaterialTheme.colorScheme.onSurface), maxLines = 1)
            }
        }
    }
}

@Composable
fun DayTile(day: DayForecast, isToday: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(Radii.md))
            .background(if (isToday) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.background.copy(alpha = 0.30f))
            .padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Txt(day.label, labelCaps(11.sp, if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.muted, 1.6.sp), maxLines = 1)
        Spacer(Modifier.height(10.dp))
        WeatherGlyph(day.code, 34.dp, if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(10.dp))
        Txt("${day.max}\u00B0C", cond(20.sp, MaterialTheme.colorScheme.onSurface, 1.sp), maxLines = 1)
        Txt("${day.min}\u00B0C", cond(13.sp, MaterialTheme.colorScheme.muted, 1.sp), maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Txt(weatherText(day.code).uppercase(), labelCaps(10.sp, MaterialTheme.colorScheme.muted, 0.8.sp), maxLines = 1)
    }
}
