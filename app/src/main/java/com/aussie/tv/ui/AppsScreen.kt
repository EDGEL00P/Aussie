package com.aussie.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aussie.tv.R
import com.aussie.tv.data.AppEntry
import com.aussie.tv.data.AppFolder
import com.aussie.tv.data.AppShelfCodec
import com.aussie.tv.data.AppShelfStore
import com.aussie.tv.data.AppState
import com.aussie.tv.data.AppsRepository
import com.aussie.tv.data.RecentAppsRepository
import kotlinx.coroutines.launch

/** The two panes of the merged tab. Weather is no longer its own tab. */
enum class AppsPane(val label: String) { Apps("apps"), Weather("weather") }

/** One app cell: wide enough for a two-word name at 15 sp from the couch. */
private val TILE_MIN_WIDTH = TvLayout.shelfTileMinWidth

/**
 * The app library: pane switch, folder/hidden/recents/refresh actions, search,
 * folder tiles and customizable app tiles (pin to Home, rename, reorder, hide,
 * folders, and App Info via Menu or long-press OK).
 */
@Composable
fun AppsScreen(
    state: AppState,
    modifier: Modifier = Modifier,
    pane: AppsPane = AppsPane.Apps,
    focusTick: Int = 0,
    onOpenRecents: () -> Unit = {},
    onPane: (AppsPane) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shelf by AppShelfStore.state.collectAsState()
    LaunchedEffect(Unit) { AppShelfStore.ensureLoaded(context) }

    var query by remember { mutableStateOf("") }
    var showHidden by remember { mutableStateOf(false) }
    var menuApp by remember { mutableStateOf<AppEntry?>(null) }
    var renameApp by remember { mutableStateOf<AppEntry?>(null) }
    var folderPickApp by remember { mutableStateOf<AppEntry?>(null) }
    var openFolderId by remember { mutableStateOf<String?>(null) }
    var menuFolder by remember { mutableStateOf<AppFolder?>(null) }
    var renameFolder by remember { mutableStateOf<AppFolder?>(null) }
    var addAppsFolderId by remember { mutableStateOf<String?>(null) }
    var createFolderOpen by remember { mutableStateOf(false) }
    var createFolderSeedPkg by remember { mutableStateOf<String?>(null) }

    val paneFocus = remember { FocusRequester() }
    val searching = query.isNotBlank()

    // When searching, search across all visible (including foldered) apps; otherwise hide foldered ones into their folder tiles.
    val effective = remember(state.apps, shelf, showHidden, searching) {
        shelf.effectiveApps(
            installed = state.apps,
            includeHidden = showHidden,
            excludeFoldered = !searching,
        )
    }
    val filtered = remember(effective, query) { AppsRepository.search(effective, query) }
    val visibleOrder = remember(effective) { effective.map { it.packageName } }
    val hiddenCount = remember(state.apps, shelf) {
        state.apps.count { shelf.isHidden(it.packageName) }
    }
    val openFolder = remember(shelf.folders, openFolderId) {
        shelf.folders.firstOrNull { it.id == openFolderId }
    }

    fun rescan() {
        scope.launch { state.refreshApps() }
    }

    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = TabBarHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PaneSwitch(pane, focusTick, paneFocus, onPane)
            Spacer(Modifier.weight(1f))
            GhostButton(
                stringResource(R.string.apps_new_folder),
                {
                    createFolderSeedPkg = null
                    createFolderOpen = true
                },
                glyph = Glyph.Folder,
            )
            if (hiddenCount > 0) {
                GhostButton(
                    "${stringResource(R.string.apps_show_hidden)} ($hiddenCount)",
                    { showHidden = !showHidden },
                    glyph = if (showHidden) Glyph.ToggleOn else Glyph.ToggleOff,
                )
            }
            GhostButton(
                stringResource(R.string.recents_title),
                onOpenRecents,
                glyph = Glyph.Layers,
            )
            GhostButton(
                stringResource(R.string.action_refresh),
                { rescan() },
                glyph = Glyph.Refresh,
            )
        }

        Spacer(Modifier.height(TvLayout.contentTopGap))
        Row(Modifier.fillMaxWidth().height(22.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt("01", cond(12.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
            Spacer(Modifier.width(Space.xs))
            Box(Modifier.width(2.dp).height(12.dp).background(MaterialTheme.colorScheme.primary))
            Spacer(Modifier.width(Space.sm))
            Txt(stringResource(R.string.apps_section_title).uppercase(), cond(16.sp, MaterialTheme.colorScheme.onSurface, 2.8.sp), maxLines = 1)
            Spacer(Modifier.width(Space.md))
            Hairline(Modifier.weight(1f))
            Spacer(Modifier.width(Space.sm))
            Txt(
                when {
                    state.apps.isEmpty() -> "SCANNING"
                    query.isBlank() -> "${state.apps.size} INSTALLED"
                    else -> "${filtered.size} OF ${state.apps.size}"
                },
                labelCaps(10.sp, MaterialTheme.colorScheme.muted, 1.6.sp),
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(4.dp))

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            SearchField(
                query = query,
                onQueryChange = { query = it },
                hint = stringResource(R.string.action_search_apps),
                modifier = Modifier.fillMaxWidth(0.50f).widthIn(min = 320.dp, max = 480.dp),
            )
            Txt(
                stringResource(R.string.apps_folder_hint),
                body(11.sp, MaterialTheme.colorScheme.muted),
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(4.dp))

        if (state.apps.isEmpty()) {
            EmptyPanel(
                title = stringResource(R.string.apps_empty_title),
                message = stringResource(R.string.apps_empty_body),
                action = stringResource(R.string.action_refresh),
                onAction = { rescan() },
            )
        } else if (filtered.isEmpty() && (searching || shelf.folders.isEmpty())) {
            EmptyPanel(
                title = stringResource(R.string.apps_no_match_title),
                message = stringResource(R.string.apps_no_match_body, state.apps.size),
                action = stringResource(R.string.action_clear_search),
                onAction = { query = "" },
            )
        } else {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val columns = (maxWidth / TILE_MIN_WIDTH).toInt().coerceIn(4, 7)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = Space.xs, end = Space.xs, top = Space.xs, bottom = TvLayout.shelfEndPadding),
                    horizontalArrangement = Arrangement.spacedBy(TvLayout.shelfDenseGap),
                    verticalArrangement = Arrangement.spacedBy(TvLayout.shelfDenseGap),
                ) {
                    if (!searching) {
                        items(shelf.folders.distinctBy { it.id }, key = { "folder:${it.id}" }) { folder ->
                            val entries = remember(folder, state.apps, shelf.customLabels) {
                                shelf.folderEntries(folder, state.apps)
                            }
                            FolderTile(
                                folder = folder,
                                entries = entries,
                                modifier = Modifier.fillMaxWidth(),
                                onLongClick = { menuFolder = folder },
                                onClick = { openFolderId = folder.id },
                            )
                        }
                    }
                    items(filtered, key = { it.packageName }) { entry ->
                        val badge = when {
                            shelf.isHidden(entry.packageName) -> "HIDDEN"
                            shelf.isPinned(entry.packageName) -> "HOME"
                            else -> null
                        }
                        AppTile(
                            entry = entry,
                            modifier = Modifier.fillMaxWidth(),
                            badge = badge,
                            onLongClick = { menuApp = entry },
                        ) {
                            AppsRepository.launch(state.context, entry)
                        }
                    }
                }
            }
        }
    }

    // Tile Context Menu for an app
    menuApp?.let { target ->
        val pinned = shelf.isPinned(target.packageName)
        val hidden = shelf.isHidden(target.packageName)
        val hasCustomName = !shelf.customLabels[target.packageName].isNullOrBlank()
        val idx = visibleOrder.indexOf(target.packageName)
        DialogFrame(onDismiss = { menuApp = null }, width = 500.dp, scroll = true) {
            Txt(target.label, display(22.sp), maxLines = 1)
            Spacer(Modifier.height(3.dp))
            Txt(target.packageName, body(12.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
            Spacer(Modifier.height(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(
                    stringResource(R.string.action_open),
                    {
                        menuApp = null
                        AppsRepository.launch(state.context, target)
                    },
                    Modifier.fillMaxWidth(),
                    glyph = Glyph.Play,
                )
                GhostButton(
                    stringResource(if (pinned) R.string.tile_unpin_home else R.string.tile_pin_home),
                    {
                        AppShelfStore.update(context) { AppShelfCodec.togglePinned(it, target.packageName) }
                        menuApp = null
                    },
                    Modifier.fillMaxWidth(),
                    glyph = Glyph.Home,
                )
                GhostButton(
                    stringResource(R.string.tile_rename),
                    {
                        menuApp = null
                        renameApp = target
                    },
                    Modifier.fillMaxWidth(),
                    glyph = Glyph.Options,
                )
                if (hasCustomName) {
                    GhostButton(
                        stringResource(R.string.tile_reset_name),
                        {
                            AppShelfStore.update(context) { AppShelfCodec.setLabel(it, target.packageName, "") }
                            menuApp = null
                        },
                        Modifier.fillMaxWidth(),
                        glyph = Glyph.Restart,
                    )
                }
                if (idx > 0) {
                    GhostButton(
                        stringResource(R.string.tile_move_left),
                        {
                            AppShelfStore.update(context) { AppShelfCodec.moveApp(it, target.packageName, -1, visibleOrder) }
                            menuApp = null
                        },
                        Modifier.fillMaxWidth(),
                        glyph = Glyph.ChevronLeft,
                    )
                }
                if (idx >= 0 && idx < visibleOrder.lastIndex) {
                    GhostButton(
                        stringResource(R.string.tile_move_right),
                        {
                            AppShelfStore.update(context) { AppShelfCodec.moveApp(it, target.packageName, 1, visibleOrder) }
                            menuApp = null
                        },
                        Modifier.fillMaxWidth(),
                        glyph = Glyph.ChevronRight,
                    )
                }
                GhostButton(
                    stringResource(R.string.tile_add_to_folder),
                    {
                        menuApp = null
                        folderPickApp = target
                    },
                    Modifier.fillMaxWidth(),
                    glyph = Glyph.Folder,
                )
                GhostButton(
                    stringResource(if (hidden) R.string.tile_unhide else R.string.tile_hide),
                    {
                        AppShelfStore.update(context) { AppShelfCodec.toggleHidden(it, target.packageName) }
                        menuApp = null
                    },
                    Modifier.fillMaxWidth(),
                    glyph = if (hidden) Glyph.ToggleOn else Glyph.ToggleOff,
                )
                GhostButton(
                    stringResource(R.string.tile_app_info),
                    {
                        menuApp = null
                        RecentAppsRepository.openAppInfo(context, target.packageName)
                    },
                    Modifier.fillMaxWidth(),
                    glyph = Glyph.Info,
                )
            }
        }
    }

    // Rename app dialog
    renameApp?.let { target ->
        TextInputDialog(
            title = stringResource(R.string.tile_rename),
            hint = target.label,
            initial = target.label,
            onDismiss = { renameApp = null },
        ) { nextName ->
            AppShelfStore.update(context) { AppShelfCodec.setLabel(it, target.packageName, nextName) }
            renameApp = null
        }
    }

    // Pick folder for an app
    folderPickApp?.let { target ->
        DialogFrame(onDismiss = { folderPickApp = null }, width = 520.dp, scroll = true) {
            Txt(stringResource(R.string.tile_add_to_folder), display(22.sp), maxLines = 1)
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shelf.folders.forEach { folder ->
                    val inside = target.packageName in folder.packages
                    GhostButton(
                        text = if (inside) "${folder.name}  (✓)" else folder.name,
                        onClick = {
                            AppShelfStore.update(context) {
                                if (inside) AppShelfCodec.removeFromFolder(it, folder.id, target.packageName)
                                else AppShelfCodec.addToFolder(it, folder.id, target.packageName)
                            }
                            folderPickApp = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        glyph = Glyph.Folder,
                    )
                }
                PrimaryButton(
                    stringResource(R.string.apps_new_folder),
                    {
                        createFolderSeedPkg = target.packageName
                        folderPickApp = null
                        createFolderOpen = true
                    },
                    Modifier.fillMaxWidth(),
                    glyph = Glyph.Plus,
                )
            }
        }
    }

    // Create folder dialog
    if (createFolderOpen) {
        TextInputDialog(
            title = stringResource(R.string.apps_new_folder),
            hint = "Streaming, Games, Utilities...",
            initial = "",
            onDismiss = {
                createFolderOpen = false
                createFolderSeedPkg = null
            },
        ) { name ->
            val seed = createFolderSeedPkg
            AppShelfStore.update(context) {
                AppShelfCodec.createFolder(it, name, listOfNotNull(seed))
            }
            createFolderOpen = false
            createFolderSeedPkg = null
        }
    }

    // Folder context menu
    menuFolder?.let { folder ->
        DialogFrame(onDismiss = { menuFolder = null }, width = 460.dp) {
            Txt(folder.name, display(22.sp), maxLines = 1)
            Spacer(Modifier.height(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(
                    stringResource(R.string.action_open),
                    {
                        menuFolder = null
                        openFolderId = folder.id
                    },
                    Modifier.fillMaxWidth(),
                    glyph = Glyph.Folder,
                )
                GhostButton(
                    stringResource(R.string.folder_add_apps),
                    {
                        menuFolder = null
                        addAppsFolderId = folder.id
                    },
                    Modifier.fillMaxWidth(),
                    glyph = Glyph.Plus,
                )
                GhostButton(
                    stringResource(R.string.tile_rename),
                    {
                        menuFolder = null
                        renameFolder = folder
                    },
                    Modifier.fillMaxWidth(),
                    glyph = Glyph.Options,
                )
                GhostButton(
                    stringResource(R.string.folder_dissolve),
                    {
                        AppShelfStore.update(context) { AppShelfCodec.deleteFolder(it, folder.id) }
                        if (openFolderId == folder.id) openFolderId = null
                        menuFolder = null
                    },
                    Modifier.fillMaxWidth(),
                    glyph = Glyph.Close,
                )
            }
        }
    }

    // Rename folder dialog
    renameFolder?.let { folder ->
        TextInputDialog(
            title = stringResource(R.string.tile_rename),
            hint = folder.name,
            initial = folder.name,
            onDismiss = { renameFolder = null },
        ) { nextName ->
            AppShelfStore.update(context) { AppShelfCodec.renameFolder(it, folder.id, nextName) }
            renameFolder = null
        }
    }

    // Open folder view
    openFolder?.let { folder ->
        val entries = remember(folder, state.apps, shelf.customLabels) {
            shelf.folderEntries(folder, state.apps)
        }
        var folderAppMenu by remember(folder.id) { mutableStateOf<AppEntry?>(null) }
        DialogFrame(onDismiss = { openFolderId = null }, width = 760.dp) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt(folder.name, display(24.sp), modifier = Modifier.weight(1f), maxLines = 1)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostButton(
                        stringResource(R.string.folder_add_apps),
                        { addAppsFolderId = folder.id },
                        glyph = Glyph.Plus,
                    )
                    GhostButton(stringResource(R.string.action_close), { openFolderId = null }, glyph = Glyph.Close)
                }
            }
            Spacer(Modifier.height(14.dp))
            if (entries.isEmpty()) {
                EmptyPanel(
                    title = folder.name,
                    message = stringResource(R.string.folder_empty),
                    action = stringResource(R.string.folder_add_apps),
                    onAction = { addAppsFolderId = folder.id },
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                    contentPadding = PaddingValues(horizontal = Space.xs, vertical = Space.xs),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(entries, key = { it.packageName }) { app ->
                        AppTile(
                            entry = app,
                            modifier = Modifier.fillMaxWidth(),
                            onLongClick = { folderAppMenu = app },
                        ) {
                            openFolderId = null
                            AppsRepository.launch(state.context, app)
                        }
                    }
                }
            }
        }
        folderAppMenu?.let { app ->
            DialogFrame(onDismiss = { folderAppMenu = null }, width = 440.dp) {
                Txt(app.label, display(20.sp), maxLines = 1)
                Spacer(Modifier.height(12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(
                        stringResource(R.string.action_open),
                        {
                            folderAppMenu = null
                            openFolderId = null
                            AppsRepository.launch(state.context, app)
                        },
                        Modifier.fillMaxWidth(),
                        glyph = Glyph.Play,
                    )
                    GhostButton(
                        stringResource(R.string.tile_remove_from_folder),
                        {
                            AppShelfStore.update(context) { AppShelfCodec.removeFromFolder(it, folder.id, app.packageName) }
                            folderAppMenu = null
                        },
                        Modifier.fillMaxWidth(),
                        glyph = Glyph.Close,
                    )
                }
            }
        }
    }

    // Add/toggle apps inside a folder
    addAppsFolderId?.let { fid ->
        val folder = shelf.folders.firstOrNull { it.id == fid }
        if (folder != null) {
            val all = remember(state.apps, shelf.customLabels) {
                shelf.effectiveApps(state.apps, includeHidden = true, excludeFoldered = false)
            }
            DialogFrame(onDismiss = { addAppsFolderId = null }, width = 560.dp, scroll = true) {
                Txt("${stringResource(R.string.folder_add_apps)} — ${folder.name}", display(20.sp), maxLines = 1)
                Spacer(Modifier.height(12.dp))
                Column(
                    Modifier.padding(horizontal = Space.xs, vertical = Space.xxs),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    all.forEach { app ->
                        val inside = app.packageName in folder.packages
                        Focusable(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(Radii.sm),
                            focusBorder = MaterialTheme.colorScheme.focus,
                            scaleTo = FocusScale.row,
                            onClick = {
                                AppShelfStore.update(context) {
                                    if (inside) AppShelfCodec.removeFromFolder(it, folder.id, app.packageName)
                                    else AppShelfCodec.addToFolder(it, folder.id, app.packageName)
                                }
                            },
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Txt(app.label, body(15.sp, MaterialTheme.colorScheme.onSurface), modifier = Modifier.weight(1f), maxLines = 1)
                                GlyphIcon(
                                    if (inside) Glyph.CheckCircle else Glyph.Plus,
                                    18.dp,
                                    if (inside) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.muted,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                GhostButton(stringResource(R.string.action_close), { addAppsFolderId = null }, glyph = Glyph.Close)
            }
        }
    }
}

/**
 * The APPS | WEATHER switch that heads both panes. One tab keeps the bar to
 * seven labels, and the switch is the only way between the grid and the sky.
 * A pane swap rebuilds this node, so focusTick puts the ring back on the chip
 * the viewer pressed.
 */
@Composable
internal fun PaneSwitch(
    pane: AppsPane,
    focusTick: Int = 0,
    requester: FocusRequester? = null,
    onPane: (AppsPane) -> Unit,
) {
    val own = remember { FocusRequester() }
    val chipFocus = requester ?: own
    FocusReturn(focusTick, chipFocus, 60)
    val appsLabel = stringResource(R.string.apps_pane_apps)
    val weatherLabel = stringResource(R.string.apps_pane_weather)
    Row(
        Modifier
            .height(42.dp)
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.42f), RoundedCornerShape(Radii.md))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppsPane.entries.forEach { entry ->
            PaneChip(
                text = if (entry == AppsPane.Apps) appsLabel else weatherLabel,
                selected = pane == entry,
                requester = if (pane == entry) chipFocus else null,
                onClick = { onPane(entry) },
            )
        }
    }
}

/** One chip of the pane switch: a thin outline when selected, cream when focused. */
@Composable
private fun PaneChip(
    text: String,
    selected: Boolean,
    requester: FocusRequester?,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val base = Modifier.height(36.dp).widthIn(min = 96.dp)
    Focusable(
        modifier = if (requester != null) base.focusRequester(requester) else base,
        shape = RoundedCornerShape(Radii.sm),
        baseBorder = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else Color.Transparent,
        focusBorder = Color.Transparent,
        background = when {
            focused -> MaterialTheme.colorScheme.focus
            selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.20f)
            else -> Color.Transparent
        },
        scaleTo = FocusScale.chip,
        onFocus = { focused = it },
        onClick = onClick,
    ) {
        Box(
            Modifier.fillMaxHeight().padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Txt(
                text.uppercase(),
                labelCaps(11.sp, if (focused) MaterialTheme.colorScheme.onPrimary else if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, 2.sp),
                maxLines = 1,
            )
        }
    }
}
