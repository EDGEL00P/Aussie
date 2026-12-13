package com.aussie.tv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.MaterialTheme
import com.aussie.tv.R

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.unit.em
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

const val UA = com.aussie.tv.data.Net.UA

@Composable
fun Txt(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    maxLines: Int = 2,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    align: TextAlign = TextAlign.Start,
) {
    // Shrink to fit instead of clipping: the callers pick the size they want, and a
    // long name or a crowded row steps the text down rather than losing its end.
    // Never shrink below 11sp - smaller than that is unreadable from a couch.
    val fit = remember(style.fontSize) {
        style.fontSize.takeIf { it.isSp }?.let { size ->
            val floor = if (size * 0.8f < 11.sp) 11.sp else size * 0.8f
            if (floor >= size) null
            else TextAutoSize.StepBased(minFontSize = floor, maxFontSize = size, stepSize = 1.sp)
        }
    }
    val alignedStyle = if (style.textAlign == align) style else style.copy(textAlign = align)
    if (text.none { it in INLINE_GLYPHS }) {
        BasicText(
            text = text,
            modifier = modifier,
            style = alignedStyle,
            maxLines = maxLines,
            overflow = overflow,
            autoSize = fit,
        )
        return
    }
    // Symbol characters (star, heart, check, etc.) render as the same SVG icons the rest of the UI uses.
    val tint = if (style.color.isSpecified) style.color else MaterialTheme.colorScheme.onSurface
    val inline = remember(text) {
        buildAnnotatedString {
            text.forEach { c -> if (c in INLINE_GLYPHS) appendInlineContent(c.toString(), c.toString()) else append(c) }
        }
    }
    val content = remember(text, tint) {
        text.filter { it in INLINE_GLYPHS }.toSet().associate { c ->
            c.toString() to InlineTextContent(
                Placeholder(1.em, 1.em, PlaceholderVerticalAlign.TextCenter),
            ) {
                Image(
                    painter = painterResource(INLINE_GLYPHS.getValue(c).res),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    colorFilter = ColorFilter.tint(tint),
                )
            }
        }
    }
    BasicText(
        text = inline,
        modifier = modifier,
        style = style.copy(textAlign = align),
        maxLines = maxLines,
        overflow = overflow,
        inlineContent = content,
    )
}

/** Text symbols that are drawn as real icons wherever they appear in a [Txt]. */
private val INLINE_GLYPHS = mapOf(
    '\u2605' to Glyph.Star,
    '\u2665' to Glyph.Heart,
    '\u2661' to Glyph.HeartOutline,
    '\u2713' to Glyph.Check,
    '\u21BA' to Glyph.Replay,
    '\u23F0' to Glyph.Timer,
    '\u2193' to Glyph.Down,
    '\u2212' to Glyph.Minus,
)

/**
 * A single-line field keeps the D-pad while it has focus, so a viewer cannot
 * reach the dialog buttons. DOWN hands focus to the requested button instead.
 */
fun Modifier.leaveFieldOnDown(target: FocusRequester): Modifier = onPreviewKeyEvent { event ->
    if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
        runCatching { target.requestFocus(); true }.getOrDefault(false)
    } else {
        false
    }
}

@Composable
fun Hairline(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.outlineVariant) {
    Box(modifier.fillMaxWidth().height(1.dp).background(color))
}

/**
 * How long OK must be held before [Focusable] treats the press as a long press.
 * The same 500 ms the remote-key service uses for a remapped button's hold.
 */
const val LONG_PRESS_MS = 500L

