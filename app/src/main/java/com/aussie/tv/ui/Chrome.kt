package com.aussie.tv.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import com.aussie.tv.R
import com.aussie.tv.data.Forecast
import com.aussie.tv.data.NowPlaying
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * The bar's tabs, in the order the viewer meets them: what to watch first, then
 * the tools. `tools` marks the second group, so the bar can put a gap between
 * the two instead of leaving seven equal labels in one run.
 */
enum class Tab(
    val label: String,
    @StringRes val labelRes: Int,
    val index: String,
    val glyph: Glyph,
    val tools: Boolean = false,
) {
    Home("Home", R.string.tab_home, "01", Glyph.Home),
    Live("Live TV", R.string.tab_live, "02", Glyph.Live),
    Sports("Sports", R.string.tab_sports, "03", Glyph.Trophy),
    Cinema("On Demand", R.string.tab_cinema, "04", Glyph.Cinema),
    Broadcast("YouTube", R.string.tab_broadcast, "05", Glyph.Broadcast),
    Apps("Apps", R.string.tab_apps, "06", Glyph.Apps, tools = true),
    Options("Settings", R.string.tab_options, "07", Glyph.Options, tools = true),
}

fun shortWeather(code: Int): String = when (code) {
    0 -> "CLEAR"
    1, 2 -> "FAIR"
    3 -> "CLOUD"
    45, 48 -> "FOG"
    51, 53, 55, 56, 57 -> "DRIZZLE"
    61, 63, 65, 66, 67, 80, 81, 82 -> "RAIN"
    71, 73, 75, 77, 85, 86 -> "SNOW"
    95, 96, 99 -> "STORM"
    else -> "SKY"
}

/**
 * The one header bar, one line, the way Google TV and the big streaming apps draw
 * their menu: tabs with a gold rule under the selected one, then the clock,
 * weather and search. A gap splits the watch tabs from the tools (Apps, Options),
 * so the eye reads two groups. Root paints the dark scrim behind this row, full
 * width and outside the safe frame; the row places only the labels in the frame.
 */
