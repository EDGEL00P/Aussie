package com.aussie.tv.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * API-30-safe frosted glass presets.
 *
 * Android 11 (Shield TV) has neither AGSL RuntimeShader (API 33) nor
 * Compose RenderEffect blur (API 31). Instead, AUSSIE pre-blurs the active
 * backdrop drawable once at 1/6 scale on a worker thread, caches the blurred
 * [ImageBitmap], and layers it under a translucent tonal veil, diagonal
 * specular highlight, and luminous hairline rim.
 */
enum class GlassStyle(val key: String, val label: String) {
    Off("off", "OFF"),
    Frosted("frosted", "FROSTED"),
    Crystal("crystal", "CRYSTAL"),
    Oled("oled", "OLED"),
    ;

    companion object {
        fun fromKey(key: String?): GlassStyle =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: Frosted
    }
}

val LocalGlassStyle = compositionLocalOf { GlassStyle.Frosted }
val LocalBlurredBackdrop = compositionLocalOf<ImageBitmap?> { null }
/** Alias kept for callers referencing the original backdrop local name. */
val LocalGlassBackdrop = LocalBlurredBackdrop

/**
 * Pre-blurs theme backdrop drawables once at low resolution (~320x180) and
 * caches the resulting [ImageBitmap] for zero-jank 60 fps panel drawing.
 */
object BlurredBackdropCache {

    private val cache = ConcurrentHashMap<Int, ImageBitmap>()

    fun peek(@DrawableRes art: Int): ImageBitmap? = cache[art]

    suspend fun get(context: Context, @DrawableRes art: Int): ImageBitmap? {
        cache[art]?.let { return it }
        return withContext(Dispatchers.Default) {
            cache[art]?.let { return@withContext it }
            val result = runCatching {
                val res = context.applicationContext.resources
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeResource(res, art, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 240 && bounds.outHeight / (sample * 2) >= 135) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val decoded = BitmapFactory.decodeResource(res, art, opts) ?: return@runCatching null
                val targetW = min(decoded.width, 240).coerceAtLeast(16)
                val targetH = max(16, (decoded.height * targetW) / decoded.width.coerceAtLeast(1))
                val scaled = if (decoded.width != targetW || decoded.height != targetH) {
                    Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                        if (it !== decoded) decoded.recycle()
                    }
                } else {
                    decoded
                }
                val pixels = IntArray(scaled.width * scaled.height)
                scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
                stackBlurArgb(pixels, scaled.width, scaled.height, radius = 12)
                val blurred = Bitmap.createBitmap(scaled.width, scaled.height, Bitmap.Config.ARGB_8888)
                blurred.setPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
                if (scaled !== blurred) scaled.recycle()
                blurred.asImageBitmap()
            }.getOrNull()
            if (result != null) cache[art] = result
            result
        }
    }

    /**
     * The same blur for a live wallpaper bitmap (Sofadrop's backdrop), scaled to
     * the glass resolution. Uncached on purpose: a fresh wallpaper arrives every
     * few minutes anyway, so a key would only hold bitmaps the screen no longer
     * shows.
     */
    suspend fun blur(source: ImageBitmap): ImageBitmap? = withContext(Dispatchers.Default) {
        runCatching {
            val decoded = source.asAndroidBitmap()
            if (decoded.width <= 0 || decoded.height <= 0) return@runCatching null
            val targetW = min(decoded.width, 240).coerceAtLeast(16)
            val targetH = max(16, (decoded.height * targetW) / decoded.width.coerceAtLeast(1))
            val scaled = if (decoded.width != targetW || decoded.height != targetH) {
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
            } else {
                decoded
            }
            val pixels = IntArray(scaled.width * scaled.height)
            scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
            stackBlurArgb(pixels, scaled.width, scaled.height, radius = 12)
            val blurred = Bitmap.createBitmap(scaled.width, scaled.height, Bitmap.Config.ARGB_8888)
            blurred.setPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
            if (scaled !== decoded) scaled.recycle()
            blurred.asImageBitmap()
        }.getOrNull()
    }

    /**
     * Fast two-pass box/stack blur on an ARGB_8888 pixel array.
     * Pure Kotlin so it runs identically on API 30 and JVM unit tests.
     */
    fun stackBlurArgb(pixels: IntArray, width: Int, height: Int, radius: Int) {
        if (radius < 1 || width <= 1 || height <= 1 || pixels.size < width * height) return
        val r = radius.coerceIn(1, min(width, height) - 1)
        val temp = IntArray(width * height)
        val div = r * 2 + 1

        // Two passes approximate a smooth Gaussian curve at O(W*H).
        repeat(2) {
            // Horizontal pass -> temp
            for (y in 0 until height) {
                val rowOffset = y * width
                var rSum = 0
                var gSum = 0
                var bSum = 0
                for (i in -r..r) {
                    val x = i.coerceIn(0, width - 1)
                    val px = pixels[rowOffset + x]
                    rSum += (px ushr 16) and 0xFF
                    gSum += (px ushr 8) and 0xFF
                    bSum += px and 0xFF
                }
                for (x in 0 until width) {
                    val a = pixels[rowOffset + x] and (0xFF shl 24)
                    temp[rowOffset + x] = a or
                        ((rSum / div) shl 16) or
                        ((gSum / div) shl 8) or
                        (bSum / div)
                    val outX = (x - r).coerceIn(0, width - 1)
                    val inX = (x + r + 1).coerceIn(0, width - 1)
                    val outPx = pixels[rowOffset + outX]
                    val inPx = pixels[rowOffset + inX]
                    rSum += ((inPx ushr 16) and 0xFF) - ((outPx ushr 16) and 0xFF)
                    gSum += ((inPx ushr 8) and 0xFF) - ((outPx ushr 8) and 0xFF)
                    bSum += (inPx and 0xFF) - (outPx and 0xFF)
                }
            }
            // Vertical pass -> pixels
            for (x in 0 until width) {
                var rSum = 0
                var gSum = 0
                var bSum = 0
                for (i in -r..r) {
                    val y = i.coerceIn(0, height - 1)
                    val px = temp[y * width + x]
                    rSum += (px ushr 16) and 0xFF
                    gSum += (px ushr 8) and 0xFF
                    bSum += px and 0xFF
                }
                for (y in 0 until height) {
                    val idx = y * width + x
                    val a = temp[idx] and (0xFF shl 24)
                    pixels[idx] = a or
                        ((rSum / div) shl 16) or
                        ((gSum / div) shl 8) or
                        (bSum / div)
                    val outY = (y - r).coerceIn(0, height - 1)
                    val inY = (y + r + 1).coerceIn(0, height - 1)
                    val outPx = temp[outY * width + x]
                    val inPx = temp[inY * width + x]
                    rSum += ((inPx ushr 16) and 0xFF) - ((outPx ushr 16) and 0xFF)
                    gSum += ((inPx ushr 8) and 0xFF) - ((outPx ushr 8) and 0xFF)
                    bSum += (inPx and 0xFF) - (outPx and 0xFF)
                }
            }
        }
    }
}