/**
 * A focusable 10-foot surface. Scale, focus ring and lift make focus readable
 * from a couch. Supports D-pad center, optional Menu / long-OK context actions,
 * soft UI click sounds, and air-mouse pointer hover focus.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Focusable(
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(Radii.md),
    baseBorder: Color = MaterialTheme.colorScheme.outlineVariant,
    focusBorder: Color = Color.White.copy(alpha = 0.92f),
    background: Color = MaterialTheme.colorScheme.surfaceContainer,
    scaleTo: Float = 1.06f,
    onFocus: ((Boolean) -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var longKeyHandled by remember { mutableStateOf(false) }
    // True while OK is held on this surface. The LaunchedEffect below is the hold
    // clock: it starts with the press, and Compose cancels it with the release or
    // when focus leaves, so nothing here needs cleaning up.
    var okHeld by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val hoverFocus = remember { FocusRequester() }
    val context = LocalContext.current
    val soundsOn = LocalClickSounds.current
    val glassStyle = LocalGlassStyle.current
    val scaleState = animateFloatAsState(
        targetValue = if (focused) scaleTo else 1f,
        animationSpec = tween(durationMillis = 180),
        label = "focus-scale",
    )
    // A shadow under a see-through surface shows as a dark slab inside the
    // focus ring, so only opaque surfaces lift.
    val lifts = background.alpha >= 0.99f
    val ring = if (focused) focusBorder else baseBorder
    val useGlassSurface = glassStyle != GlassStyle.Off && background == MaterialTheme.colorScheme.surfaceContainer
    val effectiveBg = if (useGlassSurface) {
        when (glassStyle) {
            GlassStyle.Frosted -> background.copy(alpha = 0.72f)
            GlassStyle.Crystal -> background.copy(alpha = 0.48f)
            GlassStyle.Oled -> Color(0xFF0A0B0F).copy(alpha = 0.86f)
            GlassStyle.Off -> background
        }
    } else {
        background
    }
    if (okHeld) LaunchedEffect(Unit) {
        delay(LONG_PRESS_MS)
        // The press outlived the clock: it is a long press, not a click.
        longKeyHandled = true
        UiFeedback.playClick(context, soundsOn)
        onLongClick?.invoke()
    }

    Box(
        modifier = modifier
            .focusRequester(hoverFocus)
            .pointerHoverFocus(hoverFocus)
            .then(
                if (onLongClick != null) {
                    Modifier.onPreviewKeyEvent { ev ->
                        val kc = ev.nativeKeyEvent.keyCode
                        val isMenu = kc == android.view.KeyEvent.KEYCODE_MENU
                        val isOk = kc == android.view.KeyEvent.KEYCODE_DPAD_CENTER || kc == android.view.KeyEvent.KEYCODE_ENTER
                        when {
                            ev.type == KeyEventType.KeyDown && isMenu && ev.nativeKeyEvent.repeatCount == 0 -> {
                                okHeld = false
                                UiFeedback.playClick(context, soundsOn)
                                onLongClick()
                                true
                            }
                            // A fresh press starts the hold clock and is passed on: the
                            // release still carries the click. Repeat 0 is always a new
                            // press, so a release that went to a dialog cannot jam the next one.
                            ev.type == KeyEventType.KeyDown && isOk && ev.nativeKeyEvent.repeatCount == 0 -> {
                                longKeyHandled = false
                                okHeld = true
                                false
                            }
                            // The remote's own repeats of a held OK change nothing: the clock decides.
                            ev.type == KeyEventType.KeyDown && isOk -> true
                            // After a long press the release is swallowed, so it cannot also click.
                            ev.type == KeyEventType.KeyUp && isOk -> {
                                okHeld = false
                                val held = longKeyHandled
                                longKeyHandled = false
                                held
                            }
                            else -> false
                        }
                    }
                } else {
                    Modifier
                },
            )
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .shadow(
                elevation = if (focused && lifts && !useGlassSurface) 18.dp else 0.dp,
                shape = shape,
                ambientColor = Color.Black,
                spotColor = Color.Black,
            )
            .clip(shape)
            .background(effectiveBg)
            .then(
                if (useGlassSurface) {
                    Modifier.drawWithCache {
                        val sheen = Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = if (glassStyle == GlassStyle.Crystal) 0.16f else 0.09f),
                                Color.Transparent,
                            ),
                            start = Offset.Zero,
                            end = Offset(size.width * 0.7f, size.height * 0.8f),
                        )
                        onDrawBehind { drawRect(sheen) }
                    }
                } else {
                    Modifier
                },
            )
            .border(if (focused) 2.dp else 1.dp, ring, shape)
            .onFocusChanged {
                val now = it.isFocused
                if (now && !focused) UiFeedback.playFocusMove(context, soundsOn)
                // Focus that leaves mid-press ends the press. The handled flag stays:
                // it is what keeps a long press's release from also clicking.
                if (!now) okHeld = false
                focused = now
                onFocus?.invoke(now)
            }
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onLongClick = onLongClick?.let { cb ->
                    {
                        UiFeedback.playClick(context, soundsOn)
                        cb()
                    }
                },
                onClick = {
                    UiFeedback.playClick(context, soundsOn)
                    onClick()
                },
            ),
        content = content,
    )
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    glyph: Glyph? = null,
) {
    Focusable(
        modifier = modifier.height(Overlay.row),
        shape = RoundedCornerShape(Radii.pill),
        baseBorder = Color.Transparent,
        focusBorder = Color.White.copy(alpha = 0.92f),
        background = MaterialTheme.colorScheme.primary,
        scaleTo = 1.05f,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .wrapContentWidth()
                .padding(horizontal = Overlay.panel),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            if (glyph != null) GlyphIcon(glyph, 18.dp, MaterialTheme.colorScheme.onPrimary)
            Txt(text, cond(17.sp, MaterialTheme.colorScheme.onPrimary, 0.6.sp), maxLines = 1)
        }
    }
}

/** One button in a screen bar, with what MORE needs to show and size it. */
class BarAction(
    val label: String,
    val primary: Boolean = false,
    val glyph: Boolean = true,
    val onAction: () -> Unit,
    val content: @Composable () -> Unit,
)

