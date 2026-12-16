package com.aussie.tv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aussie.tv.R
import com.aussie.tv.data.AppState
import com.aussie.tv.data.Channel
import com.aussie.tv.data.ChannelGuide
import com.aussie.tv.data.canReplay
import com.aussie.tv.data.catchupRequest
import com.aussie.tv.data.EpgRepository
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.Program
import com.aussie.tv.data.Reminder
import androidx.compose.runtime.collectAsState
import com.aussie.tv.data.SettingsStore
import com.aussie.tv.data.SportsEngine
import com.aussie.tv.data.hhmm
import com.aussie.tv.data.toPlayRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Guide laid out the way a real TV guide is: a fixed station column, a
 * half-hour ruler, programme blocks as wide as they are long, a line at the
 * present time, and D-pad moves that keep the clock. Up and Down keep the same
 * time on the next station, Left and Right walk the schedule.
 */
private const val WINDOW_MINUTES = 150L
private const val HALF_HOUR = 30 * 60_000L
/** A hole this long is a block of its own, not a sliver of dead space. */
private const val GAP_MINUTES = 5L

/**
 * The guide's own Back level. The screen that shows the guide holds one and
 * asks it first: [backToNow] returns true when the guide moved a past or future
 * window back to now, so the press is used. It returns false when the guide had
 * nothing to do, and the screen then takes the press itself.
 *
 * The guide keeps no Back handler of its own, so a screen never has two owners
 * for one press.
 */
class GuideBack {
    internal var step: (() -> Boolean)? = null

    fun backToNow(): Boolean = step?.invoke() == true
}
private const val SLOTS = 5
private val CHANNEL_COL = TvLayout.guideChannelCol
private val ROW_HEIGHT = TvLayout.guideRowHeight
/** The strip under the grid: two lines, what the block is and what it is about. */
private val INFO_HEIGHT = Overlay.row

