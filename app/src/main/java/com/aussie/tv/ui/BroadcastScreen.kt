package com.aussie.tv.ui

import android.net.Uri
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.Image
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aussie.tv.data.AppState
import com.aussie.tv.data.QrCode
import com.aussie.tv.DebugSeed
import com.aussie.tv.R
import com.aussie.tv.data.AppsRepository
import com.aussie.tv.data.Net
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.SearchText
import com.aussie.tv.data.TubeItem
import com.aussie.tv.data.TubeKind
import com.aussie.tv.data.TubePage
import com.aussie.tv.data.TubeTab
import com.aussie.tv.data.YouTubeRow
import com.aussie.tv.data.YouTubeVideo
import com.aussie.tv.data.durationLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Browse { Trending, Music, Gaming, Live, SignIn }

/**
 * YouTube hub. NewPipeExtractor supplies the real thumbnails, titles, channels
 * and playable stream; Media3 plays it full screen without leaving the
 * launcher. Search, channels, playlists, tabs and every YouTube link open in
 * this screen. The official app stays one button away.
 */
@Composable
fun BroadcastScreen(
    state: AppState,
    prefs: Prefs,
    onTab: (Tab) -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val page = state.tubeView
    // One scroll state per page. Back keeps the page whole, so it also keeps
    // the place the viewer had scrolled to.
    val pageScroll = remember { HashMap<String, LazyListState>() }
    fun scrollKey(page: TubePage): String =
        "${page.kind}:${page.key}:${page.activeTab.orEmpty()}"
    // The box stays on for days, so the map keeps only what Back can still
    // show: the pages on the stack and the open one. A page that drops off the
    // stack also drops its scroll state.
    SideEffect {
        val live = state.tubeLivePages.mapTo(HashSet()) { scrollKey(it) }
        pageScroll.keys.retainAll(live)
    }

    LaunchedEffect(Unit) {
        state.loadTube()
        // Debug builds can open a page straight away, for the render audit.
        when (DebugSeed.tubePage) {
            "signin" -> state.openTubeSignIn()
            "search" -> state.openTubeSearchPage("lofi", "Lofi")
            "gaming" -> state.openTubeKiosk("trending_gaming", "Gaming")
        }
    }
    BackHandler(enabled = (page != null) && !LocalPlayerActive.current) { state.closeTubePage() }

    val heroFocus = remember { FocusRequester() }

    // Coming back from a page: put the viewer on the featured video, not nowhere.
    var hadPage by remember { mutableStateOf(false) }
    LaunchedEffect(page) {
        if (page == null && hadPage) {
            delay(60)
            runCatching { heroFocus.requestFocus() }
        }
        hadPage = page != null
    }

    fun openYouTube(target: String = "https://www.youtube.com") {
        AppsRepository.openYouTube(state.context, target)
    }

    fun submit() {
        val text = query.trim()
        if (text.isEmpty()) return
        scope.launch {
            // Links and @handles route themselves; plain words are a search.
            state.submitTubeQuery(text)
        }
    }

    fun browse(which: Browse) {
        scope.launch {
            when (which) {
                Browse.Trending -> state.openTubeSearchPage("trending videos", "Trending")
                Browse.Music -> state.openTubeSearchPage("music videos", "Music")
                Browse.Gaming -> state.openTubeKiosk("trending_gaming", "Gaming")
                Browse.Live -> state.openTubeKiosk("live", "Live")
                Browse.SignIn -> state.openTubeSubscriptions()
            }
        }
    }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            // One compact bar: search, the browse chips, the official app. The
            // chips stay put while the feed scrolls, as YouTube's own chip bar does.
            Row(
                Modifier.fillMaxWidth().heightIn(min = TabBarHeight),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SearchField(
                    query = query,
                    onQueryChange = { query = it },
                    hint = stringResource(R.string.tube_search_hint),
                    modifier = Modifier.width(if (page == null) 240.dp else 460.dp),
                    onSearch = { submit() },
                )
                Spacer(Modifier.width(6.dp))
                IconTile(Glyph.Search) { submit() }
                if (page == null) {
                    Spacer(Modifier.width(8.dp))
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = Space.xs, vertical = Space.xxs),
                        horizontalArrangement = Arrangement.spacedBy(Space.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HomeChip(stringResource(R.string.tube_chip_trending)) { browse(Browse.Trending) }
                        HomeChip(stringResource(R.string.tube_chip_music)) { browse(Browse.Music) }
                        HomeChip(stringResource(R.string.tube_chip_gaming)) { browse(Browse.Gaming) }
                        HomeChip(stringResource(R.string.tube_chip_live)) { browse(Browse.Live) }
                        HomeChip(stringResource(R.string.tube_chip_subscriptions)) { browse(Browse.SignIn) }
                    }
                    Spacer(Modifier.width(8.dp))
                    IconTile(Glyph.Broadcast) { openYouTube() }
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }

            Spacer(Modifier.height(TvLayout.contentTopGap))

            Box(Modifier.weight(1f)) {
                when {
                    page != null -> TubePageView(
                        state = state,
                        page = page,
                        listState = pageScroll.getOrPut(scrollKey(page)) { LazyListState() },
                        scope = scope,
                        onPlay = { scope.launch { state.playTube(it) } },
                        onOpenUrl = { openYouTube(it) },
                    )
                    state.tubeRows.isEmpty() && state.tubeLoading -> Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        LoadingPanel(
                            title = stringResource(R.string.tube_loading_title),
                            source = stringResource(R.string.tube_source),
                            onRetry = { scope.launch { state.loadTube(force = true) } },
                        )
                    }
                    state.tubeRows.isEmpty() -> EmptyPanel(
                        title = stringResource(R.string.tube_empty_title),
                        message = state.tubeError ?: stringResource(R.string.tube_empty_message),
                        action = stringResource(R.string.tube_action_try_again),
                        onAction = { scope.launch { state.loadTube(force = true) } },
                    )
                    else -> Feed(
                        state = state,
                        heroFocus = heroFocus,
                        onPlay = { scope.launch { state.playTube(it) } },
                        onOpen = { openYouTube(it) },
                        onRetry = { scope.launch { state.loadTube(force = true) } },
                    )
                }
            }
        }

        state.tubeNotice?.let { message ->
            BackHandler(enabled = !LocalPlayerActive.current) { state.dismissTubeNotice() }
            Box(Modifier.align(Alignment.TopCenter).padding(top = TabBarHeight + Space.xs)) {
                Row(
                    Modifier
                        .widthIn(max = 820.dp)
                        .clip(RoundedCornerShape(Radii.md))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(Radii.md))
                        .padding(horizontal = Overlay.pad, vertical = Overlay.gap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Txt(message, body(15.sp, MaterialTheme.colorScheme.onSurface), Modifier.weight(1f), maxLines = 2)
                    Spacer(Modifier.width(Overlay.gap))
                    GhostButton(stringResource(R.string.tube_action_close), { state.dismissTubeNotice() }, glyph = Glyph.Close)
                }
            }
        }
    }
}