/**
 * Patina's overflow rule for a screen bar: measure the buttons, show the ones that
 * fit, and move the rest behind one MORE button. Nothing is clipped at a large
 * text size, and the MORE menu lists every action of the bar.
 */
@Composable
fun BarActions(
    actions: List<BarAction>,
    modifier: Modifier = Modifier,
    gap: Dp = 12.dp,
) {
    if (actions.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier) {
        // A button never wraps, so a label's width at its own size plus the
        // button's padding is what it needs. 6 dp of slack covers the border.
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val style = cond(18.sp, MaterialTheme.colorScheme.onSurface, 3.sp)
        fun sizeOf(text: String, pad: Dp): Dp =
            with(density) { measurer.measure(text.uppercase(), style).size.width.toDp() } + pad + 6.dp
        val widths = actions.map { sizeOf(it.label, if (it.primary) 52.dp else 48.dp) + if (it.glyph) 30.dp else 0.dp }
        val moreWidth = sizeOf("more", 48.dp)

        fun rowWidth(count: Int): Dp {
            if (count <= 0) return 0.dp
            var total = gap * (count - 1)
            for (index in 0 until count) total += widths[index]
            return total
        }

        var shown = actions.size
        while (shown > 0 && rowWidth(shown) > maxWidth) shown--
        val overflow = shown < actions.size
        if (overflow) {
            while (shown > 0 && rowWidth(shown) + gap + moreWidth > maxWidth) shown--
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            actions.take(shown).forEach { it.content() }
            if (overflow) GhostButton("more", { open = true })
        }

        if (open) {
            DialogFrame(onDismiss = { open = false }, width = 520.dp) {
                Column {
                    Txt("MORE", slab(11.sp, MaterialTheme.colorScheme.primary, 2.4.sp), maxLines = 1)
                    Spacer(Modifier.height(Overlay.gap))
                    actions.drop(shown).forEach { action ->
                        PrimaryButton(action.label, {
                            open = false
                            action.onAction()
                        })
                        Spacer(Modifier.height(Space.xs))
                    }
                }
            }
        }
    }
}

@Composable
fun GhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    glyph: Glyph? = null,
) {
    Focusable(
        modifier = modifier.height(Overlay.row),
        shape = RoundedCornerShape(Radii.pill),
        baseBorder = Color.White.copy(alpha = 0.16f),
        focusBorder = Color.White.copy(alpha = 0.92f),
        background = Color.White.copy(alpha = 0.08f),
        scaleTo = 1.05f,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .wrapContentWidth()
                .padding(horizontal = Overlay.panel),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            if (glyph != null) GlyphIcon(glyph, 18.dp, MaterialTheme.colorScheme.onSurface)
            if (text.isNotEmpty()) Txt(text, cond(17.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 1)
        }
    }
}

/**
 * The one way out of a page, panel or dialog: an arrow and BACK, so every
 * screen leaves the same way the remote's Back key does.
 */
@Composable
fun BackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    text: String = "back",
) {
    GhostButton(text, onClick, modifier, glyph = Glyph.Back)
}

