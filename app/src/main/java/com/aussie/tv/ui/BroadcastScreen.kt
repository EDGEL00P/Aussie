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

/** YouTube Red from brand.youtube, used only on this screen so it reads as YouTube. */
private val TUBE_RED = Color(0xFFFF0033)

/** YouTube's focused-chip white and its "almost black" ink (brand.youtube). */
private val TUBE_WHITE = Color(0xFFF1F1F1)
private val TUBE_INK = Color(0xFF212121)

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

    fun openYouTube(target: String = "https://www.youtube.com") {
        AppsRepository.openYouTube(state.context, target)
    }

    fun submit() {
        val text = query.trim()
        if (text.isEmpty()) return
        scope.launch {
            // Links and @handles keep their dots; plain words get the cleaner.
            state.submitTubeQuery(if (looksLikeLink(text)) text else cleanedQuery(text))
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
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SearchField(
                    query = query,
                    onQueryChange = { query = it },
                    hint = "Search YouTube",
                    modifier = Modifier.width(if (page == null) 240.dp else 460.dp),
                    onSearch = { submit() },
                )
                Spacer(Modifier.width(6.dp))
                IconTile(Glyph.Search) { submit() }
                if (page == null) {
                    Spacer(Modifier.width(8.dp))
                    Row(
                        modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HomeChip("trending") { browse(Browse.Trending) }
                        HomeChip("music") { browse(Browse.Music) }
                        HomeChip("gaming") { browse(Browse.Gaming) }
                        HomeChip("live") { browse(Browse.Live) }
                        HomeChip("subscriptions") { browse(Browse.SignIn) }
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
                    ) { PlayerSpinner() }
                    state.tubeRows.isEmpty() -> EmptyPanel(
                        title = "No Videos Available",
                        message = state.tubeError ?: "No videos are available at the moment.",
                        action = "Try again",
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

        state.tubeResolving?.let { title -> ResolvingOverlay(title) }

        state.tubeNotice?.let { message ->
            BackHandler(enabled = !LocalPlayerActive.current) { state.dismissTubeNotice() }
            Box(Modifier.align(Alignment.TopCenter).padding(top = TabBarHeight + Overlay.edgeV)) {
                Row(
                    Modifier
                        .widthIn(max = 820.dp)
                        .clip(RoundedCornerShape(Radii.md))
                        .background(Color(0xFF24100E))
                        .border(1.dp, TUBE_RED.copy(alpha = 0.75f), RoundedCornerShape(Radii.md))
                        .padding(horizontal = Overlay.pad, vertical = Overlay.gap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Txt(message, body(15.sp, MaterialTheme.colorScheme.onSurface), Modifier.weight(1f), maxLines = 2)
                    Spacer(Modifier.width(Overlay.gap))
                    GhostButton("Close", { state.dismissTubeNotice() }, glyph = Glyph.Close)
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
            Txt("Refreshing...", body(13.sp, MaterialTheme.colorScheme.muted), Modifier.padding(start = 2.dp), maxLines = 1)
        }
        if (state.tubeError != null && rows.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Row(
                Modifier.fillMaxWidth().padding(start = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt(state.tubeError.orEmpty(), body(13.sp, MaterialTheme.colorScheme.muted), Modifier.weight(1f), maxLines = 2)
                Spacer(Modifier.width(8.dp))
                GhostButton("Try again", onRetry, glyph = Glyph.Refresh)
            }
        }
    }
    }
}

/** Where a focused row's thumbnail lands: just under its own header. */
private val ROW_PIVOT = 32.dp

/** Where a focused card lands in its row: at the left edge, past the padding. */
private val CARD_PIVOT = TvLayout.shelfHorizontalPadding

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
        background = if (focused) TUBE_WHITE else Color.White.copy(alpha = 0.10f),
        baseBorder = Color.Transparent,
        focusBorder = TUBE_WHITE,
        scaleTo = 1.04f,
        onFocus = { focused = it },
        onClick = onClick,
    ) {
        Box(Modifier.fillMaxHeight().padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Txt(
                label.uppercase(),
                cond(12.sp, if (focused) TUBE_INK else MaterialTheme.colorScheme.onSurface, 1.6.sp),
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
        background = Color.White.copy(alpha = 0.08f),
        baseBorder = Color.Transparent,
        focusBorder = MaterialTheme.colorScheme.onSurface,
        onClick = onClick,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            GlyphIcon(glyph, 18.dp, MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** YouTube's own corner badge: white digits on a black pill; LIVE is red. */
@Composable
private fun TimeBadge(video: YouTubeVideo, modifier: Modifier = Modifier) {
    val live = video.live
    if (!live && video.durationSec <= 0) return
    Box(
        modifier
            .clip(RoundedCornerShape(Radii.sm))
            .background(if (live) TUBE_RED else Color.Black.copy(alpha = 0.82f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Txt(
            if (live) "LIVE" else durationLabel(video.durationSec),
            body(12.sp, Color.White).copy(fontWeight = FontWeight.SemiBold),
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
    val shape = RoundedCornerShape(Radii.xl)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(176.dp)
            .clip(shape)
            .background(Color.Black)
            .border(1.dp, Color.White.copy(alpha = 0.08f), shape),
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
                    0.00f to Color.Black,
                    0.34f to Color.Black,
                    0.62f to Color.Black.copy(alpha = 0.55f),
                    1.00f to Color.Transparent,
                )
            )
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0.55f to Color.Transparent,
                    1.00f to Color.Black.copy(alpha = 0.55f),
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
                        .background(TUBE_RED),
                    contentAlignment = Alignment.Center,
                ) {
                    GlyphIcon(Glyph.Play, 10.dp, Color.White)
                }
                Spacer(Modifier.width(6.dp))
                Txt("FEATURED", cond(12.sp, MaterialTheme.colorScheme.onSurfaceVariant, 2.4.sp), maxLines = 1)
                Spacer(Modifier.width(8.dp))
                TimeBadge(video)
            }
            Spacer(Modifier.height(8.dp))
            Txt(
                video.title,
                body(24.sp, Color.White).copy(fontWeight = FontWeight.SemiBold, lineHeight = 29.sp),
                maxLines = 2,
            )
            Spacer(Modifier.height(4.dp))
            Txt(
                listOf(video.channel, video.metaLine).filter { it.isNotBlank() }.joinToString("  -  "),
                body(14.sp, Color.White.copy(alpha = 0.66f)),
                maxLines = 1,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Play", { onPlay(video) }, modifier = Modifier.focusRequester(focus), glyph = Glyph.Play)
                GhostButton("Open on YouTube", { onOpen(video.watchUrl) }, glyph = Glyph.Broadcast)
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
                TubeKind.SEARCH, TubeKind.TRENDING ->
                    state.openTubeSearchPage(page.key, page.title)
                TubeKind.CHANNEL -> state.openTubeChannel(page.key)
                TubeKind.PLAYLIST -> state.openTubePlaylist(page.key)
                TubeKind.KIOSK -> state.openTubeKiosk(page.key, page.title)
                TubeKind.SUBSCRIPTIONS -> state.openTubeSubscriptions()
                TubeKind.SIGN_IN -> state.openTubeSignIn()
            }
        }
    }

    // Reflects whether the channel on this page is followed on the box; flipped by the toggle.
    var subscribed by remember(page.channelId) { mutableStateOf(state.isTubeSubscribed(page.channelId)) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BackButton({ state.closeTubePage() })
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Txt(page.title.uppercase(), cond(22.sp, MaterialTheme.colorScheme.onSurface, 2.6.sp), maxLines = 1)
                if (page.subtitle.isNotBlank()) {
                    Txt(page.subtitle, slab(9.sp, MaterialTheme.colorScheme.muted, 1.4.sp), maxLines = 1)
                }
            }
            if (page.items.isNotEmpty()) {
                Txt("${page.items.size} TITLES", slab(10.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.5.sp), maxLines = 1)
                Spacer(Modifier.width(10.dp))
            }
            if (page.kind == TubeKind.CHANNEL && page.channelId.isNotBlank()) {
                GhostButton(
                    if (subscribed) "Subscribed" else "Subscribe",
                    { scope.launch { subscribed = state.toggleTubeSubscription() } },
                    glyph = if (subscribed) Glyph.Check else Glyph.Plus,
                )
                Spacer(Modifier.width(8.dp))
            }
            if (page.kind == TubeKind.SUBSCRIPTIONS) {
                if (state.tubeSignedIn) {
                    GhostButton(
                        "Sign out",
                        { scope.launch { state.signOutTube(); state.openTubeSubscriptions() } },
                        glyph = Glyph.Close,
                    )
                } else {
                    GhostButton("Sign in", { scope.launch { state.openTubeSignIn() } }, glyph = Glyph.Check)
                }
                Spacer(Modifier.width(8.dp))
            }
            GhostButton("Open on YouTube", { onOpenUrl(pageUrl(page)) }, glyph = Glyph.Broadcast)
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
                ) { PlayerSpinner() }
                page.items.isEmpty() && state.tubePageError != null -> EmptyPanel(
                    title = "Page Unavailable",
                    message = state.tubePageError.orEmpty(),
                    action = "Try again",
                    onAction = { retry() },
                )
                page.items.isEmpty() -> EmptyPanel(
                    title = "No Videos Available",
                    message = "This page does not currently have any public videos.",
                    action = "Back",
                    onAction = { state.closeTubePage() },
                )
                else -> LazyColumn(
                    Modifier.fillMaxSize(),
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(TvLayout.shelfRowSpacing),
                    contentPadding = PaddingValues(bottom = TvLayout.shelfEndPadding),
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
                                    if (state.tubePageLoading) "Loading..." else "More",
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
 * Sign-in needs a Google account, which AUSSIE never asks for. The button checks
 * that YouTube answers, then hands the viewer to the official app. A failed
 * check keeps the viewer here with a retry.
 */
@Composable
private fun SignInPanel(state: AppState, onOpen: () -> Unit) {
    val scope = rememberCoroutineScope()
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
            .padding(top = 4.dp, bottom = 12.dp),
    ) {
        Txt("SIGN IN TO YOUTUBE", display(32.sp, MaterialTheme.colorScheme.onSurface, 1.sp), maxLines = 1)
        Spacer(Modifier.height(8.dp))
        Txt(
            "Scan the QR code, or open the address below and enter the code. " +
                "You will sign in on Google's website. AUSSIE does not access your password. " +
                "Search and browsing are available without signing in.",
            body(18.sp, MaterialTheme.colorScheme.onSurfaceVariant),
            Modifier.fillMaxWidth(0.82f),
            maxLines = 4,
        )
        Spacer(Modifier.height(14.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                Modifier
                    .width(188.dp)
                    .height(188.dp)
                    .clip(RoundedCornerShape(Radii.md))
                    .background(Color.White)
                    .padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (qr != null) {
                    Image(
                        bitmap = qr!!,
                        contentDescription = "YouTube sign-in QR code",
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Txt("QR", cond(18.sp, Color.Black.copy(alpha = 0.45f), 2.sp), maxLines = 1)
                }
            }
            Column(Modifier.weight(1f).padding(top = 4.dp)) {
                if (device != null) {
                    Txt(
                        "GO TO",
                        slab(10.sp, MaterialTheme.colorScheme.muted, 1.8.sp),
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(4.dp))
                    Txt(
                        device.verifyUrl.removePrefix("https://").removePrefix("www."),
                        cond(28.sp, MaterialTheme.colorScheme.onSurface, 1.sp),
                        maxLines = 1,
                    )
                    if (device.userCode.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Txt(
                            "CODE",
                            slab(10.sp, MaterialTheme.colorScheme.muted, 1.8.sp),
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(4.dp))
                        Txt(device.userCode, display(48.sp, MaterialTheme.colorScheme.primary, 6.sp), maxLines = 1)
                    }
                } else {
                    Txt("Starting sign-in...", body(20.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 1)
                }
                if (!status.isNullOrBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Txt(status, body(15.sp, MaterialTheme.colorScheme.muted), maxLines = 4)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton(
                "Start over",
                { scope.launch { state.startTubeSignIn() } },
                modifier = Modifier.focusRequester(startFocus),
                glyph = Glyph.Refresh,
            )
            GhostButton("Open YouTube", onOpen, glyph = Glyph.Broadcast)
        }
    }
}

@Composable
private fun ListingVideoRow(video: YouTubeVideo, onClick: () -> Unit) {
    Focusable(
        modifier = Modifier.fillMaxWidth().height(108.dp),
        shape = RoundedCornerShape(Radii.lg),
        background = Color.Black.copy(alpha = 0.30f),
        baseBorder = Color.Transparent,
        focusBorder = MaterialTheme.colorScheme.onSurface,
        scaleTo = 1.02f,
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
        background = Color.Black.copy(alpha = 0.34f),
        baseBorder = Color.Transparent,
        focusBorder = MaterialTheme.colorScheme.onSurface,
        scaleTo = 1.02f,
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
                        Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f)))
                    )
                )
            }
            Column(
                Modifier.weight(1f).fillMaxHeight().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Txt(item.title, body(18.sp, MaterialTheme.colorScheme.onSurface).copy(fontWeight = FontWeight.Medium), maxLines = 2)
                Spacer(Modifier.height(4.dp))
                Txt(item.line, slab(9.sp, MaterialTheme.colorScheme.primary, 1.4.sp), maxLines = 1)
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
    page.kind == TubeKind.SEARCH || page.kind == TubeKind.TRENDING ->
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
                    top = TvLayout.shelfTopPadding,
                    bottom = TvLayout.shelfBottomPadding,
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
            body(19.sp, TUBE_WHITE).copy(fontWeight = FontWeight.SemiBold),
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
            shape = RoundedCornerShape(Radii.xl),
            background = Color.White.copy(alpha = 0.06f),
            baseBorder = Color.Transparent,
            focusBorder = TUBE_WHITE,
            scaleTo = 1.04f,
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
                body(14.sp, if (focused) Color.White else MaterialTheme.colorScheme.onSurface)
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

/** The player's plain spinner, so a video that is resolving looks the same here. */
@Composable
private fun ResolvingOverlay(title: String) {
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.74f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 720.dp).padding(horizontal = Overlay.edgeH),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PlayerSpinner(size = 44.dp)
            Spacer(Modifier.height(Overlay.pad))
            Txt(title, body(17.sp, PAPER), maxLines = 2)
            Spacer(Modifier.height(Space.xxs))
            Txt("Preparing stream...", cond(12.sp, PAPER_DIM, 2.sp), maxLines = 1)
        }
    }
}

private val YT_QUERY_PREFIX = Regex("""(?i)^\s*(youtube|yt)\b""")

/** "youtube cats" is a routing hint, not part of the search. */
private fun cleanedQuery(raw: String): String {
    val base = SearchText.searchPhrase(raw)
    return base.replace(YT_QUERY_PREFIX, "").trim().ifBlank { base }
}

private fun looksLikeLink(raw: String): Boolean {
    val text = raw.trim()
    return text.startsWith("@") || text.startsWith("http://") || text.startsWith("https://") ||
        text.contains("youtube.com", true) || text.contains("youtu.be", true)
}
