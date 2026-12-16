package com.aussie.tv.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aussie.tv.R

/** Opaque ARGB color from a 0xRRGGBB int (feed/team colors). */
fun argb(rgb: Int): Color = Color(0xFF000000.toInt() or rgb)

/**
 * Tones that are the same in every preset: the ink the palette is read against.
 * [ImagePalette] supplies only the six colours that move with the artwork, so
 * these stay here rather than be repeated twelve times.
 */
private object Ink {
    /** Near-white body ink (Apple-like, not pure white, so it does not glare). */
    val primary = Color(0xFFF5F5F7)
    /** One step down, for secondary copy. */
    val secondary = Color(0xFFEBEBF5)
    /** Caption / meta ink. */
    val muted = Color(0xFFEBEBF5).copy(alpha = 0.45f)
    /** Ink drawn on top of a filled accent. */
    val onAccent = Color(0xFF000000)
    /** Destructive. */
    val danger = Color(0xFFFF453A)
    /** Positive / confirmed. */
    val success = Color(0xFF32D74B)
    /** The focus ring, read from the couch. */
    val focus = Color.White
    /** Hairline dividers. */
    val border = Color.White.copy(alpha = 0.08f)
    /** Emphasised dividers and input outlines. */
    val borderStrong = Color.White.copy(alpha = 0.20f)
}

/**
 * Roles Material 3 has no slot for.
 *
 * Google's documented way to add them is an extension property on [ColorScheme]
 * whose getter reads a CompositionLocal (see "Extend Material Theming" in the
 * Compose design-systems guide). Call sites therefore stay on
 * `MaterialTheme.colorScheme.*` for every role, and a Material component added
 * tomorrow reads the same palette as the hand-written ones.
 */
@Immutable
data class ExtendedRoles(
    /** Caption and meta ink. */
    val muted: Color,
    /** Positive / confirmed. */
    val success: Color,
    /** The focus ring. */
    val focus: Color,
    /** The brighter of the two brand accents, used to close a gradient. */
    val accentStrong: Color,
)

/** Provided by [AuTheme]; the default only exists so a stray read is not black. */
val LocalExtendedRoles = staticCompositionLocalOf {
    ExtendedRoles(
        muted = Ink.muted,
        success = Ink.success,
        focus = Ink.focus,
        accentStrong = Color.White,
    )
}

/** M3 has no "muted" role; this is the one every caption reads. */
val ColorScheme.muted: Color
    @Composable get() = LocalExtendedRoles.current.muted

/** M3 has no "success" role. */
val ColorScheme.success: Color
    @Composable get() = LocalExtendedRoles.current.success

/** M3 has no focus role; the ring is drawn by hand all over the app. */
val ColorScheme.focus: Color
    @Composable get() = LocalExtendedRoles.current.focus

/** The brighter brand accent, used where two accents meet. */
val ColorScheme.accentStrong: Color
    @Composable get() = LocalExtendedRoles.current.accentStrong

/** OLED glass surfaces: near-black, just enough blue to not look dead on a panel that is off. */
val OledSurface = Color(0xFF06070A)
val OledSurfaceElevated = Color(0xFF101218)

/*
 * The player chrome is neutral on purpose: black scrims, white type, one white
 * focus ring. It sits over someone's film, so the shop colours stay outside.
 * The full-screen player, multiview and the YouTube overlay all draw from here,
 * so a dock, a sheet and a spinner look the same everywhere.
 */
val PlayerInk = Color(0xFF070707)
val PlayerPaper = Color(0xFFFFFFFF)
val PlayerPaperDim = Color(0xFFB8B8B8)

/** The broadcast scorebug: near-black bug and score chip over club colours. */
val ScorebugInk = Color(0xFF0D0E11)
val ScorebugScore = Color(0xFF17191E)
val ScorebugState = Color(0xFF2A2D34)

/*
 * Weather skies. Each condition is an accent, a mid tone and a deep tone,
 * stacked into the hero gradient. Wet and overnight skies stay cool and
 * neutral on purpose: a themed accent would turn them olive and stop
 * reading as sky.
 */
val SkyStorm = Color(0xFFBCA8FF)
val SkyStormMid = Color(0xFF2C2244)
val SkyStormDeep = Color(0xFF0D0A16)
val SkySnow = Color(0xFFE6F1FB)
val SkySnowMid = Color(0xFF243343)
val SkySnowDeep = Color(0xFF0F1720)
val SkyRain = Color(0xFFA9D8E8)
val SkyRainMid = Color(0xFF17313C)
val SkyRainDeep = Color(0xFF0A1418)
val SkyNight = Color(0xFFCFD8F0)
val SkyNightMid = Color(0xFF141A2A)
val SkyNightDeep = Color(0xFF080A12)