@Composable
fun SegmentBar(
    options: List<String>,
    selected: String,
    icons: Map<String, Int> = emptyMap(),
    onSelect: (String) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            val icon = icons[option]
            val active = option == selected
            // The solid white pill is reserved for the item the remote is on.
            // A selected-but-unfocused segment is a tint, because when both used
            // the same white fill the focus ring disappeared into it.
            var focused by remember(option) { mutableStateOf(false) }
            Focusable(
                modifier = Modifier.height(44.dp),
                shape = RoundedCornerShape(Radii.md),
                baseBorder = if (active) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                focusBorder = MaterialTheme.colorScheme.focus,
                background = when {
                    focused -> MaterialTheme.colorScheme.primary
                    active -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                    else -> Color.Transparent
                },
                onFocus = { focused = it },
                scaleTo = 1.03f,
                onClick = { onSelect(option) },
            ) {
                Row(
                    Modifier.fillMaxHeight().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (icon != null) {
                        HolidayIcon(icon, 26.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Txt(
                        option.uppercase(),
                        cond(
                            12.sp,
                            when {
                                focused -> MaterialTheme.colorScheme.background
                                active -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            1.8.sp,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
fun SectionTitle(index: String, title: String, trailing: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Txt(index, cond(13.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
        Spacer(Modifier.width(Space.xs))
        Box(Modifier.width(2.dp).height(14.dp).background(MaterialTheme.colorScheme.primary))
        Spacer(Modifier.width(Space.sm))
        Txt(title.uppercase(), cond(21.sp, MaterialTheme.colorScheme.onSurface, 3.4.sp), maxLines = 1)
        Spacer(Modifier.width(Overlay.pad))
        if (trailing != null) {
            Txt(trailing.uppercase(), cond(14.sp, MaterialTheme.colorScheme.muted, 2.sp), maxLines = 1)
            Spacer(Modifier.width(Space.sm))
        }
        Hairline(Modifier.weight(1f))
    }
}

@Composable
fun Chip(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant, modifier: Modifier = Modifier, glyph: Glyph? = null) {
    Box(
        modifier
            .clip(RoundedCornerShape(Radii.pill))
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.22f), RoundedCornerShape(Radii.pill))
            .padding(horizontal = Space.xs, vertical = Space.xxs),
    ) {
        if (glyph == null) {
            Txt(text, labelCaps(11.sp, color, 0.8.sp), maxLines = 1)
        } else {
            IconLabel(glyph, text, labelCaps(11.sp, color, 0.8.sp), color, iconSize = 13.dp)
        }
    }
}

/**
 * Icons are real SVGs: Google Material Symbols Rounded, filled (Apache-2.0), the same
 * family YouTube uses, plus the YouTube logo from Simple Icons
 * (CC0), compiled to vector drawables under res/drawable/ic_glyph_*.xml.
 */
/** [brand] icons keep their official colours and ignore the tint. */
enum class Glyph(@DrawableRes val res: Int, val brand: Boolean = false) {
    Home(R.drawable.ic_glyph_home), Live(R.drawable.ic_glyph_live), Cinema(R.drawable.ic_glyph_cinema),
    Broadcast(R.drawable.ic_glyph_broadcast, brand = true), Weather(R.drawable.ic_glyph_weather), Apps(R.drawable.ic_glyph_apps),
    Options(R.drawable.ic_glyph_options), Trophy(R.drawable.ic_glyph_trophy),
    Play(R.drawable.ic_glyph_play), Pause(R.drawable.ic_glyph_pause), Back(R.drawable.ic_glyph_back),
    Plus(R.drawable.ic_glyph_plus), Minus(R.drawable.ic_glyph_minus), Refresh(R.drawable.ic_glyph_refresh),
    Search(R.drawable.ic_glyph_search), Check(R.drawable.ic_glyph_check), Close(R.drawable.ic_glyph_close),
    Arrow(R.drawable.ic_glyph_arrow), Down(R.drawable.ic_glyph_down),
    Audio(R.drawable.ic_glyph_audio), Subtitles(R.drawable.ic_glyph_subtitles),
    Info(R.drawable.ic_glyph_info), Timer(R.drawable.ic_glyph_timer), Replay(R.drawable.ic_glyph_replay),
    Person(R.drawable.ic_glyph_person), Key(R.drawable.ic_glyph_key), Wifi(R.drawable.ic_glyph_wifi),
    Palette(R.drawable.ic_glyph_palette), Star(R.drawable.ic_glyph_star),
    Heart(R.drawable.ic_glyph_heart), HeartOutline(R.drawable.ic_glyph_heart_outline),
    ChevronLeft(R.drawable.ic_glyph_chevron_left), ChevronRight(R.drawable.ic_glyph_chevron_right),
    Picture(R.drawable.ic_glyph_image), Multiview(R.drawable.ic_glyph_multiview),
    Restart(R.drawable.ic_glyph_restart), Download(R.drawable.ic_glyph_download), Bell(R.drawable.ic_glyph_bell),
    CheckCircle(R.drawable.ic_glyph_check_circle), Layers(R.drawable.ic_glyph_layers), Folder(R.drawable.ic_glyph_folder),
    Sensors(R.drawable.ic_glyph_sensors), Injury(R.drawable.ic_glyph_injury),
    Warning(R.drawable.ic_glyph_warning), Error(R.drawable.ic_glyph_error),
    ToggleOn(R.drawable.ic_glyph_toggle_on), ToggleOff(R.drawable.ic_glyph_toggle_off),
    MyLocation(R.drawable.ic_glyph_my_location),
}

/** A glyph followed by a short label, for badges and chips that used to fake icons with text. */
@Composable
fun IconLabel(
    glyph: Glyph,
    text: String,
    style: TextStyle,
    tint: Color,
    modifier: Modifier = Modifier,
    iconSize: Dp = 12.dp,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        GlyphIcon(glyph, iconSize, tint)
        Spacer(Modifier.width(4.dp))
        Txt(text, style, maxLines = 1)
    }
}

/** Star + score, the rating badge on posters and tiles. */
@Composable
fun RatingBadge(rating: String, style: TextStyle, modifier: Modifier = Modifier, iconSize: Dp = 11.dp) {
    IconLabel(Glyph.Star, rating, style, MaterialTheme.colorScheme.primary, modifier, iconSize)
}

@Composable
fun GlyphIcon(kind: Glyph, size: Dp = 22.dp, tint: Color = MaterialTheme.colorScheme.onSurface) {
    Image(
        painter = painterResource(kind.res),
        contentDescription = null,
        modifier = Modifier.size(size),
        colorFilter = if (kind.brand) null else ColorFilter.tint(tint),
    )
}

private val imageCache = object : android.util.LruCache<String, ImageBitmap>(imageCacheSizeKb()) {
    override fun sizeOf(key: String, value: ImageBitmap): Int =
        (value.width * value.height * 4 / 1024).coerceAtLeast(1)
}

private fun imageCacheSizeKb(): Int {
    val maxKb = (Runtime.getRuntime().maxMemory() / 1024).toInt()
    return (maxKb / 8).coerceIn(8 * 1024, 32 * 1024)
}

private val imagePermits = Semaphore(6)
private val imageInFlightMutex = Mutex()
private val imageInFlight = HashMap<String, CompletableDeferred<ImageBitmap?>>()
private val imageFailedAt = ConcurrentHashMap<String, Long>()
private const val IMAGE_FAIL_TTL_MS = 3 * 60_000L

/** [maxPx] keeps small art small: a 24 dp crest must not fill the cache at 720 px. */
private suspend fun fetchImage(url: String, maxPx: Int = 720): ImageBitmap? {
    val cacheKey = "$url@$maxPx"
    imageCache.get(cacheKey)?.let { return it }
    val now = System.currentTimeMillis()
    imageFailedAt[cacheKey]?.let { failed ->
        if (now - failed < IMAGE_FAIL_TTL_MS) return null
        imageFailedAt.remove(cacheKey, failed)
    }
    var leader = false
    val deferred = imageInFlightMutex.withLock {
        imageInFlight[cacheKey] ?: CompletableDeferred<ImageBitmap?>().also {
            imageInFlight[cacheKey] = it
            leader = true
        }
    }
    if (!leader) return deferred.await()
    val result = try {
        imagePermits.withPermit {
            withContext(Dispatchers.IO) {
                com.aussie.tv.data.attempt {
                    val bytes = com.aussie.tv.data.Net.bytes(url, timeoutMs = 12_000)
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@attempt null
                    var sample = 1
                    while (bounds.outWidth / (sample * 2) >= maxPx || bounds.outHeight / (sample * 2) >= maxPx) {
                        sample *= 2
                    }
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@attempt null
                    val largest = max(raw.width, raw.height)
                    val scaled = if (largest > maxPx) {
                        val ratio = maxPx.toFloat() / largest
                        Bitmap.createScaledBitmap(
                            raw,
                            max(1, (raw.width * ratio).toInt()),
                            max(1, (raw.height * ratio).toInt()),
                            true,
                        ).also { if (it !== raw) raw.recycle() }
                    } else {
                        raw
                    }
                    scaled.asImageBitmap()
                }.getOrNull()
            }
        }
    } finally {
        imageInFlightMutex.withLock { imageInFlight.remove(cacheKey) }
    }
    if (result != null) {
        imageCache.put(cacheKey, result)
        imageFailedAt.remove(cacheKey)
    } else {
        if (imageFailedAt.size > 1024) imageFailedAt.clear()
        imageFailedAt[cacheKey] = System.currentTimeMillis()
    }
    deferred.complete(result)
    return result
}

/**
 * The plate behind artwork that has not loaded: a panel gradient from the theme
 * palette and one warm key light. One plate serves posters and station logos, so
 * a channel looks the same in the guide and on the live wall.
 */
@Composable
fun ArtPlate(modifier: Modifier = Modifier) {
    val high = MaterialTheme.colorScheme.surfaceContainerHigh
    val mid = MaterialTheme.colorScheme.surfaceContainer
    val bg = MaterialTheme.colorScheme.background
    val keyLight = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
    Spacer(
        modifier.drawWithCache {
            val base = Brush.verticalGradient(listOf(high, mid, bg))
            val glow = Brush.radialGradient(
                listOf(keyLight, Color.Transparent),
                center = Offset(size.width * 0.30f, size.height * 0.20f),
                radius = (size.maxDimension * 0.85f).coerceAtLeast(1f),
            )
            onDrawBehind {
                drawRect(base)
                drawRect(glow)
            }
        },
    )
}

@Composable
fun RemoteImage(
    url: String?,
    label: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    fallbackUrl: String? = null,
    maxPx: Int = 720,
) {
    val primary = url?.takeIf { it.isNotBlank() }
    val fallback = fallbackUrl?.takeIf { it.isNotBlank() }
    val cached = primary?.let { imageCache.get("$it@$maxPx") }
        ?: fallback?.let { imageCache.get("$it@$maxPx") }
    var bitmap by remember(primary, fallback, maxPx) { mutableStateOf(cached) }
    LaunchedEffect(primary, fallback, maxPx) {
        if (bitmap == null && (primary != null || fallback != null)) {
            val loaded = (if (primary != null) fetchImage(primary, maxPx) else null)
                ?: (if (fallback != null && fallback != primary) fetchImage(fallback, maxPx) else null)
            bitmap = loaded
        }
    }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        val current = bitmap
        if (current == null || contentScale != ContentScale.Crop) {
            ArtPlate(Modifier.matchParentSize())
        }
        if (current != null) {
            Image(
                bitmap = current,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = contentScale,
            )
        } else {
            Txt(
                label.trim().take(2).uppercase(),
                display(20.sp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.30f), 3.sp),
                maxLines = 1,
            )
        }
    }
}

/** Club colour from the feed, lifted until the score reads on a dark card. */
@Composable
fun teamTint(hex: String?, fallback: Color = MaterialTheme.colorScheme.onSurface): Color {
    val rgb = hex?.toIntOrNull(16) ?: return fallback
    return readable(argb(rgb))
}

/** Lifts a dark club colour until the score reads from a couch. */
fun readable(color: Color): Color {
    val luma = color.luminance()
    if (luma >= 0.22f) return color
    val lift = (0.22f - luma) / (1f - luma)
    return Color(
        red = color.red + (1f - color.red) * lift,
        green = color.green + (1f - color.green) * lift,
        blue = color.blue + (1f - color.blue) * lift,
        alpha = 1f,
    )
}

/** Three letters for a crest stand-in, the way a scorebug abbreviates. */
fun monogram(name: String): String {
    val words = name.split(' ', '-', '.').filter { it.length > 1 }
    return when {
        words.size >= 2 -> (words[0].take(1) + words[1].take(2)).uppercase(java.util.Locale.US)
        words.size == 1 -> words[0].take(3).uppercase(java.util.Locale.US)
        else -> name.take(3).uppercase(java.util.Locale.US)
    }
}

/**
 * What sits behind every screen: Sofadrop's movie still while one is being
 * served, and the theme's own gradient plate when none is - the palette keeps
 * the colours, the plate keeps the depth, neither draws a photograph. Two
 * scrims only: one vertical run that keeps the page header and the bottom rows
 * readable, and one across the left column where the type sits.
 */
@Composable
fun Backdrop(wallpaper: ImageBitmap? = null) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Crossfade(targetState = wallpaper, label = "backdrop") { live ->
            if (live != null) {
                Image(
                    bitmap = live,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                ArtPlate(Modifier.fillMaxSize())
            }
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to MaterialTheme.colorScheme.background.copy(alpha = 0.76f),
                    0.40f to MaterialTheme.colorScheme.background.copy(alpha = 0.50f),
                    1f to MaterialTheme.colorScheme.background.copy(alpha = 0.90f),
                ),
            ),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    listOf(MaterialTheme.colorScheme.background.copy(alpha = 0.72f), Color.Transparent, MaterialTheme.colorScheme.background.copy(alpha = 0.30f)),
                ),
            ),
        )
    }
}

