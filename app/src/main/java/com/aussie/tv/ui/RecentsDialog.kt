package com.aussie.tv.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aussie.tv.R
import com.aussie.tv.data.AppEntry
import com.aussie.tv.data.AppsRepository
import com.aussie.tv.data.RecentAppItem
import com.aussie.tv.data.RecentAppsRepository
import com.aussie.tv.data.toImageBitmap

/**
 * Apple TV-style Recents App Switcher overlay.
 *
 * Uses Android's [UsageStatsManager] when Usage Access is granted (or AUSSIE's
 * launch timestamps otherwise), and lets the viewer switch to, inspect, or
 * close background apps.
 */
@Composable
fun RecentsDialog(
    installedApps: List<AppEntry>,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var items by remember { mutableStateOf<List<RecentAppItem>>(emptyList()) }
    var hasUsage by remember { mutableStateOf(RecentAppsRepository.hasUsageAccess(context)) }
    var selected by remember { mutableStateOf<RecentAppItem?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val firstFocus = remember { FocusRequester() }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var resumeTick by remember { mutableStateOf(0) }
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(installedApps, resumeTick) {
        hasUsage = RecentAppsRepository.hasUsageAccess(context)
        items = RecentAppsRepository.recent(context, installedApps)
    }

    DialogFrame(onDismiss = onDismiss, width = 880.dp) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Txt(
                    stringResource(R.string.recents_title).uppercase(),
                    labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.4.sp),
                    maxLines = 1,
                )
                Spacer(Modifier.height(4.dp))
                Txt(
                    if (hasUsage) stringResource(R.string.recents_subtitle_system)
                    else stringResource(R.string.recents_subtitle_local),
                    body(13.sp, MaterialTheme.colorScheme.onSurfaceVariant),
                    maxLines = 1,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!hasUsage) {
                    GhostButton(
                        stringResource(R.string.recents_grant_usage),
                        { RecentAppsRepository.openUsageAccessSettings(context) },
                        glyph = Glyph.Options,
                    )
                }
                GhostButton(stringResource(R.string.action_close), onDismiss, glyph = Glyph.Close)
            }
        }

        Spacer(Modifier.height(16.dp))

        if (items.isEmpty()) {
            EmptyPanel(
                title = stringResource(R.string.recents_empty_title),
                message = stringResource(R.string.recents_empty_body),
            )
        } else {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = Space.xs, vertical = Space.xs),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(items, key = { it.entry.packageName }) { item ->
                    val isFirst = items.firstOrNull()?.entry?.packageName == item.entry.packageName
                    RecentAppCard(
                        item = item,
                        modifier = if (isFirst) Modifier.focusRequester(firstFocus) else Modifier,
                        onOpen = {
                            onDismiss()
                            AppsRepository.launch(context, item.entry)
                        },
                        onMenu = { selected = item },
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt(
                    notice ?: stringResource(R.string.recents_hint),
                    body(12.sp, MaterialTheme.colorScheme.muted),
                    maxLines = 1,
                )
                Txt(
                    "${items.size}",
                    digits(12.sp, MaterialTheme.colorScheme.muted),
                    maxLines = 1,
                )
            }
        }
    }

    LaunchedEffect(items.firstOrNull()?.entry?.packageName, selected == null) {
        if (items.isNotEmpty() && selected == null) {
            kotlinx.coroutines.delay(80)
            runCatching { firstFocus.requestFocus() }
        }
    }

    selected?.let { chosen ->
        DialogFrame(onDismiss = { selected = null }, width = 460.dp) {
            Txt(chosen.entry.label, display(22.sp), maxLines = 1)
            Spacer(Modifier.height(4.dp))
            Txt(chosen.entry.packageName, body(12.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
            Spacer(Modifier.height(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(
                    stringResource(R.string.action_open),
                    {
                        selected = null
                        onDismiss()
                        AppsRepository.launch(context, chosen.entry)
                    },
                    Modifier.fillMaxWidth(),
                    glyph = Glyph.Play,
                )
                GhostButton(
                    stringResource(R.string.recents_close_bg),
                    {
                        val ok = RecentAppsRepository.closeBackgroundApp(context, chosen.entry.packageName)
                        notice = if (ok) "Closed background processes for ${chosen.entry.label}." else "Could not close ${chosen.entry.label}."
                        items = items.filterNot { it.entry.packageName == chosen.entry.packageName }
                        selected = null
                    },
                    Modifier.fillMaxWidth(),
                    glyph = Glyph.Close,
                )
                GhostButton(
                    stringResource(R.string.tile_app_info),
                    {
                        selected = null
                        RecentAppsRepository.openAppInfo(context, chosen.entry.packageName)
                    },
                    Modifier.fillMaxWidth(),
                    glyph = Glyph.Info,
                )
            }
        }
    }
}

@Composable
private fun RecentAppCard(
    item: RecentAppItem,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onMenu: () -> Unit,
) {
    val bannerBmp = remember(item.entry.packageName, item.entry.banner) {
        item.entry.banner?.let { runCatching { it.toImageBitmap(320, 180) }.getOrNull() }
    }
    val iconBmp = remember(item.entry.packageName, item.entry.icon, bannerBmp != null) {
        if (bannerBmp != null) null
        else item.entry.icon?.let { runCatching { it.toImageBitmap(128) }.getOrNull() }
    }
    Focusable(
        modifier = modifier.width(210.dp).height(166.dp),
        shape = RoundedCornerShape(Radii.lg),
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.card,
        onLongClick = onMenu,
        onClick = onOpen,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(106.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (bannerBmp != null) {
                    Image(
                        bitmap = bannerBmp,
                        contentDescription = null,
                        modifier = Modifier.fillMaxWidth().height(106.dp),
                        contentScale = ContentScale.Crop,
                    )
                } else if (iconBmp != null) {
                    Image(
                        bitmap = iconBmp,
                        contentDescription = null,
                        modifier = Modifier.size(56.dp),
                    )
                } else {
                    GlyphIcon(Glyph.Apps, 42.dp, MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Txt(item.entry.label, cond(15.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp), maxLines = 1)
                Spacer(Modifier.height(2.dp))
                Txt(
                    RecentAppsRepository.relativeTime(item.lastUsedMs),
                    labelCaps(10.sp, MaterialTheme.colorScheme.muted, 1.2.sp),
                    maxLines = 1,
                )
            }
        }
    }
}