@Composable
fun GuideView(
    state: AppState,
    prefs: Prefs,
    store: SettingsStore,
    channels: List<Channel>,
    modifier: Modifier = Modifier,
    onPlay: (com.aussie.tv.data.PlayRequest) -> Unit,
    sportsOnly: Boolean = false,
    /** See-through guide over the live picture: fewer rows, no backdrop. */
    overlay: Boolean = false,
    maxRows: Int? = null,
    /** The guide's own Back level: the screen that shows it asks this first. */
    back: GuideBack,
) {
    val scope = rememberCoroutineScope()
    val data = state.iptv
    // One load per playlist: a search or a filter never refetches the guide.
    LaunchedEffect(data) {
        if (data != null && data.channels.isNotEmpty()) {
            state.loadGuide(prefs, data, data.channels)
        }
    }

    // The now line and the live progress bars move with the clock.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            nowMs = System.currentTimeMillis()
        }
    }

    val byId = remember(state.guide) { state.guide.associateBy { it.channel.id } }
    val allRows: List<ChannelGuide> = remember(channels, state.guide) {
        channels.mapNotNull { byId[it.id] }.ifEmpty {
            channels.take(24).map { ChannelGuide(it, emptyList()) }
        }
    }
    var rows by remember(allRows, sportsOnly) { mutableStateOf(if (!sportsOnly) allRows else emptyList()) }
    LaunchedEffect(allRows, sportsOnly) {
        rows = if (!sportsOnly) {
            allRows
        } else {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                allRows.filter { entry ->
                    entry.programs.any { SportsEngine.analyze(it).sport != null }
                }
            }
        }
    }
    // Start on a half-hour edge, with half an hour of the past for context.
    // The offset walks the seven days the guide store holds.
    var offsetMinutes by remember { mutableLongStateOf(0L) }
    val baseStart = (nowMs - nowMs % HALF_HOUR) - HALF_HOUR
    val windowStart = baseStart + offsetMinutes * 60_000L
    val windowEnd = windowStart + WINDOW_MINUTES * 60_000L
    val nowFraction =
        ((nowMs - windowStart).toFloat() / (windowEnd - windowStart).toFloat()).coerceIn(0f, 1f)

    // Left walks into the past as far as any shown channel keeps a catch-up archive.
    val archiveMinutes = remember(rows) { (rows.maxOfOrNull { it.channel.archiveDays } ?: 0) * 24 * 60L }
    fun step(delta: Long) {
        offsetMinutes = (offsetMinutes + delta)
            .coerceIn(-maxOf(30L, archiveMinutes), 7 * 24 * 60L - WINDOW_MINUTES - 30L)
    }

    // The screen's Back handler asks here before it leaves the guide: a past or
    // future window goes back to now and the press is used. At now this answers
    // false, so the screen takes the press and steps up one level itself.
    SideEffect {
        back.step = {
            if (offsetMinutes == 0L) {
                false
            } else {
                offsetMinutes = 0L
                true
            }
        }
    }
    DisposableEffect(back) { onDispose { back.step = null } }

    var picked by remember { mutableStateOf<Pair<Channel, Program>?>(null) }
    val reminderVersion by state.reminders.version.collectAsState()
    val reminderKeys = remember(reminderVersion) { state.reminders.all().map { it.key }.toSet() }
    var logoChannel by remember { mutableStateOf<Channel?>(null) }
    var focusedChannel by remember { mutableStateOf<Channel?>(null) }
    var focusedProgram by remember { mutableStateOf<Program?>(null) }
    var guideFocused by remember { mutableStateOf(false) }
    var heldKey by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    // Every guide cell on screen, by cell key. A cell registers while it is
    // composed and leaves when it goes, so the map never grows over a long
    // session and a request can never reach a cell that is gone.
    val live = remember { mutableStateMapOf<String, FocusRequester>() }
    // The cell that should hold the ring but was not composed yet. It registers
    // when its row scrolls in, and this hands it the ring at that moment.
    var pendingFocus by remember { mutableStateOf<String?>(null) }
    val pendingCell = pendingFocus?.let { live[it] }
    LaunchedEffect(pendingFocus, pendingCell) {
        val requester = pendingCell ?: return@LaunchedEffect
        runCatching { requester.requestFocus() }
        pendingFocus = null
    }

    // When opened over live video (or with an active channel), scroll to the watching channel.
    val activeChannelId = state.player?.channelId ?: state.lastLiveChannelId
    var scrolledTo by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(overlay, activeChannelId, rows.size) {
        if (!overlay) scrolledTo = null
        val targetId = activeChannelId ?: return@LaunchedEffect
        if (scrolledTo == targetId) return@LaunchedEffect
        val idx = rows.indexOfFirst { it.channel.id == targetId }
        if (idx >= 0) {
            listState.scrollToItem((idx - 1).coerceAtLeast(0))
            scrolledTo = targetId
        }
    }

    fun visible(entry: ChannelGuide): List<Program> =
        entry.programs.filter { (minOf(it.stop, windowEnd) - maxOf(it.start, windowStart)) >= 60_000L }

    /** The cell of [row] at [anchor]: what is on then, else what follows, else the last. */
    fun cellKey(row: ChannelGuide, anchor: Long): String {
        val blocks = visible(row)
        val hit = blocks.firstOrNull { anchor >= it.start && anchor < it.stop }
            ?: blocks.firstOrNull { it.start >= anchor }
            ?: blocks.lastOrNull()
        return "${row.channel.id}:${hit?.start ?: 0}"
    }

    /**
     * Hands the ring to the cell [key]. A cell that is on screen takes it at
     * once. One that is not composed yet is remembered instead, and the caller
     * brings its row in; the pending effect above gives it the ring then.
     * Returns false in that second case.
     */
    fun focusCell(key: String): Boolean {
        val requester = live[key]
        if (requester == null) {
            pendingFocus = key
            return false
        }
        return runCatching { requester.requestFocus() }.isSuccess
    }

    /**
     * Brings row [index] into the viewport with the smallest jump: a row below
     * the window enters along the bottom edge, so the rows above it stay put.
     * A jump, never an animation, so a run of presses keeps up with the remote.
     */
    suspend fun reveal(index: Int) {
        val info = listState.layoutInfo
        if (info.visibleItemsInfo.any { it.index == index }) return
        val pitch = with(density) { (ROW_HEIGHT + 3.dp).toPx() }
        val perWindow = maxOf(1, ((info.viewportEndOffset - info.viewportStartOffset) / pitch).toInt())
        val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
        val top = if (index > last) index - perWindow + 1 else index
        listState.scrollToItem(top.coerceIn(0, index))
    }

    /**
     * Real guide behaviour: moving up or down holds the clock. Returns false
     * when pressing UP on row 0 so focus naturally leaves the grid to the
     * time ruler / search / top nav bar, and scrolls LazyColumn when the target
     * row is outside the viewport so the viewer can browse every channel.
     */
    fun moveVertically(rowIndex: Int, anchor: Long, up: Boolean): Boolean {
        val target = rowIndex + if (up) -1 else 1
        if (target < 0) return false
        if (target >= rows.size) return true
        if (!focusCell(cellKey(rows[target], anchor))) scope.launch { reveal(target) }
        return true
    }

    // With nothing focused yet, the strip shows what is live on the first station.
    val fallback = remember(rows, nowMs) {
        rows.firstNotNullOfOrNull { entry ->
            entry.programs.firstOrNull { nowMs >= it.start && nowMs < it.stop }
                ?.let { entry.channel to it }
        }
    }
    val focusedCh = focusedChannel
    val focusedProg = focusedProgram
    val info: Pair<Channel, Program>? = if (focusedCh != null && focusedProg != null) {
        focusedCh to focusedProg
    } else {
        fallback
    }

    // A refresh or a window step rebuilds the rows while the ring is on one of
    // them. Put it back on the programme the viewer was on, or on what took its
    // place in the new window, so the remote never jumps to the search. Only an
    // on-screen cell is used: this must never pull the viewer to another row.
    LaunchedEffect(rows, windowStart, guideFocused) {
        val held = heldKey ?: return@LaunchedEffect
        if (!guideFocused) return@LaunchedEffect
        val channelId = held.substringBeforeLast(':')
        val heldStart = held.substringAfterLast(':').toLongOrNull() ?: 0L
        val index = rows.indexOfFirst { it.channel.id == channelId }
        if (index < 0) return@LaunchedEffect
        val anchor = if (heldStart > 0L) heldStart + 1 else windowStart
        if (!focusCell(cellKey(rows[index], anchor))) pendingFocus = null
    }

    // Opened over live video, the ring starts on the watched station, or the first.
    LaunchedEffect(overlay, rows.firstOrNull()?.channel?.id, activeChannelId) {
        if (!overlay) return@LaunchedEffect
        val target = rows.firstOrNull { it.channel.id == activeChannelId } ?: rows.firstOrNull()
            ?: return@LaunchedEffect
        focusCell(cellKey(target, windowStart))
    }

    Column(modifier) {
        if (overlay) {
            Row(
                Modifier.fillMaxWidth().height(Overlay.compactRow),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt(stringResource(R.string.guide_title), labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.4.sp), maxLines = 1)
                Spacer(Modifier.weight(1f))
                Txt(stringResource(R.string.guide_back_hint), cond(10.sp, MaterialTheme.colorScheme.onSurfaceVariant, 2.sp), maxLines = 1)
            }
        }
        // The day steps sit in the ruler's own left cell. A 34 dp toolbar of its own
        // above the ruler cost the guide a third of a station row for two buttons.
        TimeRuler(
            windowStart = windowStart,
            nowMs = nowMs,
            nowFraction = nowFraction,
            label = if (offsetMinutes == 0L) stringResource(R.string.guide_now) else guideDayLabel(windowStart),
            shifted = offsetMinutes != 0L,
            onEarlier = { step(-30) },
            onNow = { offsetMinutes = 0L },
            onLater = { step(30) },
        )
        Spacer(Modifier.height(Space.xxs))
        if (state.guideLoading && state.guide.isEmpty()) {
            LoadingPanel(
                title = stringResource(R.string.guide_loading),
                source = "XMLTV",
                onRetry = {
                    val iptvData = state.iptv
                    if (iptvData != null) {
                        scope.launch { state.loadGuide(prefs, iptvData, iptvData.channels, true) }
                    }
                },
            )
        } else if (rows.all { it.programs.isEmpty() }) {
            EmptyPanel(
                title = stringResource(if (sportsOnly) R.string.guide_no_sports else R.string.guide_no_data),
                message = if (sportsOnly) {
                    "No sports programmes are scheduled on these channels in the next few hours."
                } else {
                    state.guideError
                        ?: "This playlist does not include guide data. Add an XMLTV guide in Options."
                },
                action = "Refresh guide",
                onAction = {
                    val iptvData = state.iptv
                    if (iptvData != null) {
                        scope.launch { state.loadGuide(prefs, iptvData, iptvData.channels, true) }
                    }
                },
            )
        } else {
            val listMod = if (maxRows != null) {
                // Keep exact whole rows visible without clipping the bottom row.
                val maxH = (ROW_HEIGHT * maxRows) + (3.dp * (maxRows - 1).coerceAtLeast(0))
                Modifier.heightIn(max = maxH)
            } else {
                Modifier.weight(1f)
            }
            LazyColumn(
                state = listState,
                modifier = listMod
                    .onFocusChanged {
                        guideFocused = it.hasFocus
                        // A ring that leaves the grid cancels any cell still waiting for it.
                        if (!it.hasFocus) pendingFocus = null
                    },
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                itemsIndexed(
                    rows.distinctBy { it.channel.id },
                    key = { _, entry -> entry.channel.id },
                ) { index, entry ->
                    GuideRow(
                        index = index,
                        entry = entry,
                        windowStart = windowStart,
                        windowEnd = windowEnd,
                        nowMs = nowMs,
                        nowFraction = nowFraction,
                        reminderKeys = reminderKeys,
                        registry = live,
                        onFocusCell = { program ->
                            focusedChannel = entry.channel
                            focusedProgram = program
                            heldKey = "${entry.channel.id}:${program.start}"
                            pendingFocus = null
                        },
                        onPick = { program -> picked = entry.channel to program },
                        onVertical = { anchor, up -> moveVertically(index, anchor, up) },
                    )
                }
            }
            val next = info?.let { (channel, program) ->
                byId[channel.id]?.programs.orEmpty().firstOrNull { it.start >= program.stop }
            }
            InfoStrip(info, next, nowMs)
        }
    }

    val selection = picked
    if (selection != null) {
        val (channel, program) = selection
        ProgrammeSheet(
            channel = channel,
            program = program,
            sibling = byId[channel.id]?.programs.orEmpty(),
            nowMs = nowMs,
            allowOverPlayer = overlay,
            onWatch = {
                picked = null
                onPlay(channel.toPlayRequest())
            },
            onReplay = channel.catchupRequest(program, nowMs)?.let { replay ->
                {
                    picked = null
                    onPlay(replay)
                }
            },
            reminderSet = reminderVersion >= 0 && state.reminders.isSet(channel.id, program.start),
            onRemind = {
                state.reminders.toggle(
                    Reminder(channel.id, channel.name, program.title, program.start, program.stop),
                )
            },
            onLogo = {
                picked = null
                logoChannel = channel
            },
            onClose = { picked = null },
        )
    }

    val logoEdit = logoChannel
    if (logoEdit != null) {
        val saved = ChannelLogoStore.parse(prefs.channelLogos)[logoEdit.id].orEmpty()
        TextInputDialog(
            title = stringResource(R.string.guide_channel_logo),
            hint = "https://example.com/logo.png - leave blank for the provider logo",
            initial = saved,
            onDismiss = { logoChannel = null },
            allowOverPlayer = overlay,
        ) { value ->
            val url = value.trim()
            store.update { current ->
                val map = ChannelLogoStore.parse(current.channelLogos).toMutableMap()
                if (url.isBlank()) map.remove(logoEdit.id) else map[logoEdit.id] = url
                current.copy(channelLogos = ChannelLogoStore.encode(map))
            }
            logoChannel = null
        }
    }
}