@Composable
fun EmptyPanel(
    title: String,
    message: String,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .glassPanel(
                shape = RoundedCornerShape(Radii.md),
                fallbackFill = MaterialTheme.colorScheme.surfaceContainer,
                borderColor = MaterialTheme.colorScheme.outlineVariant,
                elevated = false,
            )
            .padding(Overlay.pad),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
            Txt(title, display(26.sp), maxLines = 1)
            Txt(message, body(19.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 3)
        }
        if (action != null) {
            Spacer(Modifier.width(Overlay.pad))
            PrimaryButton(action, onAction)
        }
    }
}

/**
 * True while the full-screen player is up. Tab content reads it so its popups
 * and Back handlers step aside: a Dialog is its own window and would otherwise
 * sit on top of the picture.
 */
val LocalPlayerActive = androidx.compose.runtime.compositionLocalOf { false }

/**
 * Puts the ring back on [requester] after the screen behind it was rebuilt: a
 * Back step, a closed player, a pane swap. The caller bumps [tick]; the ring
 * moves once per bump, after the new tree exists. A tick of 0 (the first
 * build) does nothing, so a screen never steals focus on open.
 */
@Composable
fun FocusReturn(tick: Int, requester: FocusRequester, waitMs: Long = 100) {
    LaunchedEffect(tick) {
        if (tick > 0) {
            delay(waitMs)
            runCatching { requester.requestFocus() }
        }
    }
}