/** Home: one wide featured video, then YouTube-style rows. */
@Composable
private fun Feed(
    state: AppState,
    heroFocus: FocusRequester,
    onPlay: (YouTubeVideo) -> Unit,
    onOpen: (String) -> Unit,
    onRetry: () -> Unit,
) {
    val rows = state.tubeRows
    val hero = state.tubeHero
    val density = LocalDensity.current
    val rowPivot = remember(density) { with(density) { ROW_PIVOT.toPx() } }

    CompositionLocalProvider(LocalBringIntoViewSpec provides remember(rowPivot) { RowSnapSpec(rowPivot) }) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = TvLayout.shelfEndPadding),
    ) {
        if (hero != null) {
            HeroCard(hero, heroFocus, onPlay, onOpen)
            Spacer(Modifier.height(TvLayout.shelfRowSpacing))
        }
        rows.forEach { row ->
            VideoRow(row, onPlay)
            Spacer(Modifier.height(TvLayout.shelfRowSpacing))
        }
        if (state.tubeLoading) {
            Spacer(Modifier.height(2.dp))
            Txt(stringResource(R.string.tube_refreshing), body(13.sp, MaterialTheme.colorScheme.muted), Modifier.padding(start = 2.dp), maxLines = 1)
        }
        if (state.tubeError != null && rows.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Row(
                Modifier.fillMaxWidth().padding(start = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt(state.tubeError.orEmpty(), body(13.sp, MaterialTheme.colorScheme.muted), Modifier.weight(1f), maxLines = 2)
                Spacer(Modifier.width(8.dp))
                GhostButton(stringResource(R.string.tube_action_try_again), onRetry, glyph = Glyph.Refresh)
            }
        }
    }
    }
}

