package com.aussie.tv.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * A dock control: one icon in a disc. The disc fills white and the icon goes
 * black while it has the ring, so focus needs no second colour.
 */
@Composable
fun PlayerIconButton(
    glyph: Glyph,
    label: String,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val hoverFocus = remember { FocusRequester() }
    val interaction = remember { MutableInteractionSource() }
    val context = LocalContext.current
    val soundsOn = LocalClickSounds.current
    val tint = if (focused) Color.Black else PlayerPaper
    Box(
        modifier
            .size(size)
            .focusRequester(hoverFocus)
            .pointerHoverFocus(hoverFocus)
            .clip(CircleShape)
            .background(if (focused) PlayerPaper else MaterialTheme.colorScheme.outlineVariant)
            .onFocusChanged {
                val now = it.isFocused
                if (now && !focused) UiFeedback.playFocusMove(context, soundsOn)
                focused = now
            }
            .clickable(interactionSource = interaction, indication = null) {
                UiFeedback.playClick(context, soundsOn)
                onClick()
            }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(glyph, size * 0.42f, tint)
    }
}

/** A text action in the player: quiet at rest, white with black type on focus. */
@Composable
fun ChromeButton(
    text: String,
    modifier: Modifier = Modifier,
    glyph: Glyph? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val hoverFocus = remember { FocusRequester() }
    val interaction = remember { MutableInteractionSource() }
    val context = LocalContext.current
    val soundsOn = LocalClickSounds.current
    val shape = RoundedCornerShape(Radii.sm)
    val tint = if (focused) Color.Black else PlayerPaper
    Row(
        modifier
            .height(48.dp)
            .focusRequester(hoverFocus)
            .pointerHoverFocus(hoverFocus)
            .clip(shape)
            .background(if (focused) PlayerPaper else MaterialTheme.colorScheme.outlineVariant)
            .onFocusChanged {
                val now = it.isFocused
                if (now && !focused) UiFeedback.playFocusMove(context, soundsOn)
                focused = now
            }
            .clickable(interactionSource = interaction, indication = null) {
                UiFeedback.playClick(context, soundsOn)
                onClick()
            }
            .padding(horizontal = Overlay.pad),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (glyph != null) GlyphIcon(glyph, 18.dp, tint)
        Txt(text.uppercase(Locale.US), cond(13.sp, tint, 1.6.sp), maxLines = 1)
    }
}

/**
 * The plain spinner: a thin white arc on a faint track. No text, no panel, so
 * a slow source never turns into a screen of its own.
 */
@Composable
fun PlayerSpinner(modifier: Modifier = Modifier, size: Dp = 48.dp) {
    val spin by rememberInfiniteTransition(label = "spinner").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "spin",
    )
    Canvas(modifier.size(size).graphicsLayer { rotationZ = spin }) {
        val stroke = 3.dp.toPx()
        val inset = stroke / 2f
        val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
        drawArc(
            color = PlayerPaper.copy(alpha = 0.16f),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        drawArc(
            color = PlayerPaper,
            startAngle = -90f,
            sweepAngle = 84f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
    }
}

/**
 * Options open in a side sheet, the way the streaming apps do it: it slides in
 * from the right over the picture and takes the ring with it.
 */
@Composable
fun PlayerSheet(
    onClose: () -> Unit,
    initialFocus: FocusRequester,
    content: @Composable ColumnScope.() -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val slide by animateFloatAsState(if (open) 0f else 1f, tween(220))
    val scrim by animateFloatAsState(if (open) 0.50f else 0f, tween(220))
    LaunchedEffect(Unit) {
        open = true
        delay(60)
        // Focus can be refused for a frame or two while the sheet slides in.
        repeat(5) {
            if (runCatching { initialFocus.requestFocus() }.isSuccess) return@LaunchedEffect
            delay(120)
        }
    }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = scrim)))
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(460.dp)
                .graphicsLayer { translationX = size.width * slide }
                .background(Color.Black.copy(alpha = 0.96f))
                .padding(horizontal = Overlay.edgeH, vertical = Overlay.panel),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                PlayerIconButton(Glyph.Close, "Close", size = 40.dp, onClick = onClose)
            }
            Spacer(Modifier.height(Overlay.pad))
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    // The rows own the ring. The scroll container never takes focus:
                    // the player sends the ring back to the first row when a
                    // direction has no neighbour.
                    .focusProperties { canFocus = false }
                    .verticalScroll(rememberScrollState()),
                content = content,
            )
        }
    }
}