@Composable
fun DialogFrame(
    onDismiss: () -> Unit,
    width: Dp = 760.dp,
    /** Scroll the body when its content can be taller than the screen. */
    scroll: Boolean = false,
    /** Keep visible when a player is active (e.g. guide-over-video sheets). */
    allowOverPlayer: Boolean = false,
    /**
     * Anchor to the top instead of the middle and cap the height at half the
     * screen. For dialogs with a text field: a television keyboard rises from
     * the bottom and does not always re-report its height when it is shown
     * again, so a centred dialog can end up underneath it. Sitting in the top
     * half is clear of the keyboard either way.
     */
    topAligned: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Under the player: draw nothing, keep the caller's state so the popup
    // is still there when playback ends.
    if (LocalPlayerActive.current && !allowOverPlayer) return
    // The frame never grows past the screen: keep safe margins on both axes.
    // The extra 24 dp at each end stops a tall dialog touching the very top and
    // bottom of the picture, where a television may crop it.
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val maxDialogHeight = if (topAligned) {
        screenHeight * 0.5f - 24.dp
    } else {
        screenHeight - (SAFE_TOP * 2) - 48.dp
    }
    val scrollState = rememberScrollState()
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            // The frame lifts above the on-screen keyboard instead of being covered.
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.72f))
                .imePadding()
                // A top-aligned frame keeps the same 24 dp breathing room at the
                // top of the picture that a centred one gets at both ends.
                .then(if (topAligned) Modifier.padding(top = SAFE_TOP + 24.dp) else Modifier),
            contentAlignment = if (topAligned) Alignment.TopCenter else Alignment.Center,
        ) {
            Column(
                Modifier
                    // Take 94% of the screen, then cap at the width the caller asks
                    // for. The old order capped first and then took 94% of that, so
                    // every dialog rendered narrower than its call site said.
                    .fillMaxWidth(0.94f)
                    .widthIn(max = width)
                    .heightIn(max = maxDialogHeight)
                    .glassPanel(
                        shape = RoundedCornerShape(Radii.lg),
                        fallbackFill = MaterialTheme.colorScheme.surfaceContainer,
                        borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                        elevated = true,
                    )
                    .padding(Overlay.panel)
                    .then(if (scroll) Modifier.verticalScroll(scrollState) else Modifier),
            ) { content() }
        }
    }
}