/** A small step control on the guide toolbar. */
@Composable
private fun StepButton(label: String, onClick: () -> Unit) {
    Focusable(
        modifier = Modifier.height(28.dp),
        shape = RoundedCornerShape(Radii.md),
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        background = MaterialTheme.colorScheme.background.copy(alpha = 0.35f),
        scaleTo = FocusScale.chip,
        onClick = onClick,
    ) {
        Box(
            // 9 dp, not 12: three of these sit in the ruler's 232 dp corner, and the
            // day label needs the difference.
            Modifier.fillMaxHeight().padding(horizontal = Space.xs),
            contentAlignment = Alignment.Center,
        ) {
            Txt(label, cond(10.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.6.sp), maxLines = 1)
        }
    }
}

private val GUIDE_DAY_FMT = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", Locale.US)

private fun guideDayLabel(ms: Long): String =
    java.time.Instant.ofEpochMilli(ms)
        .atZone(java.time.ZoneId.systemDefault())
        .format(GUIDE_DAY_FMT)
        .uppercase(Locale.US)

/**
 * Channel corner plus six half-hour marks, with a NOW tag on the ruler. The corner
 * carries the day label and the half-hour steps, so they need no row of their own.
 */
@Composable
private fun TimeRuler(
    windowStart: Long,
    nowMs: Long,
    nowFraction: Float,
    label: String,
    shifted: Boolean,
    onEarlier: () -> Unit,
    onNow: () -> Unit,
    onLater: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(Overlay.compactRow), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.width(CHANNEL_COL).padding(end = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The label takes what the buttons leave and ellipsizes on a long day
            // name; the buttons keep their width.
            Txt(
                label,
                labelCaps(11.sp, if (shifted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary, 2.sp),
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            StepButton("-30") { onEarlier() }
            Spacer(Modifier.width(Space.xxs))
            if (shifted) {
                StepButton("NOW") { onNow() }
                Spacer(Modifier.width(Space.xxs))
            }
            StepButton("+30") { onLater() }
        }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            repeat(SLOTS) { slot ->
                val stamp = windowStart + slot * HALF_HOUR
                val current = nowMs >= stamp && nowMs < stamp + HALF_HOUR
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.xxs),
                ) {
                    Box(
                        Modifier
                            .width(1.dp)
                            .height(if (current) 12.dp else 8.dp)
                            .background(if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
                    )
                    Txt(
                        hhmm(stamp),
                        cond(11.sp, if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.muted, 1.4.sp),
                        maxLines = 1,
                    )
                    if (current) {
                        Box(
                            Modifier
                                .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f), RoundedCornerShape(Radii.xs))
                                .padding(horizontal = Space.xxs, vertical = 2.dp),
                        ) {
                            Txt(stringResource(R.string.guide_now), cond(11.sp, MaterialTheme.colorScheme.secondary, 1.4.sp), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

/**
 * The ring's handle on one guide cell. It lives exactly as long as the cell is
 * composed, and [registry] holds only handles that are on screen, so a request
 * can never reach a cell that is gone.
 */
@Composable
private fun cellRequester(key: String, registry: SnapshotStateMap<String, FocusRequester>): FocusRequester {
    val requester = remember(key) { FocusRequester() }
    DisposableEffect(key) {
        registry[key] = requester
        onDispose { if (registry[key] === requester) registry.remove(key) }
    }
    return requester
}

@Composable
private fun GuideRow(
    index: Int,
    entry: ChannelGuide,
    windowStart: Long,
    windowEnd: Long,
    nowMs: Long,
    nowFraction: Float,
    reminderKeys: Set<String>,
    registry: SnapshotStateMap<String, FocusRequester>,
    onFocusCell: (Program) -> Unit,
    onPick: (Program) -> Unit,
    onVertical: (Long, Boolean) -> Boolean,
) {
    val now = entry.programs.firstOrNull { nowMs >= it.start && nowMs < it.stop }
    val blocks = entry.programs.filter { (minOf(it.stop, windowEnd) - maxOf(it.start, windowStart)) >= 60_000L }

    Row(Modifier.fillMaxWidth().height(ROW_HEIGHT)) {
        Row(
            Modifier.width(CHANNEL_COL).fillMaxHeight().padding(end = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt(
                (index + 1).toString().padStart(2, '0'),
                cond(11.sp, MaterialTheme.colorScheme.muted, 1.sp),
                modifier = Modifier.width(24.dp),
                maxLines = 1,
            )
            ChannelLogo(entry.channel, Modifier.size(48.dp))
            Spacer(Modifier.width(Space.xs))
            Column(Modifier.weight(1f)) {
                Txt(
                    entry.channel.name,
                    cond(13.sp, MaterialTheme.colorScheme.onSurface, 0.8.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Txt(
                    now?.title ?: entry.channel.group.uppercase(),
                    labelCaps(11.sp, if (now != null) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant, 1.2.sp),
                    maxLines = 1,
                )
            }
        }

        Box(Modifier.weight(1f).fillMaxHeight()) {
            // Resolved here: the empty cell is used inside key and focus lambdas, which are
            // not composable and so cannot read a resource themselves.
            val noListing = stringResource(R.string.guide_no_listing)
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                if (blocks.isEmpty()) {
                    NoListingCell(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .focusRequester(cellRequester("${entry.channel.id}:0", registry))
                            .onFocusChanged { if (it.isFocused) onFocusCell(emptyProgram(windowStart, windowEnd, noListing)) }
                            .onPreviewKeyEvent { event ->
                                val vertical = event.key == Key.DirectionUp || event.key == Key.DirectionDown
                                if (event.type == KeyEventType.KeyDown && vertical) {
                                    onVertical(windowStart + 1, event.key == Key.DirectionUp)
                                } else {
                                    false
                                }
                            },
                        onClick = { onPick(emptyProgram(windowStart, windowEnd, noListing)) },
                    )
                } else {
                    // Lay the row on the clock: a hole is a block too, and overlapping
                    // entries clamp to cursor so row weights stay aligned to the ruler.
                    var cursor = windowStart
                    blocks.forEach { program ->
                        val start = maxOf(program.start, cursor)
                        val stop = minOf(program.stop, windowEnd)
                        if (stop <= start) return@forEach
                        val gap = (start - cursor) / 60_000L
                        if (gap >= GAP_MINUTES) {
                            GapCell(gap)
                        } else if (gap > 0) {
                            Spacer(Modifier.weight(gap.toFloat()))
                        }
                        val minutes = (stop - start) / 60_000L
                        if (minutes > 0) {
                            val live = nowMs >= program.start && nowMs < program.stop
                            ProgrammeCell(
                                program = program,
                                nowMs = nowMs,
                                live = live,
                                replay = !live && entry.channel.canReplay(program, nowMs),
                                reminded = "${entry.channel.id}|${program.start}" in reminderKeys,
                                modifier = Modifier
                                    .weight(minutes.toFloat())
                                    .fillMaxHeight()
                                    .focusRequester(cellRequester("${entry.channel.id}:${program.start}", registry))
                                    .onFocusChanged { if (it.isFocused) onFocusCell(program) }
                                    .onPreviewKeyEvent { event ->
                                        val vertical = event.key == Key.DirectionUp ||
                                            event.key == Key.DirectionDown
                                        if (event.type == KeyEventType.KeyDown && vertical) {
                                            onVertical(program.start + 1, event.key == Key.DirectionUp)
                                        } else {
                                            false
                                        }
                                    },
                                onPick = { onPick(program) },
                            )
                        }
                        cursor = maxOf(cursor, stop)
                    }
                    val tail = (windowEnd - cursor) / 60_000L
                    if (tail >= GAP_MINUTES) {
                        GapCell(tail)
                    } else if (tail > 0) {
                        Spacer(Modifier.weight(tail.toFloat()))
                    }
                }
            }
            if (nowMs in windowStart..windowEnd) {
                val nowLine = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
                Canvas(Modifier.fillMaxSize()) {
                    val x = size.width * nowFraction
                    drawLine(
                        color = nowLine,
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 2.dp.toPx(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ProgrammeCell(
    program: Program,
    nowMs: Long,
    live: Boolean,
    replay: Boolean,
    reminded: Boolean = false,
    modifier: Modifier,
    onPick: () -> Unit,
) {
    val ended = nowMs >= program.stop
    val sport = remember(program) { SportsEngine.analyze(program) }
    val isSport = sport.sport != null && sport.confidence >= 45
    Focusable(
        modifier = modifier,
        shape = RoundedCornerShape(Radii.md),
        baseBorder = when {
            live -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.60f)
            isSport -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            else -> MaterialTheme.colorScheme.outlineVariant
        },
        focusBorder = MaterialTheme.colorScheme.focus,
        background = when {
            live -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.12f)
            ended && !replay -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.50f)
            else -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.86f)
        },
        scaleTo = FocusScale.none,
        onClick = onPick,
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = Space.xs, vertical = Space.xxs),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(
                    "${hhmm(program.start)} - ${hhmm(program.stop)}",
                    labelCaps(11.sp, if (live) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.muted, 0.8.sp),
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                when {
                    live -> IconLabel(Glyph.Sensors, "LIVE", cond(11.sp, MaterialTheme.colorScheme.secondary, 1.4.sp), MaterialTheme.colorScheme.secondary, iconSize = 9.dp)
                    replay -> GlyphIcon(Glyph.Replay, 12.dp, MaterialTheme.colorScheme.primary)
                    reminded -> GlyphIcon(Glyph.Bell, 12.dp, MaterialTheme.colorScheme.primary)
                    isSport -> Txt(sport.badge.take(12), cond(11.sp, MaterialTheme.colorScheme.primary, 1.2.sp), maxLines = 1)
                }
            }
            Txt(
                program.title,
                cond(13.sp, if (ended && !replay) MaterialTheme.colorScheme.muted else MaterialTheme.colorScheme.onSurface, 0.4.sp),
                maxLines = 2,
            )
            if (live) {
                val fraction = ((nowMs - program.start).toFloat() / (program.stop - program.start).toFloat())
                    .coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth(0.94f).height(2.dp).background(MaterialTheme.colorScheme.outlineVariant)) {
                    Box(Modifier.fillMaxWidth(fraction).height(2.dp).background(MaterialTheme.colorScheme.secondary))
                }
            } else {
                Spacer(Modifier.height(Space.xxs))
            }
        }
    }
}

/** A hole in the schedule, drawn as a quiet hatched block on the clock. */
@Composable
private fun RowScope.GapCell(minutes: Long) {
    // Read once here: a Canvas body is a DrawScope, not a composable.
    val hatch = MaterialTheme.colorScheme.outlineVariant
    Box(
        Modifier
            .weight(minutes.toFloat())
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.22f), RoundedCornerShape(Radii.md)),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val step = 14.dp.toPx()
            var x = -size.height
            while (x < size.width) {
                drawLine(
                    color = hatch,
                    start = Offset(x, size.height),
                    end = Offset(x + size.height, 0f),
                    strokeWidth = 1.dp.toPx(),
                )
                x += step
            }
        }
    }
}

@Composable
private fun NoListingCell(modifier: Modifier, onClick: () -> Unit) {
    Focusable(
        modifier = modifier,
        shape = RoundedCornerShape(Radii.md),
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        background = MaterialTheme.colorScheme.background.copy(alpha = 0.26f),
        scaleTo = FocusScale.none,
        onClick = onClick,
    ) {
        Box(Modifier.fillMaxSize().padding(horizontal = Space.xs), contentAlignment = Alignment.CenterStart) {
            Txt(stringResource(R.string.guide_no_listing), labelCaps(11.sp, MaterialTheme.colorScheme.muted, 1.6.sp), maxLines = 1)
        }
    }
}

/**
 * Two lines under the grid: what the focused block is and when, then what it is
 * about. A live block shows how far through it is; any other shows what follows.
 */
@Composable
private fun InfoStrip(info: Pair<Channel, Program>?, next: Program?, nowMs: Long) {
    Column(
        Modifier
            .fillMaxWidth()
            .height(INFO_HEIGHT)
            .background(Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.background.copy(alpha = 0.62f), MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f))), RoundedCornerShape(Radii.md))
            .padding(horizontal = Space.sm, vertical = Space.xxs),
        verticalArrangement = Arrangement.Center,
    ) {
        if (info == null) {
            Txt(stringResource(R.string.guide_select_programme), labelCaps(11.sp, MaterialTheme.colorScheme.muted, 1.8.sp), maxLines = 1)
            return@Column
        }
        val (channel, program) = info
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChannelLogo(channel, Modifier.size(24.dp), RoundedCornerShape(Radii.sm))
            Spacer(Modifier.width(Space.xs))
            Txt(
                program.title,
                cond(15.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp),
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            Spacer(Modifier.width(Space.sm))
            Txt(
                "${hhmm(program.start)} - ${hhmm(program.stop)}   -   ${channel.name}",
                labelCaps(11.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.2.sp),
                maxLines = 1,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val synopsis = program.description.ifBlank { channel.group.uppercase() }
            Txt(synopsis, body(12.sp, MaterialTheme.colorScheme.muted), modifier = Modifier.weight(1f), maxLines = 1)
            Spacer(Modifier.width(Space.sm))
            if (nowMs >= program.start && nowMs < program.stop) {
                val fraction = ((nowMs - program.start).toFloat() / (program.stop - program.start).coerceAtLeast(1))
                    .coerceIn(0f, 1f)
                Box(
                    Modifier
                        .width(72.dp)
                        .height(3.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(2.dp)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(fraction)
                            .height(3.dp)
                            .background(MaterialTheme.colorScheme.secondary, RoundedCornerShape(2.dp)),
                    )
                }
                Spacer(Modifier.width(Space.xs))
                Txt(
                    "${((program.stop - nowMs) / 60_000L).coerceAtLeast(1L)} MIN LEFT",
                    labelCaps(10.sp, MaterialTheme.colorScheme.secondary, 1.4.sp),
                    maxLines = 1,
                )
            } else if (next != null) {
                Txt(
                    "NEXT ${hhmm(next.start)}   ${next.title}",
                    labelCaps(10.sp, MaterialTheme.colorScheme.muted, 1.2.sp),
                    modifier = Modifier.widthIn(max = 200.dp),
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(Space.sm))
            Txt(stringResource(R.string.guide_press_ok), cond(10.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
        }
    }
}

private fun emptyProgram(start: Long, stop: Long, label: String): Program =
    Program(title = label, description = "", start = start, stop = stop)

/** Focused programme as a full sheet: time, sport, synopsis and what is next. */
@Composable
private fun ProgrammeSheet(
    channel: Channel,
    program: Program,
    sibling: List<Program>,
    nowMs: Long,
    allowOverPlayer: Boolean = false,
    onWatch: () -> Unit,
    onReplay: (() -> Unit)?,
    reminderSet: Boolean,
    onRemind: () -> Unit,
    onLogo: () -> Unit,
    onClose: () -> Unit,
) {
    val live = nowMs >= program.start && nowMs < program.stop
    val sport = remember(program) { SportsEngine.analyze(program) }
    val next = remember(sibling, program) { sibling.firstOrNull { it.start >= program.stop } }
    DialogFrame(onDismiss = onClose, width = 760.dp, allowOverPlayer = allowOverPlayer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Chip(
                when {
                    live -> "Live now"
                    nowMs < program.start -> "Upcoming"
                    else -> "Finished"
                },
                if (live) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
            )
            if (program.isNew) {
                Spacer(Modifier.width(Space.xs))
                Chip("New", MaterialTheme.colorScheme.primary)
            }
            if (program.rating.isNotBlank()) {
                Spacer(Modifier.width(Space.xs))
                Chip(program.rating, MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(Overlay.gap))
            Txt(
                "${hhmm(program.start)} - ${hhmm(program.stop)}   -   ${channel.name}",
                labelCaps(10.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.6.sp),
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(Overlay.gap))
        Txt(program.title, display(30.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 2)
        val subtitle = listOfNotNull(
            program.episode.takeIf { it.isNotBlank() },
            program.subTitle.takeIf { it.isNotBlank() },
        ).joinToString(" - ")
        if (subtitle.isNotBlank()) {
            Spacer(Modifier.height(Space.xxs))
            Txt(subtitle, body(19.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 1)
        }
        if (sport.sport != null) {
            Spacer(Modifier.height(Space.xs))
            Txt(
                listOfNotNull(sport.badge, sport.teams?.takeIf { it.isNotBlank() }).joinToString("  -  "),
                labelCaps(11.sp, MaterialTheme.colorScheme.primary, 1.8.sp),
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(Overlay.gap))
        Txt(
            if (program.description.isBlank()) "No synopsis available." else program.description,
            body(20.sp, MaterialTheme.colorScheme.onSurfaceVariant),
            maxLines = 5,
        )
        if (next != null) {
            Spacer(Modifier.height(Overlay.gap))
            Txt(stringResource(R.string.guide_next_prefix, hhmm(next.start), next.title), labelCaps(11.sp, MaterialTheme.colorScheme.muted, 1.4.sp), maxLines = 1)
        }
        Spacer(Modifier.height(Overlay.pad))
        Row(horizontalArrangement = Arrangement.spacedBy(Overlay.gap)) {
            if (onReplay != null) {
                // Ended: replay it. Live: start it over. Both come from the archive.
                PrimaryButton(stringResource(if (live) R.string.guide_start_over else R.string.guide_watch_from_start), onReplay, glyph = Glyph.Play)
                GhostButton(stringResource(R.string.guide_watch_live), onWatch, glyph = Glyph.Live)
            } else {
                PrimaryButton(stringResource(R.string.guide_watch_channel), onWatch, glyph = Glyph.Play)
            }
            if (nowMs < program.start) {
                GhostButton(stringResource(if (reminderSet) R.string.guide_reminder_set else R.string.guide_set_reminder), onRemind, glyph = if (reminderSet) Glyph.CheckCircle else Glyph.Bell)
            }
            GhostButton(stringResource(R.string.guide_change_logo), onLogo, glyph = Glyph.Picture)
            BackButton(onClose)
        }
    }
}