@Composable
fun rememberBlurredBackdrop(@DrawableRes art: Int): ImageBitmap? {
    val context = LocalContext.current
    var bitmap by remember(art) { mutableStateOf(BlurredBackdropCache.peek(art)) }
    LaunchedEffect(art) {
        if (bitmap == null) {
            bitmap = BlurredBackdropCache.get(context, art)
        }
    }
    return bitmap
}

@Composable
fun rememberGlassBackdrop(@DrawableRes art: Int): ImageBitmap? = rememberBlurredBackdrop(art)

/**
 * The live wallpaper blurred for glass, recomputed once per wallpaper and null
 * while none is showing - the glass falls back to its tonal fill then.
 */
@Composable
fun rememberGlassBackdrop(bitmap: ImageBitmap?): ImageBitmap? {
    var blurred by remember(bitmap) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(bitmap) {
        blurred = bitmap?.let { BlurredBackdropCache.blur(it) }
    }
    return blurred
}

/**
 * Applies AUSSIE's API-30 frosted-glass surface: pre-blurred backdrop texture
 * + tonal tint + subtle top-left specular sheen + hairline rim.
 * Falls back cleanly to the solid [fallbackFill] when [GlassStyle.Off] is chosen.
 */
fun Modifier.glassPanel(
    shape: Shape,
    fallbackFill: Color,
    borderColor: Color,
    elevated: Boolean = true,
): Modifier = composed {
    val style = LocalGlassStyle.current
    val blurred = LocalBlurredBackdrop.current
    if (style == GlassStyle.Off) {
        this
            .clip(shape)
            .background(fallbackFill)
            .border(1.dp, borderColor, shape)
    } else {
        val tintAlpha = when (style) {
            GlassStyle.Frosted -> if (elevated) 0.78f else 0.66f
            GlassStyle.Crystal -> if (elevated) 0.54f else 0.44f
            GlassStyle.Oled -> if (elevated) 0.90f else 0.84f
            GlassStyle.Off -> 1f
        }
        val blurAlpha = when (style) {
            GlassStyle.Frosted -> 0.42f
            GlassStyle.Crystal -> 0.62f
            GlassStyle.Oled -> 0.16f
            GlassStyle.Off -> 0f
        }
        val specAlpha = when (style) {
            GlassStyle.Frosted -> 0.11f
            GlassStyle.Crystal -> 0.19f
            GlassStyle.Oled -> 0.06f
            GlassStyle.Off -> 0f
        }
        val rim = when (style) {
            GlassStyle.Crystal -> Color.White.copy(alpha = 0.28f)
            GlassStyle.Frosted -> Color.White.copy(alpha = 0.18f)
            GlassStyle.Oled -> Color.White.copy(alpha = 0.12f)
            GlassStyle.Off -> borderColor
        }
        val baseTint = if (style == GlassStyle.Oled) Color(0xFF06070A) else fallbackFill
        this
            .clip(shape)
            .drawWithCache {
                val specular = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = specAlpha),
                        Color.White.copy(alpha = specAlpha * 0.25f),
                        Color.Transparent,
                    ),
                    start = Offset.Zero,
                    end = Offset(size.width * 0.85f, size.height * 0.9f),
                )
                val destSize = IntSize(
                    size.width.toInt().coerceAtLeast(1),
                    size.height.toInt().coerceAtLeast(1),
                )
                onDrawBehind {
                    drawRect(baseTint.copy(alpha = tintAlpha))
                    if (blurred != null && blurAlpha > 0f) {
                        drawImage(
                            image = blurred,
                            dstOffset = IntOffset.Zero,
                            dstSize = destSize,
                            alpha = blurAlpha,
                        )
                        drawRect(baseTint.copy(alpha = tintAlpha * 0.82f))
                    }
                    drawRect(specular)
                }
            }
            .border(1.dp, rim, shape)
    }
}