/**
 * A full-screen page. Professional TV apps open a title or a whole collection as
 * a page of its own, not as a floating dialog; dialogs stay for confirmations.
 * The caller draws its own backdrop and applies [pagePadding] to content so a
 * cinematic backdrop can bleed edge to edge while text stays inside the safe frame.
 */
@Composable
fun PageFrame(onDismiss: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    if (LocalPlayerActive.current) return
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .imePadding(),
        ) {
            content()
        }
    }
}

/** Safe-frame padding for content placed inside a [PageFrame]. */
fun Modifier.pagePadding(): Modifier = padding(start = SAFE_SIDE, end = SAFE_SIDE, top = SAFE_TOP, bottom = SAFE_TOP)

@Composable
fun TextInputDialog(
    title: String,
    hint: String,
    initial: String,
    onDismiss: () -> Unit,
    allowOverPlayer: Boolean = false,
    multiline: Boolean = false,
    onConfirm: (String) -> Unit,
) {
    val field = rememberTextFieldState(initial)
    fun current() = field.text.toString().trim()
    val focus = remember { FocusRequester() }
    val saveFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    DialogFrame(onDismiss = onDismiss, allowOverPlayer = allowOverPlayer) {
        Txt(title, display(24.sp), maxLines = 2)
        Spacer(Modifier.height(Overlay.pad))
        Box(
            Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), RoundedCornerShape(Radii.sm))
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.4f))
                .padding(horizontal = Overlay.pad, vertical = Overlay.gap),
        ) {
            if (field.text.isEmpty()) {
                Txt(hint, body(20.sp, MaterialTheme.colorScheme.muted), maxLines = if (multiline) 3 else 1)
            }
            BasicTextField(
                state = field,
                modifier = Modifier.fillMaxWidth().focusRequester(focus).leaveFieldOnDown(saveFocus),
                textStyle = body(20.sp, MaterialTheme.colorScheme.onSurface),
                lineLimits = if (multiline) TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 6) else TextFieldLineLimits.SingleLine,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = if (multiline) ImeAction.Default else ImeAction.Done),
                onKeyboardAction = if (multiline) null else ({ keyboard?.hide(); onConfirm(current()) }),
            )
        }
        Spacer(Modifier.height(Overlay.pad))
        Row(horizontalArrangement = Arrangement.spacedBy(Overlay.gap)) {
            PrimaryButton(stringResource(R.string.action_save), { keyboard?.hide(); onConfirm(current()) }, modifier = Modifier.focusRequester(saveFocus), glyph = Glyph.Check)
            GhostButton(stringResource(R.string.action_cancel), { keyboard?.hide(); onDismiss() }, glyph = Glyph.Close)
        }
    }
    // No keyboard pop: on a TV it covers the dialog buttons, and the remote
    // already has one. The field still takes typing from a paired keyboard.
    LaunchedEffect(Unit) {
        delay(120)
        runCatching { focus.requestFocus() }
    }
}