/** Pale ice-blue for snow on precipitation chips and range bars. */
val SkySnowTint = Color(0xFFE3F2FF)

/** Rainfall scale, light to heavy, and the empty radar while tiles load. */
val RadarLight = Color(0xFF3B7DD8)
val RadarModerate = Color(0xFF3FBFA0)
val RadarHeavy = Color(0xFFF2CE4B)
val RadarStorm = Color(0xFFE8573F)
val RadarExtreme = Color(0xFFB03AA8)
val RadarEmpty = Color(0xFF10161C)

/**
 * One preset palette as an M3 [ColorScheme].
 *
 * Slot choice, so a Material component and a hand-written one agree:
 *
 * | preset field | M3 slot |
 * |---|---|
 * | night | background / surfaceDim / surfaceContainerLowest |
 * | panel | surface / surfaceContainer |
 * | panelHi | surfaceVariant / surfaceContainerHigh |
 * | accent | primary / surfaceTint |
 * | accentHi | inversePrimary / tertiary |
 * | secondary | secondary |
 *
 * The ink tones come from [Ink] so every preset is read against the same
 * contrast, which is what keeps the cream text and the focus ring legible on
 * every poster background.
 */
private fun ImagePalette.toColorScheme(): ColorScheme = darkColorScheme(
    primary = Color(accent),
    onPrimary = Ink.onAccent,
    primaryContainer = Color(panelHi),
    onPrimaryContainer = Ink.primary,
    inversePrimary = Color(accentHi),
    secondary = Color(secondary),
    onSecondary = Ink.onAccent,
    secondaryContainer = Color(panelHi),
    onSecondaryContainer = Ink.primary,
    tertiary = Color(accentHi),
    onTertiary = Ink.onAccent,
    tertiaryContainer = Color(panel),
    onTertiaryContainer = Ink.primary,
    background = Color(night),
    onBackground = Ink.primary,
    surface = Color(panel),
    onSurface = Ink.primary,
    surfaceVariant = Color(panelHi),
    onSurfaceVariant = Ink.secondary.copy(alpha = 0.68f),
    surfaceTint = Color(accent),
    inverseSurface = Ink.primary,
    inverseOnSurface = Color(night),
    error = Ink.danger,
    onError = Ink.onAccent,
    errorContainer = Ink.danger,
    onErrorContainer = Ink.onAccent,
    outline = Ink.borderStrong,
    outlineVariant = Ink.border,
    scrim = Color.Black,
    surfaceBright = Color(panelHi),
    surfaceDim = Color(night),
    surfaceContainerLowest = Color(night),
    surfaceContainerLow = Color(night),
    surfaceContainer = Color(panel),
    surfaceContainerHigh = Color(panelHi),
    surfaceContainerHighest = Color(panelHi),
)

private fun ImagePalette.toExtendedRoles(): ExtendedRoles = ExtendedRoles(
    muted = Ink.muted,
    success = Ink.success,
    focus = Ink.focus,
    accentStrong = Color(accentHi),
)

/**
 * Theme entry point. Call once, above everything that draws.
 *
 * Builds the immutable [ColorScheme] from [DesignPalette] and hands it - with
 * [AuTypography] and [AuShapes] - to [MaterialTheme], so the Material
 * subsystems and this app's tokens are a single source of truth. Nothing here
 * writes to a global: the palette is read from composition.
 */
@Composable
fun AuTheme(content: @Composable () -> Unit) {
    val colorScheme = remember { DesignPalette.toColorScheme() }
    val roles = remember { DesignPalette.toExtendedRoles() }
    CompositionLocalProvider(LocalExtendedRoles provides roles) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AuTypography,
            shapes = AuShapes,
            content = content,
        )
    }
}

/*
 * Broadcast type, the modern streaming-service system: Inter (high x-height
 * grotesk) carries body copy, labels and headlines, Barlow Semi Condensed
 * carries channel names, the clock and scores. Both avoid thin strokes and
 * decorative shapes, so they hold up from the couch. SIL Open Font License
 * (Google Fonts).
 */

