package com.aussie.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aussie.tv.DebugSeed
import com.aussie.tv.R
import com.aussie.tv.data.AppState
import com.aussie.tv.data.Channel
import com.aussie.tv.data.ChannelHygiene
import com.aussie.tv.data.EpgDatabase
import com.aussie.tv.data.PlayRequest
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.Program
import com.aussie.tv.data.SearchText
import com.aussie.tv.data.SettingsStore
import com.aussie.tv.data.hhmm
import com.aussie.tv.data.toPlayRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long the highlight rests before the muted monitor starts. */
private const val PREVIEW_REST_MS = 800L

/** The docked monitor's width. The list keeps the rest of the frame. */
private val MONITOR_W = 300.dp

/** The bar's search field: one width in both views, so it never shifts. */
private val SEARCH_W = 216.dp

/**
 * One channel in the list: two lines of type and a progress rule. Compact
 * enough that five stations fit under the group rail, and tall enough that the
 * now title and the next time stay readable.
 */
private val ROW_H = 46.dp

/**
 * Live TV as a broadcast desk, the way a set-top box lays it out: one bar with
 * the station counts, search, refresh and the segment switch, then a group rail
 * over a channel list. The list gives every station two lines (what is on now,
 * and what follows it) and a progress rule, and the monitor on the left tunes
 * to the station under the remote.
 *
 * The guide keeps its own schedule below the same segment switch.
 */