/** The heading of a sheet: a label, a line of help, then a hairline. */
@Composable
fun PanelHeader(title: String, subtitle: String) {
    Txt(title.uppercase(Locale.US), cond(14.sp, PlayerPaper, 2.4.sp), maxLines = 1)
    Spacer(Modifier.height(Space.xs))
    Txt(subtitle, body(18.sp, PlayerPaperDim), maxLines = 3)
    Spacer(Modifier.height(Overlay.pad))
    Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
    Spacer(Modifier.height(Space.xs))
}

/** One line of a sheet. Focus draws a crisp white ring; a selection is a quiet tint. */
@Composable
fun SheetRow(
    label: String,
    value: String? = null,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val hoverFocus = remember { FocusRequester() }
    val interaction = remember { MutableInteractionSource() }
    val context = LocalContext.current
    val soundsOn = LocalClickSounds.current
    val shape = RoundedCornerShape(Radii.sm)
    Row(
        modifier
            .fillMaxWidth()
            .height(Overlay.row)
            .focusRequester(hoverFocus)
            .pointerHoverFocus(hoverFocus)
            .clip(shape)
            .background(
                when {
                    focused -> MaterialTheme.colorScheme.outline
                    selected -> MaterialTheme.colorScheme.outlineVariant
                    else -> Color.Transparent
                },
            )
            .border(
                if (focused) 2.dp else 1.dp,
                if (focused) MaterialTheme.colorScheme.focus else Color.Transparent,
                shape,
            )
            .onFocusChanged {
                val now = it.isFocused
                if (now && !focused) UiFeedback.playFocusMove(context, soundsOn)
                focused = now
            }
            .clickable(interactionSource = interaction, indication = null) {
                UiFeedback.playClick(context, soundsOn)
                onClick()
            }
            .padding(horizontal = Overlay.pad),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(
            label,
            body(21.sp, if (selected || focused) PlayerPaper else PlayerPaperDim),
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        if (value != null) {
            Txt(
                value.uppercase(Locale.US),
                cond(12.sp, if (focused || selected) PlayerPaper else PlayerPaperDim, 1.6.sp),
                maxLines = 1,
            )
        }
    }
    Spacer(Modifier.height(2.dp))
}

/** A read-only sheet line: facts, not buttons. No ring, no focus, no click. */
@Composable
fun SheetInfoRow(
    label: String,
    value: String? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .height(Overlay.row)
            .padding(horizontal = Overlay.pad),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(
            label,
            body(21.sp, PlayerPaperDim),
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        if (value != null) {
            Txt(
                value.uppercase(Locale.US),
                cond(12.sp, PlayerPaperDim, 1.6.sp),
                maxLines = 1,
            )
        }
    }
    Spacer(Modifier.height(2.dp))
}

/** A row of choices in a sheet: focused fills white with black type, active stays outlined. */
@Composable
fun SheetTabs(
    options: List<String>,
    selected: String,
    firstFocus: FocusRequester? = null,
    onSelect: (String) -> Unit,
) {
    val context = LocalContext.current
    val soundsOn = LocalClickSounds.current
    Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        options.forEachIndexed { index, option ->
            var focused by remember(option) { mutableStateOf(false) }
            val hoverFocus = remember(option) { FocusRequester() }
            val interaction = remember(option) { MutableInteractionSource() }
            val active = option == selected
            val shape = RoundedCornerShape(Radii.pill)
            Box(
                Modifier
                    .height(Overlay.line)
                    .then(if (index == 0 && firstFocus != null) Modifier.focusRequester(firstFocus) else Modifier)
                    .focusRequester(hoverFocus)
                    .pointerHoverFocus(hoverFocus)
                    .clip(shape)
                    .background(
                        when {
                            focused -> PlayerPaper
                            active -> MaterialTheme.colorScheme.outline
                            else -> MaterialTheme.colorScheme.outlineVariant
                        },
                    )
                    .border(
                        if (focused) 2.dp else 1.dp,
                        when {
                            focused -> MaterialTheme.colorScheme.focus
                            active -> PlayerPaper.copy(alpha = 0.85f)
                            else -> Color.Transparent
                        },
                        shape,
                    )
                    .onFocusChanged {
                        val now = it.isFocused
                        if (now && !focused) UiFeedback.playFocusMove(context, soundsOn)
                        focused = now
                    }
                    .clickable(interactionSource = interaction, indication = null) {
                        UiFeedback.playClick(context, soundsOn)
                        onSelect(option)
                    }
                    .padding(horizontal = Overlay.pad),
                contentAlignment = Alignment.Center,
            ) {
                Txt(
                    option.uppercase(Locale.US),
                    cond(12.sp, if (focused) Color.Black else PlayerPaper, 1.6.sp),
                    maxLines = 1,
                )
            }
        }
    }
    Spacer(Modifier.height(Space.xxs))
}