@Composable
fun MessageDialog(
    title: String,
    message: String,
    primary: String,
    onPrimary: () -> Unit,
    secondary: String? = null,
    onSecondary: () -> Unit = {},
    allowOverPlayer: Boolean = false,
) {
    val primaryFocus = remember { FocusRequester() }
    DialogFrame(onDismiss = if (secondary != null) onSecondary else onPrimary, allowOverPlayer = allowOverPlayer) {
        Txt(title, display(26.sp), maxLines = 2)
        Spacer(Modifier.height(Overlay.gap))
        Txt(message, body(24.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 7)
        Spacer(Modifier.height(Overlay.pad))
        Row(horizontalArrangement = Arrangement.spacedBy(Overlay.gap)) {
            PrimaryButton(primary, onPrimary, modifier = Modifier.focusRequester(primaryFocus))
            if (secondary != null) GhostButton(secondary, onSecondary)
        }
    }
    LaunchedEffect(Unit) {
        delay(100)
        runCatching { primaryFocus.requestFocus() }
    }
}

/**
 * Three-state loader: nothing for 400 ms, a thin progress line to 3 s, then a
 * panel that names the source and gives the user a way out.
 */
@Composable
fun LoadingPanel(
    title: String = "LOADING",
    source: String = "SOURCE",
    message: String? = null,
    onRetry: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    var stage by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        delay(400)
        stage = 1
        delay(2600)
        stage = 2
    }
    if (stage == 0) {
        Box(Modifier.fillMaxWidth().height(120.dp))
        return
    }
    Column(
        Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(Radii.lg))
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.40f), RoundedCornerShape(Radii.lg))
            .padding(Overlay.panel),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(title, display(26.sp), maxLines = 1)
            Spacer(Modifier.weight(1f))
            Chip(if (stage > 1) "STILL LOADING" else source, if (stage > 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.muted)
        }
        Spacer(Modifier.height(Overlay.gap))
        if (stage == 1) {
            val transition = rememberInfiniteTransition(label = "load")
            val sweep by transition.animateFloat(
                initialValue = 0.18f,
                targetValue = 0.92f,
                animationSpec = infiniteRepeatable(
                    animation = tween(1100, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "sweep",
            )
            Box(Modifier.fillMaxWidth().height(2.dp).background(MaterialTheme.colorScheme.outlineVariant)) {
                Box(Modifier.fillMaxWidth(sweep).height(2.dp).background(MaterialTheme.colorScheme.primary))
            }
        } else {
            Txt(
                message ?: if (onRetry != null) {
                    "$source is still loading. Try again, or press Back to leave."
                } else {
                    "$source is still loading. Wait, or press Back to leave."
                },
                body(24.sp, MaterialTheme.colorScheme.onSurfaceVariant),
                maxLines = 3,
            )
            if (onRetry != null || onBack != null) {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (onRetry != null) PrimaryButton("Try again", onRetry, glyph = Glyph.Refresh)
                    if (onBack != null) BackButton(onBack)
                }
            }
        }
    }
}