@Composable
fun LiveScreen(
    state: AppState,
    prefs: Prefs,
    store: SettingsStore,
    onTab: (Tab) -> Unit,
    onPlay: (PlayRequest) -> Unit,
    modifier: Modifier = Modifier,
) {
    var segment by remember { mutableStateOf(DebugSeed.liveSegment ?: "CHANNELS") }
    var group by remember { mutableStateOf("ALL") }
    var query by remember { mutableStateOf("") }
    var onlySports by remember { mutableStateOf(false) }

    // Highlight preview: the station under the remote plays muted after a rest.
    var focusedChannel by remember { mutableStateOf<Channel?>(null) }
    var navArmed by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<Channel?>(null) }

    val scope = rememberCoroutineScope()
    val channels = state.iptv?.channels.orEmpty()
    val groups = state.iptv?.groups.orEmpty()

    // The clock keeps "on now" labels and progress bars honest without a reload.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            nowMs = System.currentTimeMillis()
        }
    }

    // Cards carry the current programme, so the guide loads here too. It runs
    // once per playlist because loadGuide caches its own key.
    LaunchedEffect(channels.size, state.iptv) {
        val iptv = state.iptv
        if (iptv != null && channels.isNotEmpty() && state.guide.isEmpty() && !state.guideLoading) {
            state.loadGuide(prefs, iptv, channels)
        }
    }

    val guideById = remember(state.guide) { state.guide.associateBy { it.channel.id } }
    fun nowOn(channel: Channel): Program? =
        guideById[channel.id]?.programs?.firstOrNull { nowMs >= it.start && nowMs < it.stop }
    fun nextOn(channel: Channel): Program? =
        guideById[channel.id]?.programs?.firstOrNull { it.start >= nowMs }
    val onNow = remember(guideById, nowMs, channels) {
        channels.count { channel ->
            guideById[channel.id]?.programs?.any { nowMs >= it.start && nowMs < it.stop } == true
        }
    }

    /**
     * Opening the tab must never start a stream, so the first D-pad press arms
     * the preview. After that, 0.8 s of rest on one station starts the monitor;
     * any move hides it at once and the next rest tunes the new station.
     */
    LaunchedEffect(focusedChannel, navArmed, state.player, state.multiviewOpen) {
        preview = null
        val target = focusedChannel
        if (!navArmed || target == null || state.player != null || state.multiviewOpen) return@LaunchedEffect
        delay(PREVIEW_REST_MS)
        // The full player or multiview wall owns the connections: never run extra streams behind them.
        if (state.player == null && !state.multiviewOpen) preview = target
    }

    // GUIDE is a level under the station list, and this one handler owns it: it
    // asks the guide for its own window first (a past or future window goes back
    // to now), then brings the list back. A box with no playlist has no guide to
    // ask, so the same handler steps up on its own.
    val guideBack = remember { GuideBack() }
    val listFocus = remember { FocusRequester() }
    var focusTick by remember { mutableIntStateOf(0) }
    // Back from the guide: the ring goes to the station list.
    FocusReturn(focusTick, listFocus, 120)
    BackHandler(enabled = segment == "GUIDE" && !LocalPlayerActive.current) {
        if (!guideBack.backToNow()) {
            segment = "CHANNELS"
            focusTick++
        }
    }

    // Rank channels off the main thread with a small debounce so huge playlists stay smooth while typing.
    var matched by remember(channels) { mutableStateOf(channels) }
    LaunchedEffect(channels, query) {
        if (query.isBlank()) {
            matched = channels
        } else {
            delay(150)
            matched = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                SearchText.rank(query, channels) { channel ->
                    listOf(
                        SearchText.Field(channel.name, 1.2),
                        SearchText.Field(channel.group, 0.5),
                    )
                }.map { it.value }
            }
        }
    }
    val favourites = state.favouriteChannels
    val filtered = remember(matched, group, favourites) {
        when (group) {
            "ALL" -> matched
            FAVOURITES -> matched.filter { it.id in favourites }
            else -> matched.filter { it.group == group }
        }
    }

    // Menu (or a long OK) on a row: favourite it, put it on the multiview wall.
    var actionsFor by remember { mutableStateOf<Channel?>(null) }

    // Resume: the list opens on the station watched last, and the first time
    // focus drops into it the ring lands on that row.
    val listState = rememberLazyListState()
    val lastCard = remember { FocusRequester() }
    val lastId = state.lastLiveChannelId
    var resumeScrolled by remember { mutableStateOf(false) }
    var resumeFocused by remember { mutableStateOf(false) }
    // A new last channel (or a reload) gets its own resume scroll.
    LaunchedEffect(lastId) { resumeScrolled = false }
    LaunchedEffect(filtered, lastId) {
        if (resumeScrolled || lastId == null) return@LaunchedEffect
        val index = filtered.indexOfFirst { it.id == lastId }
        if (index >= 0) {
            listState.scrollToItem(index)
            resumeScrolled = true
        }
    }

    // A new filter is a new list: the monitor falls back to the first matching station.
    LaunchedEffect(group, query) {
        focusedChannel = null
    }

    val isFiltered = group != "ALL" || query.isNotBlank()
    val shown = focusedChannel
        ?: preview
        ?: (if (!isFiltered) state.channel(lastId) else null)
        ?: filtered.firstOrNull()

    Column(
        modifier
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key.isNavKey()) navArmed = true
                false
            },
    ) {
        // One bar for both views, so nothing moves or vanishes with the view. On
        // the left is the search and what the view filters on: the station counts
        // in the list, the sports filter in the guide. The wall, refresh and the
        // view switch sit in the same place either time. With no channels the
        // bar's counts, search and refresh are all dead controls; the empty or
        // loading panel below is the only action.
        if (channels.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = TabBarHeight),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (segment == "GUIDE") {
                    SearchField(
                        query = query,
                        onQueryChange = { query = it },
                        hint = stringResource(R.string.live_search_guide_hint),
                        modifier = Modifier.width(SEARCH_W),
                    )
                    Spacer(Modifier.width(10.dp))
                    // A chip, like the group rail's: one filter, not a second switch.
                    GroupChip(stringResource(R.string.live_filter_sports), selected = onlySports) { onlySports = !onlySports }
                    Spacer(Modifier.weight(1f))
                } else {
                    // One line of counts. It names what is on now, or how many
                    // stations a filter leaves, but never both. It takes what the
                    // fixed controls leave and never crowds them: a long count
                    // ellipsizes, and the view switch never leaves the screen.
                    Row(
                        Modifier.weight(1f, fill = false),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Txt(stringResource(R.string.live_channel_count, channels.size), labelCaps(10.sp, MaterialTheme.colorScheme.primary, 2.2.sp), maxLines = 1)
                        val secondary = when {
                            filtered.size != channels.size -> stringResource(R.string.live_showing_count, filtered.size) to MaterialTheme.colorScheme.onSurfaceVariant
                            onNow > 0 -> stringResource(R.string.live_on_now_count, onNow) to MaterialTheme.colorScheme.secondary
                            else -> null
                        }
                        if (secondary != null) {
                            Spacer(Modifier.width(9.dp))
                            Txt(
                                secondary.first,
                                labelCaps(10.sp, secondary.second, 1.8.sp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    SearchField(
                        query = query,
                        onQueryChange = { query = it },
                        hint = stringResource(R.string.live_search_channels_hint),
                        modifier = Modifier.width(SEARCH_W),
                    )
                }
                if (state.multiview.isNotEmpty()) {
                    GhostButton(
                        "${state.multiview.size}/${state.multiviewLimit}",
                        { state.openMultiview() },
                        Modifier.height(40.dp),
                        glyph = Glyph.Multiview,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                if (prefs.hasIptv) {
                    // Refresh what is on screen: the guide in the guide, the playlist in the list.
                    IconAction(Glyph.Refresh) {
                        scope.launch {
                            val iptv = state.iptv
                            if (segment == "GUIDE" && iptv != null) {
                                state.loadGuide(prefs, iptv, iptv.channels, true)
                            } else {
                                state.loadIptv(prefs, true)
                            }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                }
                // Local labels; the segment state keeps its canonical values.
                val segmentChannels = stringResource(R.string.live_segment_channels)
                val segmentGuide = stringResource(R.string.live_segment_guide)
                SegmentBar(listOf(segmentChannels, segmentGuide), if (segment == "GUIDE") segmentGuide else segmentChannels) {
                    segment = if (it == segmentGuide) "GUIDE" else "CHANNELS"
                    group = "ALL"
                }
            }
        }

        when {
            !prefs.hasIptv -> EmptyPanel(
                title = stringResource(R.string.live_no_playlist_title),
                message = stringResource(R.string.live_no_playlist_body),
                action = stringResource(R.string.home_add_playlist),
                onAction = { onTab(Tab.Options) },
            )
            segment == "GUIDE" -> GuideView(
                state = state,
                prefs = prefs,
                store = store,
                channels = filtered,
                modifier = Modifier.fillMaxWidth().weight(1f),
                onPlay = onPlay,
                sportsOnly = onlySports,
                back = guideBack,
            )
            state.iptvError != null && channels.isEmpty() -> EmptyPanel(
                title = stringResource(R.string.live_unavailable_title),
                message = state.iptvError.orEmpty(),
                action = stringResource(R.string.action_try_again),
                onAction = { scope.launch { state.loadIptv(prefs, force = true) } },
            )
            state.iptvLoading && channels.isEmpty() -> LoadingPanel(
                title = stringResource(R.string.live_loading_title),
                source = stringResource(R.string.live_loading_source),
                onRetry = { scope.launch { state.loadIptv(prefs, force = true) } },
            )
            filtered.isEmpty() -> EmptyPanel(
                title = stringResource(R.string.live_no_channels_title),
                message = if (query.isBlank()) {
                    stringResource(R.string.live_no_channels_body)
                } else {
                    stringResource(R.string.live_no_match_body, query)
                },
                action = if (query.isBlank()) stringResource(R.string.live_all_channels) else stringResource(R.string.live_clear_search),
                onAction = {
                    query = ""
                    group = "ALL"
                },
            )
            else -> {
            // The group rail is a filter over the whole list, so it spans the
            // frame instead of sitting inside the list column.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                GroupRail(
                    groups = groups,
                    selected = group,
                    hasFavourites = favourites.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) { picked ->
                    group = picked
                    scope.launch { listState.scrollToItem(0) }
                }
            }
            Row(
                Modifier.fillMaxWidth().weight(1f).padding(top = TvLayout.contentTopGap),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                NowDesk(
                    channel = shown,
                    program = shown?.let { nowOn(it) },
                    next = shown?.let { nextOn(it) },
                    nowMs = nowMs,
                    tuned = preview != null && preview?.id == shown?.id,
                    favourite = shown?.id in favourites,
                    modifier = Modifier.width(MONITOR_W),
                )

                LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .focusRequester(listFocus)
                            .onFocusChanged { focus ->
                                if (focus.hasFocus && !resumeFocused) {
                                    if (focusedChannel?.id == lastId) {
                                        resumeFocused = true
                                    } else if (runCatching { lastCard.requestFocus(); true }.getOrDefault(false)) {
                                        resumeFocused = true
                                    }
                                }
                            },
                        contentPadding = PaddingValues(start = Space.xs, end = Space.xs, top = Space.xxs, bottom = TvLayout.shelfEndPadding),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        items(filtered.distinctBy { it.id }, key = { channel -> channel.id }) { channel ->
                            ChannelRow(
                                channel = channel,
                                now = nowOn(channel),
                                next = nextOn(channel),
                                nowMs = nowMs,
                                favourite = channel.id in favourites,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(if (channel.id == lastId) Modifier.focusRequester(lastCard) else Modifier),
                                // The monitor keeps the last station under the
                                // ring, so leaving the list never changes it.
                                onFocus = { hasFocus ->
                                    if (hasFocus) focusedChannel = channel
                                },
                                onActions = { actionsFor = channel },
                                onClick = { onPlay(channel.toPlayRequest()) },
                            )
                        }
                    }
            }
            }
        }
    }

    actionsFor?.let { channel ->
        ChannelActions(
            state = state,
            channel = channel,
            onWatch = {
                actionsFor = null
                onPlay(channel.toPlayRequest())
            },
            onDismiss = { actionsFor = null },
        )
    }
}

/**
 * The docked monitor: the station under the remote, what is on now with its
 * progress, and the next programme. It is not focusable, so the remote never
 * lands in the picture.
 */
@Composable
private fun NowDesk(
    channel: Channel?,
    program: Program?,
    next: Program?,
    nowMs: Long,
    tuned: Boolean,
    favourite: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(Radii.lg))
                .background(MaterialTheme.colorScheme.background)
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.34f), RoundedCornerShape(Radii.lg)),
        ) {
            if (channel == null) {
                Txt(stringResource(R.string.live_no_station), labelCaps(11.sp, MaterialTheme.colorScheme.muted, 2.sp), Modifier.align(Alignment.Center), maxLines = 1)
            } else {
                if (tuned) {
                    // The muted stream draws over the plate once it tunes.
                    LivePreviewBox(
                        channel = channel,
                        program = program,
                        caption = false,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    ChannelLogo(channel, Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
                }
                // The scrim keeps the station name readable on any picture.
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.55f to Color.Transparent,
                                1f to MaterialTheme.colorScheme.background.copy(alpha = 0.94f),
                            ),
                        ),
                )
                if (tuned) {
                    Box(Modifier.align(Alignment.TopStart).padding(9.dp)) {
                        Chip(stringResource(R.string.live_badge_live), MaterialTheme.colorScheme.secondary)
                    }
                }
                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(11.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Txt(channel.name, cond(15.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), Modifier.weight(1f), maxLines = 1)
                        if (favourite) {
                            Spacer(Modifier.width(6.dp))
                            GlyphIcon(Glyph.Star, 11.dp, MaterialTheme.colorScheme.primary)
                        }
                    }
                    Spacer(Modifier.height(1.dp))
                    Txt(
                        channel.group.uppercase(),
                        labelCaps(11.sp, MaterialTheme.colorScheme.muted, 1.3.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (program != null) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(stringResource(R.string.live_on_now), labelCaps(9.5.sp, MaterialTheme.colorScheme.primary, 2.2.sp), maxLines = 1)
                Spacer(Modifier.width(8.dp))
                Txt(
                    "${hhmm(program.start)} - ${hhmm(program.stop)}",
                    labelCaps(11.sp, MaterialTheme.colorScheme.muted, 1.2.sp),
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Txt(
            program?.title ?: channel?.name.orEmpty(),
            display(15.sp, MaterialTheme.colorScheme.onSurface, 0.3.sp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (program != null) {
            Spacer(Modifier.height(4.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(Radii.pill))
                    .background(MaterialTheme.colorScheme.outlineVariant),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(fractionOf(program, nowMs))
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.secondary),
                )
            }
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(stringResource(R.string.live_minutes_left, minutesLeft(program, nowMs)), labelCaps(11.sp, MaterialTheme.colorScheme.secondary, 1.3.sp), maxLines = 1)
                Spacer(Modifier.weight(1f))
                Txt(hhmm(program.stop), digits(11.sp, MaterialTheme.colorScheme.muted, 1.sp), maxLines = 1)
            }
        }
        Spacer(Modifier.weight(1f))
        if (next != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(stringResource(R.string.live_next), labelCaps(11.sp, MaterialTheme.colorScheme.primary, 1.8.sp), maxLines = 1)
                Spacer(Modifier.width(7.dp))
                Txt(hhmm(next.start), digits(11.sp, MaterialTheme.colorScheme.onSurfaceVariant, 0.8.sp), maxLines = 1)
            }
            Spacer(Modifier.height(1.dp))
            Txt(next.title, cond(11.sp, MaterialTheme.colorScheme.onSurfaceVariant, 0.3.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** One station: plate, what is on now over what follows, and progress. */
@Composable
private fun ChannelRow(
    channel: Channel,
    now: Program?,
    next: Program?,
    nowMs: Long,
    favourite: Boolean,
    modifier: Modifier = Modifier,
    onFocus: (Boolean) -> Unit,
    onActions: () -> Unit,
    onClick: () -> Unit,
) {
    // Menu and a long OK both open the station's actions. Focusable owns the long
    // press, so it is the same hold here as on every other surface.
    Focusable(
        modifier = modifier.height(ROW_H),
        shape = RoundedCornerShape(Radii.md),
        baseBorder = Color.Transparent,
        focusBorder = MaterialTheme.colorScheme.focus,
        background = MaterialTheme.colorScheme.background.copy(alpha = 0.38f),
        // Wide rows lift less than cards: the monitor sits 14 dp to the left.
        scaleTo = FocusScale.row,
        onFocus = onFocus,
        onLongClick = onActions,
        onClick = onClick,
    ) {
        Row(
            Modifier.fillMaxSize().padding(start = 8.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChannelLogo(channel, Modifier.width(44.dp).height(25.dp), RoundedCornerShape(Radii.sm))
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Txt(
                        channel.name,
                        cond(13.sp, MaterialTheme.colorScheme.onSurface, 0.5.sp),
                        Modifier.weight(1f, fill = false),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (favourite) {
                        Spacer(Modifier.width(5.dp))
                        GlyphIcon(Glyph.Star, 9.dp, MaterialTheme.colorScheme.primary)
                    }
                }
                Txt(
                    now?.title ?: channel.group.uppercase(),
                    cond(10.5.sp, if (now != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.muted, 0.3.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                if (now != null) {
                    Txt("${hhmm(now.start)}-${hhmm(now.stop)}", labelCaps(11.sp, MaterialTheme.colorScheme.secondary, 1.sp), maxLines = 1)
                    Txt(
                        next?.let { stringResource(R.string.live_next_time, hhmm(it.start)) } ?: stringResource(R.string.live_badge_live),
                        labelCaps(11.sp, MaterialTheme.colorScheme.muted, 1.sp),
                        maxLines = 1,
                    )
                } else {
                    Txt(stringResource(R.string.live_no_guide), labelCaps(11.sp, MaterialTheme.colorScheme.muted, 1.sp), maxLines = 1)
                }
            }
        }
        if (now != null) {
            // The rule runs under the row, so the list reads as one timeline.
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(2.dp).background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.10f)))
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(fractionOf(now, nowMs)).height(2.dp).background(MaterialTheme.colorScheme.secondary))
        }
    }
}

/** Menu on a channel: favourite, multiview, relink guide, watch. */
@Composable
private fun ChannelActions(
    state: AppState,
    channel: Channel,
    onWatch: () -> Unit,
    onDismiss: () -> Unit,
) {
    var pickingGuide by remember(channel.id) { mutableStateOf(false) }
    if (pickingGuide) {
        EpgRelinkDialog(
            state = state,
            channel = channel,
            onBack = { pickingGuide = false },
            onDone = onDismiss,
        )
        return
    }
    val favourite = channel.id in state.favouriteChannels
    val onWall = channel.id in state.multiview
    val wallFull = !onWall && state.multiview.size >= state.multiviewLimit
    val manualEpg = state.epgOverrideFor(channel.id)
    val currentEpg = manualEpg ?: channel.epgId
    DialogFrame(onDismiss = onDismiss, width = 640.dp) {
        Column {
            Txt(stringResource(R.string.live_channel), labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.2.sp), maxLines = 1)
            Spacer(Modifier.height(6.dp))
            Txt(channel.name, display(28.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 1)
            Spacer(Modifier.height(2.dp))
            Txt(
                if (state.multiviewLimit >= 2) {
                    stringResource(
                        R.string.live_profile_multiview,
                        state.profile.name.uppercase(),
                        state.multiview.size,
                        state.multiviewLimit,
                    )
                } else {
                    stringResource(R.string.live_profile_multiview_short, state.profile.name.uppercase())
                },
                labelCaps(11.sp, MaterialTheme.colorScheme.muted, 1.6.sp),
                maxLines = 1,
            )
            Spacer(Modifier.height(2.dp))
            Txt(
                when {
                    !manualEpg.isNullOrBlank() -> stringResource(R.string.live_guide_manual, manualEpg)
                    !currentEpg.isNullOrBlank() -> stringResource(R.string.live_guide_id, currentEpg)
                    else -> stringResource(R.string.live_guide_unlinked)
                },
                labelCaps(11.sp, MaterialTheme.colorScheme.muted, 1.4.sp),
                maxLines = 1,
            )
            Spacer(Modifier.height(12.dp))
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PrimaryButton(stringResource(R.string.live_watch), onWatch, glyph = Glyph.Play)
                GhostButton(stringResource(if (favourite) R.string.live_remove_favourite else R.string.live_add_favourite), glyph = Glyph.Star, onClick = {
                    state.toggleFavourite(channel.id)
                })
                GhostButton(
                    if (currentEpg.isNullOrBlank()) stringResource(R.string.live_link_guide) else stringResource(R.string.live_relink_guide),
                    { pickingGuide = true },
                    glyph = Glyph.Search,
                )
                // One stream per tile: an account with one connection has no wall.
                if (state.multiviewLimit >= 2) GhostButton(
                    when {
                        onWall -> stringResource(R.string.live_remove_multiview)
                        wallFull -> stringResource(R.string.live_multiview_full)
                        else -> stringResource(R.string.live_add_multiview)
                    },
                    { state.toggleMultiview(channel.id) },
                    glyph = Glyph.Plus,
                )
                if (state.multiviewLimit >= 2 && state.multiview.isNotEmpty()) {
                    GhostButton(stringResource(R.string.live_open_multiview), {
                        onDismiss()
                        state.openMultiview()
                    }, glyph = Glyph.Multiview)
                }
                BackButton(onDismiss)
            }
        }
    }
}

/** Search stored XMLTV channels and manually bind one to [channel]. */
@Composable
private fun EpgRelinkDialog(
    state: AppState,
    channel: Channel,
    onBack: () -> Unit,
    onDone: () -> Unit,
) {
    val initialQuery = remember(channel.id) { ChannelHygiene.clean(channel.name) }
    var query by remember(channel.id) { mutableStateOf(initialQuery) }
    var editingQuery by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf<List<EpgDatabase.ChannelOption>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    val manualEpg = state.epgOverrideFor(channel.id)

    LaunchedEffect(query) {
        loading = true
        options = state.searchEpgChannels(query, 40)
        loading = false
    }

    if (editingQuery) {
        TextInputDialog(
            title = stringResource(R.string.live_search_guide_channels),
            hint = stringResource(R.string.live_epg_search_hint),
            initial = query,
            onConfirm = {
                query = it.trim()
                editingQuery = false
            },
            onDismiss = { editingQuery = false },
        )
        return
    }

    DialogFrame(onDismiss = onBack, width = 760.dp) {
        Column {
            Txt(stringResource(R.string.live_relink_guide), labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.2.sp), maxLines = 1)
            Spacer(Modifier.height(6.dp))
            Txt(channel.name, display(26.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 1)
            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GhostButton(
                    if (query.isBlank()) stringResource(R.string.live_epg_search_open) else stringResource(R.string.live_epg_search_query, query),
                    { editingQuery = true },
                    glyph = Glyph.Search,
                )
                if (query.isNotBlank()) {
                    GhostButton(stringResource(R.string.live_all), { query = "" })
                }
                if (!manualEpg.isNullOrBlank()) {
                    GhostButton(stringResource(R.string.live_reset_to_auto), {
                        state.setEpgOverride(channel.id, null)
                        onDone()
                    })
                }
                BackButton(onBack)
            }
            Spacer(Modifier.height(12.dp))
            when {
                loading -> Txt(
                    stringResource(R.string.live_epg_searching),
                    body(14.sp, MaterialTheme.colorScheme.muted),
                    maxLines = 1,
                )
                options.isEmpty() -> Txt(
                    if (query.isBlank()) stringResource(R.string.live_epg_no_match_all)
                    else stringResource(R.string.live_epg_no_match, query),
                    body(14.sp, MaterialTheme.colorScheme.muted),
                    maxLines = 2,
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(options, key = { it.id }) { option ->
                        val selected = option.id == manualEpg || (manualEpg == null && option.id == channel.epgId)
                        var focused by remember { mutableStateOf(false) }
                        Focusable(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(Radii.md),
                            scaleTo = FocusScale.row,
                            onFocus = { focused = it },
                            onClick = {
                                state.setEpgOverride(channel.id, option.id)
                                onDone()
                            },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        if (focused) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                                        else MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                                        RoundedCornerShape(Radii.md),
                                    )
                                    .border(
                                        1.dp,
                                        if (focused) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                                        RoundedCornerShape(Radii.md),
                                    )
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Txt(
                                        option.name,
                                        body(15.sp, MaterialTheme.colorScheme.onSurface),
                                        maxLines = 1,
                                    )
                                    Txt(
                                        "${option.id}  -  ${option.source}",
                                        labelCaps(10.sp, MaterialTheme.colorScheme.muted, 1.1.sp),
                                        maxLines = 1,
                                    )
                                }
                                Txt(
                                    when {
                                        selected -> stringResource(R.string.live_linked)
                                        option.hasProgrammes -> stringResource(R.string.live_status_guide)
                                        else -> stringResource(R.string.live_epg_empty)
                                    },
                                    labelCaps(
                                        10.sp,
                                        when {
                                            selected -> MaterialTheme.colorScheme.primary
                                            option.hasProgrammes -> MaterialTheme.colorScheme.onSurface
                                            else -> MaterialTheme.colorScheme.muted
                                        },
                                        1.4.sp,
                                    ),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A square icon action for the bar. */
@Composable
private fun IconAction(glyph: Glyph, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Focusable(
        modifier = Modifier.height(40.dp).width(40.dp),
        shape = RoundedCornerShape(Radii.md),
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        background = MaterialTheme.colorScheme.background.copy(alpha = 0.35f),
        scaleTo = FocusScale.chip,
        onFocus = { focused = it },
        onClick = onClick,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            GlyphIcon(glyph, 16.dp, if (focused) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary)
        }
    }
}

/** D-pad keys only, so typing in the search field never arms the preview. */
private fun Key.isNavKey(): Boolean =
    this == Key.DirectionUp || this == Key.DirectionDown ||
        this == Key.DirectionLeft || this == Key.DirectionRight ||
        this == Key.DirectionCenter || this == Key.Enter

/** Groups as inline chips: the station list keeps the rest of the frame. */
@Composable
private fun GroupRail(
    groups: List<String>,
    selected: String,
    hasFavourites: Boolean,
    modifier: Modifier = Modifier,
    onSelect: (String) -> Unit,
) {
    LazyRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(TvLayout.shelfCardGap),
        // Room for the focus ring and its lift at both ends.
        contentPadding = PaddingValues(
            start = TvLayout.shelfHorizontalPadding,
            end = TvLayout.shelfHorizontalPadding,
            top = TvLayout.shelfTopPadding,
            bottom = TvLayout.shelfBottomPadding,
        ),
    ) {
        item(key = "__all__") {
            GroupChip("ALL", selected == "ALL") { onSelect("ALL") }
        }
        if (hasFavourites) {
            item(key = "__fav__") {
                GroupChip("\u2605 FAVOURITES", selected == FAVOURITES) { onSelect(FAVOURITES) }
            }
        }
        items(groups, key = { "grp:$it" }, contentType = { "group" }) { name ->
            GroupChip(name, selected == name) { onSelect(name) }
        }
    }
}

@Composable
private fun GroupChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Focusable(
        modifier = Modifier.height(36.dp),
        shape = RoundedCornerShape(Radii.pill),
        baseBorder = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        background = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.background.copy(alpha = 0.35f),
        scaleTo = FocusScale.chip,
        onClick = onClick,
    ) {
        Row(
            Modifier.fillMaxHeight().padding(horizontal = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt(
                label.uppercase(),
                cond(12.sp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, 1.4.sp),
                maxLines = 1,
            )
        }
    }
}

/** How far through [program] the clock is, 0 to 1. */
private fun fractionOf(program: Program, nowMs: Long): Float =
    ((nowMs - program.start).toFloat() / (program.stop - program.start).coerceAtLeast(1)).coerceIn(0f, 1f)

/** Whole minutes left in [program], never less than one. */
private fun minutesLeft(program: Program, nowMs: Long): Long =
    ((program.stop - nowMs) / 60_000L).coerceAtLeast(1L)

/** The pseudo-group of the active profile's favourite channels. */
private const val FAVOURITES = "\u2605FAV"