@OptIn(ExperimentalTextApi::class)
private fun inter(weight: FontWeight) = Font(
    R.font.inter,
    weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

/** Inter (variable): body copy and labels; weights follow FontWeight in .copy(). */
val Sans = FontFamily(
    inter(FontWeight.Normal),
    inter(FontWeight.Medium),
    inter(FontWeight.SemiBold),
    inter(FontWeight.Bold),
)

/** Inter Bold and ExtraBold: headlines and hero titles. */
val Display = FontFamily(inter(FontWeight.Bold), inter(FontWeight.ExtraBold))

/** Barlow Semi Condensed SemiBold: labels, channel names, clock and scores. */
val Condensed = FontFamily(Font(R.font.barlow_semi_condensed_semibold, FontWeight.SemiBold))

/**
 * M3 type scale set in the app's own faces, so a Material component lands on the
 * same typography as everything hand-written around it. Screen copy itself goes
 * through [display] / [cond] / [body] / [slab], which take an explicit size.
 */
val AuTypography = Typography(
    displayLarge = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 57.sp, lineHeight = 64.sp, letterSpacing = (-0.25).sp),
    displayMedium = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 45.sp, lineHeight = 52.sp),
    displaySmall = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 36.sp, lineHeight = 44.sp),
    headlineLarge = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 40.sp),
    headlineMedium = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 36.sp),
    headlineSmall = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 32.sp),
    titleLarge = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.15.sp),
    titleSmall = TextStyle(fontFamily = Condensed, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    bodyLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.5.sp),
    bodyMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.25.sp),
    bodySmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp),
    labelLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    labelMedium = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp),
    labelSmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp),
)

/** M3 shape scale built from [Radii], so a Material card matches a hand-built one. */
val AuShapes = Shapes(
    extraSmall = RoundedCornerShape(Radii.xs),
    small = RoundedCornerShape(Radii.sm),
    medium = RoundedCornerShape(Radii.md),
    large = RoundedCornerShape(Radii.lg),
    extraLarge = RoundedCornerShape(Radii.xl),
)

/** Inter sets a little larger than the faces it replaced, so sizes scale down to match. */
private const val DISPLAY_SCALE = 0.88f
/** Barlow Semi Condensed is narrower than the old gothic, so it sets at full size. */
private const val COND_SCALE = 0.98f
/** Keeps tracked kickers to the line length they had before the font swap. */
private const val CAPS_SCALE = 0.96f

@Composable
fun display(
    size: TextUnit,
    color: Color = MaterialTheme.colorScheme.onSurface,
    letter: TextUnit = 0.5.sp,
): TextStyle = TextStyle(
    fontFamily = Display,
    fontWeight = FontWeight.Bold,
    fontSize = size * DISPLAY_SCALE,
    lineHeight = size * DISPLAY_SCALE * 1.12f,
    letterSpacing = letter * 0.3f,
    color = color,
)

@Composable
fun cond(
    size: TextUnit,
    color: Color = MaterialTheme.colorScheme.onSurface,
    letter: TextUnit = 1.5.sp,
): TextStyle = TextStyle(
    fontFamily = Condensed,
    fontSize = size * COND_SCALE,
    lineHeight = size * COND_SCALE * 1.18f,
    letterSpacing = letter,
    color = color,
)

/** Clock and score digits. Tabular numerals stop the jitter every second. */
@Composable
fun digits(
    size: TextUnit,
    color: Color = MaterialTheme.colorScheme.onSurface,
    letter: TextUnit = 1.5.sp,
): TextStyle = cond(size, color, letter).copy(fontFeatureSettings = "tnum")

/** Uppercase label/caption text. */
@Composable
fun labelCaps(
    size: TextUnit,
    color: Color = MaterialTheme.colorScheme.primary,
    letter: TextUnit = 2.sp,
): TextStyle = TextStyle(
    fontFamily = Sans,
    fontWeight = FontWeight.SemiBold,
    fontSize = size * CAPS_SCALE,
    lineHeight = size * 1.3f,
    letterSpacing = letter * 0.85f,
    color = color,
)

/**
 * Body copy. The 24 sp default is the shelf and hero band; prose inside a panel sets 18–20 sp,
 * a dense row 14–17 sp, and a muted one-line caption 11–13 sp. Nothing goes below 11 sp.
 */
@Composable
fun body(
    size: TextUnit = 24.sp,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
): TextStyle = TextStyle(
    fontFamily = Sans,
    fontSize = size,
    lineHeight = size * 1.38f,
    color = color,
)

/** Corner radius tokens (aligned to TV Material / JetStream: small, crisp). */
object Radii {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val pill = 999.dp
}

/**
 * Focus-lift scale tokens for [Focusable] surfaces.
 * Scales shrink as surface width grows so wide rows never clip their ring
 * while pills, cards and tiles lift clearly from a couch.
 */