/** Where a focused row's thumbnail lands: just under its own header. */
private val ROW_PIVOT = 32.dp

/** Where a focused card lands in its row: at the left edge, past the padding. */
private val CARD_PIVOT = Space.xs

/**
 * Vertical feed scrolling, YouTube-TV style: nothing moves while the focused
 * item is fully on screen; otherwise its row snaps so the header shows above it
 * and the titles below it, instead of the minimum nudge that half-clips rows.
 */
private class RowSnapSpec(private val pivot: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val visible = offset >= 0f && offset + size <= containerSize
        return if (visible) 0f else offset - pivot
    }
}

/** Horizontal row scrolling: the focused card always pins to the left edge. */
private class CardPivotSpec(private val pivot: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        offset - pivot
}

/** Text-only pill, like YouTube's chip bar. Focus inverts it to white. */
@Composable
private fun HomeChip(label: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Focusable(
        modifier = Modifier.height(34.dp),
        shape = RoundedCornerShape(Radii.lg),
        background = if (focused) MaterialTheme.colorScheme.focus else MaterialTheme.colorScheme.outlineVariant,
        baseBorder = Color.Transparent,
        focusBorder = Color.Transparent,
        scaleTo = FocusScale.chip,
        onFocus = { focused = it },
        onClick = onClick,
    ) {
        Box(Modifier.fillMaxHeight().padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Txt(
                label.uppercase(),
                cond(12.sp, if (focused) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface, 1.6.sp),
                maxLines = 1,
            )
        }
    }
}