@Composable
fun TopNav(
    current: Tab,
    clock24: Boolean,
    weather: Forecast?,
    activeFocus: FocusRequester? = null,
    nowPlaying: NowPlaying? = null,
    onMiniPlayer: () -> Unit = {},
    onRecents: () -> Unit = {},
    onSelect: (Tab) -> Unit,
    onSearch: () -> Unit = {},
    onBack: (() -> Unit)? = null,
) {
    val tabLabels = Tab.entries.associateWith { stringResource(it.labelRes) }
    val moreLabel = stringResource(R.string.tab_more)
    Row(
        // No side padding here: this bar already sits inside Root's page-padded
        // column. Adding the inset again would double it and pull the tabs off
        // the content's left edge.
        Modifier
            .fillMaxWidth()
            .padding(vertical = BarPadV),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            NavIconButton(Glyph.Back, onBack, size = 28.dp, icon = 14.dp)
            Spacer(Modifier.width(6.dp))
        }
        // Patina's pattern: measure the labels, show the ones that fit, and put the
        // rest behind one MORE button. Nothing is clipped and nothing scrolls away
        // unseen, whatever the font scale or the length of a tab name.
        BoxWithConstraints(Modifier.weight(1f)) {
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current
            val labelStyle = cond(15.sp, MaterialTheme.colorScheme.onSurface, 0.2.sp)
            val fit = remember(maxWidth, density, tabLabels, moreLabel) {
                fun width(text: String): Dp = with(density) {
                    measurer.measure(text, labelStyle).size.width.toDp()
                } + 24.dp
                val more = width(moreLabel) + 4.dp
                val visible = mutableListOf<Tab>()
                // The room the track really takes: its own side padding, the 1 dp
                // between every two tabs, and the group gap before the tools.
                var used = TrackPad * 2
                for ((index, tab) in Tab.entries.withIndex()) {
                    val room = maxWidth - if (index < Tab.entries.lastIndex) more else 0.dp
                    if (index > 0) used += TabSpace
                    if (tab.tools && index > 0 && !Tab.entries[index - 1].tools) {
                        used += TabGroupGap - TabSpace
                    }
                    val next = width(tabLabels.getValue(tab))
                    if (used + next > room) break
                    used += next
                    visible += tab
                }
                visible to Tab.entries.filterNot { it in visible }
            }
            var moreOpen by remember { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TabTrack(current, activeFocus, onSelect, fit.first, tabLabels)
                if (fit.second.isNotEmpty()) {
                    Spacer(Modifier.width(4.dp))
                    // The pill fills in when the selected tab is one of the hidden ones, and holds activeFocus.
                    MorePill(moreLabel, current in fit.second, if (current in fit.second) activeFocus else null) { moreOpen = true }
                }
            }
            if (moreOpen) {
                // Two columns of compact buttons: one stacked column ran off the
                // bottom of the frame at a large font scale.
                val hidden = fit.second
                DialogFrame(onDismiss = { moreOpen = false }, width = 520.dp) {
                    Column {
                        Txt(stringResource(R.string.tab_more_title), slab(11.sp, MaterialTheme.colorScheme.primary, 2.4.sp), maxLines = 1)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val rows = (hidden.size + 1) / 2
                            hidden.chunked(rows.coerceAtLeast(1)).forEach { column ->
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    column.forEach { tab ->
                                        MoreTabButton(tab, tabLabels.getValue(tab)) {
                                            moreOpen = false
                                            onSelect(tab)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (nowPlaying != null) {
            Spacer(Modifier.width(6.dp))
            NowPlayingPill(nowPlaying, onMiniPlayer)
        }
        Spacer(Modifier.width(6.dp))
        TopClock(clock24)
        if (weather != null) {
            Spacer(Modifier.width(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                WeatherGlyph(weather.code, 13.dp, MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(3.dp))
                Txt("${weather.temp} C", digits(13.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp), maxLines = 1)
            }
        }
        Spacer(Modifier.width(4.dp))
        NavIconButton(Glyph.Layers, onRecents, size = 28.dp, icon = 14.dp)
        Spacer(Modifier.width(3.dp))
        NavIconButton(Glyph.Search, onSearch, size = 28.dp, icon = 14.dp)
    }
}

/** Isolated clock readout so minute ticks never recompose TopNav or AppRoot. */
@Composable
private fun TopClock(clock24: Boolean) {
    var clock by remember(clock24) { mutableStateOf(com.aussie.tv.data.clockLabel(clock24)) }
    LaunchedEffect(clock24) {
        while (true) {
            kotlinx.coroutines.delay(5_000)
            val next = com.aussie.tv.data.clockLabel(clock24)
            if (next != clock) clock = next
        }
    }
    Txt(clock, digits(14.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 1)
}

/**
 * The bar's single-row metrics. Labels only, no icons.
 * Total height is owned by [TvLayout.topNavHeight].
 */
private val BarPadV = 4.dp
private val TabItemHeight = TvLayout.topNavHeight - (BarPadV * 2)

/** 1 dp between two tabs, and 2 dp of track padding on each side. */
private val TabSpace = 1.dp
private val TrackPad = 2.dp

/**
 * The bar's full height. Single owner: [TvLayout].
 * Anything placed under the bar reads this instead of guessing.
 */
val TopNavHeight = TvLayout.topNavHeight

/**
 * Inner per-screen tab/switch bar height. Single owner: [TvLayout].
 */
val TabBarHeight = TvLayout.tabBarHeight

private val Pill = RoundedCornerShape(percent = 50)

/** Width caps for one tab and its label; keeps the row inside the frame. */
private val TabItemMax = 120.dp
private val TabLabelMax = 82.dp

/**
 * The tab track. One gold rule slides between tabs on selection, the way tvOS
 * moves its indicator, instead of each tab repainting.
 */
@Composable
private fun TabTrack(
    current: Tab,
    activeFocus: FocusRequester?,
    onSelect: (Tab) -> Unit,
    tabs: List<Tab>,
    labels: Map<Tab, String>,
    modifier: Modifier = Modifier,
) {
    val bounds = remember { mutableStateMapOf<Tab, Pair<Float, Float>>() }
    val x = remember { Animatable(0f) }
    val w = remember { Animatable(0f) }
    var placed by remember { mutableStateOf(false) }
    val target = bounds[current]
    LaunchedEffect(target) {
        val (tx, tw) = target ?: return@LaunchedEffect
        if (!placed) {
            x.snapTo(tx); w.snapTo(tw); placed = true
        } else {
            val glide = spring<Float>(dampingRatio = 0.82f, stiffness = 420f)
            launch { x.animateTo(tx, glide) }
            w.animateTo(tw, glide)
        }
    }
    val ruleColor = MaterialTheme.colorScheme.focus.copy(alpha = 0.92f)
    val glassOn = LocalGlassStyle.current != GlassStyle.Off
    Box(
        modifier
            .then(
                if (glassOn) {
                    Modifier.background(
                        MaterialTheme.colorScheme.background.copy(alpha = 0.34f),
                        Pill,
                    )
                } else {
                    Modifier
                },
            )
            // No clip: the focused pill scales and glows past the track.
            .padding(horizontal = TrackPad)
            .drawBehind {
                if (!placed || current !in tabs) return@drawBehind
                val bw = w.value
                if (bw <= 0f) return@drawBehind
                val barW = bw * 0.56f
                val barX = x.value + (bw - barW) * 0.5f
                val barH = 3.dp.toPx()
                val radius = 2.dp.toPx()
                drawRoundRect(
                    color = ruleColor,
                    topLeft = androidx.compose.ui.geometry.Offset(barX, size.height - barH),
                    size = androidx.compose.ui.geometry.Size(barW, barH),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius),
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TabSpace),
        ) {
            tabs.forEachIndexed { index, tab ->
                // A gap, not a rule: the two groups read apart without a line. The
                // spacer plus the 1 dp on each side of it makes the whole gap.
                if (tab.tools && index > 0 && !tabs[index - 1].tools) {
                    Spacer(Modifier.width(TabGroupGap - TabSpace * 2))
                }
                NavItem(
                    label = labels.getValue(tab),
                    selected = current == tab,
                    requester = if (current == tab) activeFocus else null,
                    modifier = Modifier.onGloballyPositioned {
                        val pos = it.positionInParent().x to it.size.width.toFloat()
                        if (bounds[tab] != pos) bounds[tab] = pos
                    },
                ) { onSelect(tab) }
            }
        }
    }
}

@Composable
private fun NavItem(
    label: String,
    selected: Boolean,
    requester: FocusRequester?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    // Selection is painted by the gold rule under the track; a tab fills itself
    // only when focused, so the ring is always the brightest thing in the bar.
    val fill by animateColorAsState(
        if (focused) MaterialTheme.colorScheme.focus else Color.Transparent,
        tween(140), label = "nav-fill",
    )
    val ink by animateColorAsState(
        when {
            focused -> MaterialTheme.colorScheme.background
            selected -> MaterialTheme.colorScheme.onSurface
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        tween(140), label = "nav-ink",
    )
    // Hard cap per tab plus the track's own bound: a label that grows longer
    // ellipsizes instead of pushing the row past the bar.
    val base = modifier.height(TabItemHeight).widthIn(max = TabItemMax)
    Focusable(
        modifier = if (requester != null) base.focusRequester(requester) else base,
        shape = Pill,
        baseBorder = Color.Transparent,
        focusBorder = Color.Transparent,
        background = fill,
        scaleTo = 1.04f,
        onFocus = { focused = it },
        onClick = onClick,
    ) {
        Box(
            Modifier.fillMaxHeight().padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Txt(
                text = label,
                style = cond(15.sp, ink, 0.2.sp),
                modifier = Modifier.widthIn(max = TabLabelMax),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The overflow button that stands in for the tabs that did not fit. */
@Composable
private fun MorePill(label: String, selected: Boolean, requester: FocusRequester? = null, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val base = Modifier.height(TabItemHeight).widthIn(max = TabItemMax)
    Focusable(
        modifier = if (requester != null) base.focusRequester(requester) else base,
        shape = Pill,
        baseBorder = Color.Transparent,
        focusBorder = Color.Transparent,
        background = when {
            focused -> MaterialTheme.colorScheme.focus
            selected -> Color.White.copy(alpha = 0.14f)
            else -> Color.Transparent
        },
        scaleTo = 1.04f,
        onFocus = { focused = it },
        onClick = onClick,
    ) {
        Box(
            Modifier.fillMaxHeight().padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Txt(label, cond(15.sp, if (focused) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurfaceVariant, 0.2.sp), maxLines = 1)
        }
    }
}

/**
 * The air between the watch tabs and the tools. It counts the 1 dp that the row
 * spacing puts on each side of the spacer, so the drawn gap is this number.
 */
private val TabGroupGap = 10.dp

/** One hidden tab in the MORE dialog: glyph, label and the tab's number. */
@Composable
private fun MoreTabButton(tab: Tab, label: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val fill by animateColorAsState(
        if (focused) MaterialTheme.colorScheme.focus else MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
        tween(140), label = "more-fill",
    )
    Focusable(
        modifier = Modifier.fillMaxWidth().height(44.dp),
        shape = RoundedCornerShape(Radii.md),
        baseBorder = MaterialTheme.colorScheme.outlineVariant,
        focusBorder = Color.Transparent,
        background = fill,
        scaleTo = 1.02f,
        onFocus = { focused = it },
        onClick = onClick,
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlyphIcon(tab.glyph, 14.dp, if (focused) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Txt(
                label,
                cond(13.sp, if (focused) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface, 0.2.sp),
                Modifier.weight(1f),
                maxLines = 1,
            )
            Txt(
                tab.index,
                digits(11.sp, if (focused) MaterialTheme.colorScheme.background.copy(alpha = 0.6f) else MaterialTheme.colorScheme.muted, 0.6.sp),
                maxLines = 1,
            )
        }
    }
}

/** Round icon-only action (Back, Search) that matches the tab row. */
@Composable
private fun NavIconButton(
    glyph: Glyph,
    onClick: () -> Unit,
    // The tab row is 40 dp: a 42 dp button would clip against it.
    size: Dp = 36.dp,
    icon: Dp = 16.dp,
) {
    var focused by remember { mutableStateOf(false) }
    val fill by animateColorAsState(
        if (focused) MaterialTheme.colorScheme.focus else Color.Transparent,
        tween(140), label = "nav-btn-fill",
    )
    Focusable(
        modifier = Modifier.size(size),
        shape = CircleShape,
        baseBorder = Color.Transparent,
        focusBorder = Color.Transparent,
        background = fill,
        scaleTo = 1.05f,
        onFocus = { focused = it },
        onClick = onClick,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            GlyphIcon(glyph, icon, if (focused) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface)
        }
    }
}