object FocusScale {
    /** Fixed-frame tiles, bordered rows and read-only scroll anchors. */
    const val none = 1f
    /** Full-width rows, banners and text fields. */
    const val row = 1.015f
    /** Inline pills, tabs, chips and compact controls. */
    const val chip = 1.04f
    /** Standard cards, posters and action buttons (default for [Focusable]). */
    const val card = 1.05f
    /** Prominent channel and media tiles. */
    const val prominent = 1.06f
}

/** Spacing tokens (dp). */
object Space {
    val xxs = 4.dp
    val xs = 8.dp
    val sm = 10.dp
    val md = 14.dp
    val lg = 20.dp
    val xl = 28.dp
    val xxl = 36.dp
    val section = 24.dp
    val gutter = 16.dp
    val rowGap = 22.dp
}

/** TV layout tokens (single source of truth for screen sizing). */
object TvLayout {
    /**
     * Horizontal screen inset. Televisions crop a few percent of the picture at
     * the edges, so nothing the remote must reach sits against them. Every
     * screen and every overlay reads this one value, so they move together.
     *
     * 28 dp keeps the first tab and the last card clear of TV overscan on a
     * 960 dp shield-width panel without squeezing shelves.
     */
    val safeH = 28.dp
    /** Vertical screen inset. 3% of a 540 dp panel is 16 dp; keep the top bar out of the crop. */
    val safeV = 16.dp
    /** Global top navigation bar height (TopNav content). */
    val topNavHeight = 40.dp
    /** Inner per-screen tab/switch bar height. */
    val tabBarHeight = 36.dp
    /**
     * Room between a screen's own bar and the first content under it. Root adds
     * none under the top nav: every screen's bar brings its own height.
     */
    val contentTopGap = 2.dp
    /** Vertical spacing between shelf rows/sections. */
    val shelfRowSpacing = 4.dp
    /** Horizontal spacing between cards in a shelf row. */
    val shelfCardGap = 6.dp
    /** Spacing for dense grids (See All / playlists). */
    val shelfDenseGap = 8.dp
    /** Horizontal inset for shelf/content rows. */
    val shelfHorizontalPadding = 4.dp
    /** Minimum width for an app tile: wide enough for a two-word name at 15 sp from the couch. */
    val shelfTileMinWidth = 138.dp
    /** Guide grid: width of the channel column on the left. */
    val guideChannelCol = 232.dp
    /** Guide grid: height of one programme row. */
    val guideRowHeight = 68.dp
    /** Room above a row's header. A row that needs air under its header stacks a second one. */
    val shelfTopPadding = 2.dp
    /** Room under a row's cards. */
    val shelfBottomPadding = 2.dp
    /** Room under the last row of a screen. */
    val shelfEndPadding = 4.dp
    /** Width of shelf cards: 240 dp (16:9 ratio, fits 960 dp panel with insets). */
    val shelfCardWidth = 240.dp
    /** Height of shelf cards: 135 dp (16:9 ratio, consistent with card width). */
    val shelfCardHeight = 135.dp
}

/**
 * Overlay frame. Every layer that floats over a screen or a picture - the player
 * chrome, the guide over video, the reminder banner, the radar and the toast -
 * reads these instead of typing its own inset, so one overlay lines up with the
 * next and with the safe frame under it.
 */
object Overlay {
    /** Inset from the screen edge. [TvLayout] owns the number. */
    val edgeH = TvLayout.safeH
    val edgeV = TvLayout.safeV

    /** Padding inside an overlay card, banner or toast. */
    val pad = Space.md
    /** Padding inside a dialog or a side sheet. */
    val panel = Space.lg
    /** Gap between the blocks of one overlay. */
    val gap = Space.sm

    /** One full overlay row: a dock button, a sheet row or a toast line. */
    val row = 56.dp
    /** One thin overlay line: the timeline track or the guide's info strip. */
    val line = 40.dp
    /** A compact row: the guide's header and time ruler. */
    val compactRow = 28.dp

    /** The player dock's height above the bottom edge: line, gap, button row. */
    val dock = edgeV + line + gap + row
    /** A card clears the open dock by one gap. */
    val dockLift = dock + gap
}

/**
 * The one AUSSIE look: OLED minimal. Pure black ground, graphite surfaces,
 * near-white ink, white accent. No backdrop art. Keep in sync with
 * colors.xml and WebUi.
 */
val DesignPalette = ImagePalette(
    0xFF000000.toInt(), // night
    0xFF0D0D0D.toInt(), // panel
    0xFF1A1A1A.toInt(), // panelHi
    0xFFF5F5F7.toInt(), // accent (white)
    0xFFF5F5F7.toInt(), // accentStrong (same accent)
    0xFF8A8A8A.toInt(), // secondary
)

val DesignArt = R.drawable.splash_bg
const val DesignScene = "AUSSIE"