/** Square icon button for the top bar. */
@Composable
private fun IconTile(glyph: Glyph, onClick: () -> Unit) {
    Focusable(
        modifier = Modifier.width(44.dp).height(40.dp),
        shape = RoundedCornerShape(Radii.md),
        background = MaterialTheme.colorScheme.outlineVariant,
        baseBorder = Color.Transparent,
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.chip,
        onClick = onClick,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            GlyphIcon(glyph, 18.dp, MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** How YouTube's own corner badge reads: white digits on a dark pill; LIVE is the accent. */
@Composable
private fun TimeBadge(video: YouTubeVideo, modifier: Modifier = Modifier) {
    val live = video.live
    if (!live && video.durationSec <= 0) return
    Box(
        modifier
            .clip(RoundedCornerShape(Radii.sm))
            .background(if (live) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.scrim.copy(alpha = 0.82f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Txt(
            if (live) stringResource(R.string.tube_live) else durationLabel(video.durationSec),
            body(12.sp, MaterialTheme.colorScheme.onSurface).copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
        )
    }
}

@Composable
private fun HeroCard(
    video: YouTubeVideo,
    focus: FocusRequester,
    onPlay: (YouTubeVideo) -> Unit,
    onOpen: (String) -> Unit,
) {
    // Non-focusable outer frame so the inner Play / Open buttons own focus cleanly with no nested Focusable trap.
    val shape = RoundedCornerShape(Radii.md)
    val scrim = MaterialTheme.colorScheme.scrim
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(176.dp)
            .clip(shape)
            .background(scrim)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
    ) {
        // Art sits on the right two thirds; the left third is a clean text panel,
        // the billboard layout YouTube and Google TV use for a featured title.
        RemoteImage(
            url = video.heroArt,
            label = video.title,
            modifier = Modifier.fillMaxHeight().fillMaxWidth(0.68f).align(Alignment.CenterEnd),
            contentScale = ContentScale.Crop,
            fallbackUrl = video.thumbnail,
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    0.00f to scrim,
                    0.34f to scrim,
                    0.62f to scrim.copy(alpha = 0.55f),
                    1.00f to Color.Transparent,
                )
            )
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0.55f to Color.Transparent,
                    1.00f to scrim.copy(alpha = 0.55f),
                )
            )
        )

        Column(
            Modifier.align(Alignment.CenterStart).padding(horizontal = 18.dp).widthIn(max = 520.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .width(26.dp)
                        .height(18.dp)
                        .clip(RoundedCornerShape(Radii.xs))
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    GlyphIcon(Glyph.Play, 10.dp, MaterialTheme.colorScheme.focus)
                }
                Spacer(Modifier.width(6.dp))
                Txt(stringResource(R.string.tube_featured), cond(12.sp, MaterialTheme.colorScheme.onSurfaceVariant, 2.4.sp), maxLines = 1)
                Spacer(Modifier.width(8.dp))
                TimeBadge(video)
            }
            Spacer(Modifier.height(8.dp))
            Txt(
                video.title,
                body(24.sp, MaterialTheme.colorScheme.onSurface).copy(fontWeight = FontWeight.SemiBold, lineHeight = 29.sp),
                maxLines = 2,
            )
            Spacer(Modifier.height(4.dp))
            Txt(
                listOf(video.channel, video.metaLine).filter { it.isNotBlank() }.joinToString("  -  "),
                body(14.sp, MaterialTheme.colorScheme.onSurfaceVariant),
                maxLines = 1,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(stringResource(R.string.tube_action_play), { onPlay(video) }, modifier = Modifier.focusRequester(focus), glyph = Glyph.Play)
                GhostButton(stringResource(R.string.tube_action_open), { onOpen(video.watchUrl) }, glyph = Glyph.Broadcast)
            }
        }
    }
}

// ---- Pages: search, kiosks, channels, playlists ----

@Composable
private fun TubePageView(
    state: AppState,
    page: TubePage,
    listState: LazyListState,
    scope: CoroutineScope,
    onPlay: (YouTubeVideo) -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    fun retry() {
        scope.launch {
            when (page.kind) {
                TubeKind.SEARCH ->
                    state.openTubeSearchPage(page.key, page.title)
                TubeKind.CHANNEL -> {
                    // Retry the tab the viewer was on, not the default one.
                    val tab = page.tabs.firstOrNull { it.url == page.activeTab }
                    if (tab != null) state.openTubeTab(tab, force = true)
                    else state.openTubeChannel(page.key)
                }
                TubeKind.PLAYLIST -> state.openTubePlaylist(page.key)
                TubeKind.KIOSK -> state.openTubeKiosk(page.key, page.title)
                TubeKind.SUBSCRIPTIONS -> state.openTubeSubscriptions()
                TubeKind.SIGN_IN -> state.openTubeSignIn()
            }
        }
    }

    // Reflects whether the channel on this page is followed on the box; flipped by the toggle.
    var subscribed by remember(page.channelId) { mutableStateOf(state.isTubeSubscribed(page.channelId)) }

    // A new page takes focus on its Back button: the list may still be loading,
    // and leaving nothing focused drops the viewer on the top nav instead.
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(page.kind, page.key, page.activeTab) {
        runCatching { backFocus.requestFocus() }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().height(Overlay.row),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BackButton({ state.closeTubePage() }, Modifier.focusRequester(backFocus))
            Spacer(Modifier.width(Space.xs))
            Column(Modifier.weight(1f)) {
                Txt(page.title.uppercase(), cond(22.sp, MaterialTheme.colorScheme.onSurface, 2.6.sp), maxLines = 1)
                if (page.subtitle.isNotBlank()) {
                    Txt(page.subtitle, body(12.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                }
            }
            if (page.items.isNotEmpty()) {
                Txt(stringResource(R.string.tube_titles_count, page.items.size), labelCaps(12.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 1)
                Spacer(Modifier.width(Space.xs))
            }
            if (page.kind == TubeKind.CHANNEL && page.channelId.isNotBlank()) {
                GhostButton(
                    if (subscribed) stringResource(R.string.tube_subscribed) else stringResource(R.string.tube_subscribe),
                    { scope.launch { subscribed = state.toggleTubeSubscription() } },
                    glyph = if (subscribed) Glyph.Check else Glyph.Plus,
                )
                Spacer(Modifier.width(8.dp))
            }
            if (page.kind == TubeKind.SUBSCRIPTIONS) {
                if (state.tubeSignedIn) {
                    GhostButton(
                        stringResource(R.string.tube_sign_out),
                        { scope.launch { state.signOutTube(); state.openTubeSubscriptions() } },
                        glyph = Glyph.Close,
                    )
                } else {
                    GhostButton(stringResource(R.string.tube_sign_in), { scope.launch { state.openTubeSignIn() } }, glyph = Glyph.Check)
                }
                Spacer(Modifier.width(8.dp))
            }
            if (page.kind != TubeKind.SIGN_IN) {
                GhostButton(stringResource(R.string.tube_action_open), { onOpenUrl(pageUrl(page)) }, glyph = Glyph.Broadcast)
            }
        }

        if (page.kind == TubeKind.SIGN_IN) {
            SignInPanel(state, onOpen = { onOpenUrl("https://www.youtube.com/feed/subscriptions") })
            return@Column
        }

        if (page.tabs.isNotEmpty()) {
            SegmentBar(
                options = page.tabs.map { it.label },
                selected = page.tabs.firstOrNull { it.url == page.activeTab }?.label.orEmpty(),
                onSelect = { label ->
                    page.tabs.firstOrNull { it.label == label }?.let { tab ->
                        scope.launch { state.openTubeTab(tab) }
                    }
                },
            )
            Spacer(Modifier.height(TvLayout.contentTopGap))
        }

        if (state.tubePageError != null && page.items.isNotEmpty()) {
            Txt(state.tubePageError.orEmpty(), body(12.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
            Spacer(Modifier.height(2.dp))
        }

        Box(Modifier.weight(1f)) {
            when {
                page.items.isEmpty() && state.tubePageLoading -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    LoadingPanel(
                        title = page.title.uppercase(),
                        source = stringResource(R.string.tube_source),
                        onRetry = { retry() },
                        onBack = { state.closeTubePage() },
                    )
                }
                page.items.isEmpty() && state.tubePageError != null -> EmptyPanel(
                    title = stringResource(R.string.tube_page_unavailable),
                    message = state.tubePageError.orEmpty(),
                    action = stringResource(R.string.tube_action_try_again),
                    onAction = { retry() },
                )
                page.items.isEmpty() -> EmptyPanel(
                    title = stringResource(R.string.tube_empty_title),
                    message = stringResource(R.string.tube_page_empty_message),
                    action = stringResource(R.string.tube_action_back),
                    onAction = { state.closeTubePage() },
                )
                else -> LazyColumn(
                    Modifier.fillMaxSize(),
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(TvLayout.shelfRowSpacing),
                    contentPadding = PaddingValues(start = Space.xs, end = Space.xs, top = Space.xxs, bottom = TvLayout.shelfEndPadding),
                ) {
                    items(page.items.distinctBy(::itemKey), key = { itemKey(it) }) { item ->
                        when (item) {
                            is TubeItem.Video -> ListingVideoRow(item.video) { onPlay(item.video) }
                            is TubeItem.Shelf -> ShelfRow(item) {
                                scope.launch {
                                    if (item.channel) {
                                        state.openTubeChannel(item.url)
                                    } else {
                                        state.openTubePlaylist(item.url)
                                    }
                                }
                            }
                        }
                    }
                    // The cursor decides, not the page flag: a MORE button that
                    // cannot load is worse than no button.
                    if (state.tubeHasMore) {
                        item(key = "more") {
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                PrimaryButton(
                                    if (state.tubePageLoading) stringResource(R.string.tube_loading_more) else stringResource(R.string.tube_more),
                                    { scope.launch { state.moreTube() } },
                                    glyph = if (state.tubePageLoading) Glyph.Refresh else Glyph.Plus,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Sign-in never asks for a password. AUSSIE shows the code Google minted for
 * this TV and waits for the viewer to approve it on a phone; the poll keeps
 * running when focus moves, and stops when the panel leaves or the grant lands.
 */
@Composable
private fun SignInPanel(state: AppState, onOpen: () -> Unit) {
    val device = state.tubeDevice
    val status = state.tubeAuthStatus
    val startFocus = remember { FocusRequester() }
    var qr by remember(device?.scanUrl) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(device?.scanUrl) {
        val url = device?.scanUrl ?: return@LaunchedEffect
        qr = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            QrCode.toBitmap(url, 360)?.asImageBitmap()
        }
    }

    // Begin the device-code flow when the panel appears; polling ends when it leaves.
    LaunchedEffect(Unit) { state.startTubeSignIn() }
    LaunchedEffect(Unit) {
        delay(240)
        runCatching { startFocus.requestFocus() }
    }
    DisposableEffect(Unit) {
        onDispose { state.cancelTubeSignIn() }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Space.xs, vertical = Space.sm),
    ) {
        Txt(stringResource(R.string.tube_sign_in_title), display(30.sp, MaterialTheme.colorScheme.onSurface, 1.sp), maxLines = 1)
        Spacer(Modifier.height(Space.xxs))
        Txt(
            stringResource(R.string.tube_sign_in_body),
            body(16.sp, MaterialTheme.colorScheme.onSurfaceVariant),
            Modifier.fillMaxWidth(0.78f),
            maxLines = 2,
        )
        Spacer(Modifier.height(Space.xs))
        Row(
            horizontalArrangement = Arrangement.spacedBy(Space.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .width(150.dp)
                    .height(150.dp)
                    .clip(RoundedCornerShape(Radii.md))
                    .background(PlayerPaper)
                    .padding(6.dp),
                contentAlignment = Alignment.Center,
            ) {
                val qrImage = qr
                if (qrImage != null) {
                    Image(
                        bitmap = qrImage,
                        contentDescription = stringResource(R.string.tube_qr_description),
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                if (device != null) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Column(Modifier.weight(1f)) {
                            Txt(stringResource(R.string.tube_go_to), labelCaps(12.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                            Spacer(Modifier.height(2.dp))
                            Txt(
                                device.verifyUrl.removePrefix("https://").removePrefix("www."),
                                cond(24.sp, MaterialTheme.colorScheme.onSurface, 1.sp),
                                maxLines = 1,
                            )
                        }
                        if (device.userCode.isNotBlank()) {
                            Spacer(Modifier.width(Space.sm))
                            Column {
                                Txt(stringResource(R.string.tube_code), labelCaps(12.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                                Spacer(Modifier.height(2.dp))
                                Txt(device.userCode, display(40.sp, MaterialTheme.colorScheme.primary, 5.sp), maxLines = 1)
                            }
                        }
                    }
                } else {
                    Txt(stringResource(R.string.tube_starting), body(18.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 1)
                }
                if (!status.isNullOrBlank()) {
                    Spacer(Modifier.height(Space.xs))
                    Txt(status, body(14.sp, MaterialTheme.colorScheme.muted), maxLines = 2)
                }
                Spacer(Modifier.height(Space.xs))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    PrimaryButton(
                        stringResource(R.string.tube_start_over),
                        { state.startTubeSignIn() },
                        modifier = Modifier.focusRequester(startFocus),
                        glyph = Glyph.Refresh,
                    )
                    GhostButton(stringResource(R.string.tube_open_youtube), onOpen, glyph = Glyph.Broadcast)
                }
            }
        }
    }
}

@Composable
private fun ListingVideoRow(video: YouTubeVideo, onClick: () -> Unit) {
    Focusable(
        modifier = Modifier.fillMaxWidth().height(108.dp),
        shape = RoundedCornerShape(Radii.lg),
        background = MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f),
        baseBorder = Color.Transparent,
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.row,
        onClick = onClick,
    ) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(192.dp).fillMaxHeight()) {
                RemoteImage(
                    url = video.thumbnail,
                    label = video.title,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
                TimeBadge(video, Modifier.align(Alignment.BottomEnd).padding(6.dp))
            }
            Column(
                Modifier.weight(1f).fillMaxHeight().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Txt(video.title, body(18.sp, MaterialTheme.colorScheme.onSurface).copy(fontWeight = FontWeight.Medium), maxLines = 2)
                Spacer(Modifier.height(4.dp))
                Txt(video.channel, body(13.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 1)
                if (video.metaLine.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Txt(video.metaLine, body(13.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                }
            }
            Box(Modifier.width(48.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                GlyphIcon(Glyph.Play, 24.dp, MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun ShelfRow(item: TubeItem.Shelf, onClick: () -> Unit) {
    Focusable(
        modifier = Modifier.fillMaxWidth().height(108.dp),
        shape = RoundedCornerShape(Radii.lg),
        background = MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f),
        baseBorder = Color.Transparent,
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.row,
        onClick = onClick,
    ) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(192.dp).fillMaxHeight()) {
                RemoteImage(
                    url = item.thumbnail,
                    label = item.title,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(listOf(Color.Transparent, MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f)))
                    )
                )
            }
            Column(
                Modifier.weight(1f).fillMaxHeight().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Txt(item.title, body(18.sp, MaterialTheme.colorScheme.onSurface).copy(fontWeight = FontWeight.Medium), maxLines = 2)
                Spacer(Modifier.height(4.dp))
                Txt(item.line, labelCaps(12.sp, MaterialTheme.colorScheme.primary), maxLines = 1)
            }
            Box(Modifier.width(48.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                GlyphIcon(if (item.channel) Glyph.Apps else Glyph.Arrow, 24.dp, MaterialTheme.colorScheme.primary)
            }
        }
    }
}

private fun itemKey(item: TubeItem): String = when (item) {
    is TubeItem.Video -> "v:${item.video.videoId}"
    is TubeItem.Shelf -> "s:${item.url}"
}

private fun pageUrl(page: TubePage): String = when {
    page.key.startsWith("http://") || page.key.startsWith("https://") -> page.key
    page.kind == TubeKind.SEARCH ->
        "https://www.youtube.com/results?search_query=" + Uri.encode(page.key)
    // A kiosk page hands the official app the tab it shows, not the home page.
    page.kind == TubeKind.KIOSK -> when (page.key) {
        "trending_gaming" -> "https://www.youtube.com/gaming"
        "live" -> "https://www.youtube.com/live"
        else -> "https://www.youtube.com/results?search_query=" + Uri.encode(page.title)
    }
    page.kind == TubeKind.SUBSCRIPTIONS -> "https://www.youtube.com/feed/subscriptions"
    else -> "https://www.youtube.com"
}

// ---- Home rows ----

@Composable
private fun VideoRow(row: YouTubeRow, onPlay: (YouTubeVideo) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        RowHeader(row.title)
        Spacer(Modifier.height(TvLayout.shelfTopPadding))
        // Four cards and a sliver of the fifth: the sliver says the row scrolls.
        // The padding leaves room for the focus scale so the ring is never cut.
        val density = LocalDensity.current
        val pivot = remember(density) { with(density) { CARD_PIVOT.toPx() } }
        CompositionLocalProvider(LocalBringIntoViewSpec provides remember(pivot) { CardPivotSpec(pivot) }) {
            LazyRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(TvLayout.shelfCardGap),
                contentPadding = PaddingValues(
                    start = CARD_PIVOT,
                    end = CARD_PIVOT,
                    top = Space.xs,
                    bottom = Space.xs,
                ),
            ) {
                items(row.items.distinctBy { it.videoId }, key = { it.videoId }) { video ->
                    VideoCard(video, Modifier.width(CARD_WIDTH)) { onPlay(video) }
                }
            }
        }
    }
}

private val CARD_WIDTH = 200.dp

@Composable
private fun RowHeader(title: String) {
    Row(
        Modifier.fillMaxWidth().height(22.dp).padding(start = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(
            title,
            body(19.sp, MaterialTheme.colorScheme.onSurface).copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1,
        )
    }
}

/**
 * YouTube's TV card: the thumbnail is the focus target and takes the ring and
 * the lift; the title sits beneath it on the page, with no panel, and brightens
 * with focus.
 */
@Composable
private fun VideoCard(video: YouTubeVideo, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(modifier) {
        Focusable(
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
            shape = RoundedCornerShape(Radii.md),
            background = MaterialTheme.colorScheme.outlineVariant,
            baseBorder = Color.Transparent,
            focusBorder = MaterialTheme.colorScheme.focus,
            scaleTo = FocusScale.card,
            onFocus = { focused = it },
            onClick = onClick,
        ) {
            RemoteImage(
                url = video.thumbnail,
                label = video.title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            TimeBadge(video, Modifier.align(Alignment.BottomEnd).padding(6.dp))
        }
        Spacer(Modifier.height(6.dp))
        Column(Modifier.padding(horizontal = 2.dp)) {
            Txt(
                video.title,
                body(14.sp, if (focused) MaterialTheme.colorScheme.focus else MaterialTheme.colorScheme.onSurface)
                    .copy(fontWeight = FontWeight.Medium, lineHeight = 18.sp),
                maxLines = 2,
            )
            Spacer(Modifier.height(2.dp))
            Txt(
                video.channel,
                body(12.sp, if (focused) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.muted).copy(lineHeight = 16.sp),
                maxLines = 1,
            )
            Txt(video.metaLine, body(12.sp, MaterialTheme.colorScheme.muted).copy(lineHeight = 16.sp), maxLines = 1)
        }
    }
}

/** Resolving a stream: one focusable action, so the D-pad cannot roam behind it. */
@Composable
fun ResolvingOverlay(title: String, onCancel: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    BackHandler { onCancel() }
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.74f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 720.dp).padding(horizontal = Space.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PlayerSpinner(size = 44.dp)
            Spacer(Modifier.height(Overlay.pad))
            Txt(title, body(17.sp, MaterialTheme.colorScheme.onSurface), maxLines = 2)
            Spacer(Modifier.height(Space.xxs))
            Txt(stringResource(R.string.tube_preparing), cond(12.sp, MaterialTheme.colorScheme.onSurfaceVariant, 2.sp), maxLines = 1)
            Spacer(Modifier.height(Overlay.gap))
            GhostButton(stringResource(R.string.tube_cancel), onCancel, Modifier.focusRequester(focus), glyph = Glyph.Close)
        }
    }
}
