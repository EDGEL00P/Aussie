package com.aussie.tv.ui

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.aussie.tv.data.Net
import com.aussie.tv.data.SportLogos
import com.aussie.tv.data.attempt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.max

/** Bounded by kilobytes, not by count: 160 decoded bitmaps never used to leave memory (H59). */
private val logoCache = object : android.util.LruCache<String, ImageBitmap>(8 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height / 256 + 1
}

/** Addresses that failed to load, with a 3-minute TTL so transient offline failures recover automatically. */
private val failedLogos = java.util.concurrent.ConcurrentHashMap<String, Long>()
private const val LOGO_FAIL_TTL_MS = 3 * 60_000L
private val logoPermits = kotlinx.coroutines.sync.Semaphore(6)
private val logoInFlight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<ImageBitmap?>>()
private val logoFetchScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

private fun isFailedLogo(key: String): Boolean {
    val at = failedLogos[key] ?: return false
    return System.currentTimeMillis() - at < LOGO_FAIL_TTL_MS
}

private fun markFailedLogo(key: String) {
    val now = System.currentTimeMillis()
    if (failedLogos.size > 500) {
        failedLogos.entries.removeIf { now - it.value >= LOGO_FAIL_TTL_MS }
        if (failedLogos.size > 500) failedLogos.clear()
    }
    failedLogos[key] = now
}

private val logosInitMutex = kotlinx.coroutines.sync.Mutex()

/** Bundled (asset://) or remote logo, decoded small. Null when it cannot be read. */
private suspend fun loadLogo(assets: AssetManager, url: String, maxPx: Int): ImageBitmap? {
    val safeMaxPx = maxPx.coerceAtLeast(1)
    val key = "$url@$safeMaxPx"
    logoCache.get(key)?.let { return it }
    val deferred = logoInFlight.computeIfAbsent(key) {
        logoFetchScope.async {
            try {
                logoPermits.withPermit {
                    attempt {
                        val bytes = if (url.startsWith("asset://")) {
                            assets.open(url.removePrefix("asset://")).use { it.readBytes() }
                        } else {
                            // The shared client: Secure DNS, cancellation, and a socket that is always closed.
                            Net.bytes(url, timeoutMs = 10_000)
                        }
                        // Large artwork is sampled down while it decodes, not decoded whole and shrunk after.
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@attempt null
                        var sample = 1
                        while (bounds.outWidth / (sample * 2) >= safeMaxPx || bounds.outHeight / (sample * 2) >= safeMaxPx) {
                            sample *= 2
                        }
                        val options = BitmapFactory.Options().apply { inSampleSize = sample }
                        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return@attempt null
                        val widest = max(raw.width, raw.height)
                        val scaled = if (widest > safeMaxPx) {
                            // Both dimensions are bounded: a tall crest costs what a wide one does.
                            val ratio = safeMaxPx.toFloat() / widest
                            val out = Bitmap.createScaledBitmap(
                                raw,
                                max(1, (raw.width * ratio).toInt()),
                                max(1, (raw.height * ratio).toInt()),
                                true,
                            )
                            if (out !== raw) raw.recycle()
                            out
                        } else raw
                        scaled.asImageBitmap()
                    }.getOrNull()
                }
            } finally {
                logoInFlight.remove(key)
            }
        }
    }
    return deferred.await()
}

/** A logo's journey: one that failed must be told apart from one still loading. */
private sealed interface LogoState {
    data object Loading : LogoState
    data class Ready(val bitmap: ImageBitmap) : LogoState
    data object Failed : LogoState
}

/**
 * A logo on a transparent background. Draws nothing until it has loaded. One
 * that cannot be loaded draws [fallback], so a crest never leaves an empty box (M48).
 */
@Composable
fun LogoImage(
    url: String?,
    modifier: Modifier = Modifier,
    maxPx: Int = 192,
    fallback: (@Composable () -> Unit)? = null,
    /** Show only the square at the top of a tall image: a badge's emblem, not its wordmark. */
    topSquare: Boolean = false,
) {
    val assets = LocalContext.current.assets
    val key = url?.let { "$it@$maxPx" }
    // The state belongs to this key: produceState would carry the previous logo
    // over for a frame whenever a recycled card gets a new address.
    var state by remember(key) {
        mutableStateOf<LogoState>(
            when {
                key == null -> LogoState.Failed
                isFailedLogo(key) -> LogoState.Failed
                else -> logoCache.get(key)?.let { LogoState.Ready(it) } ?: LogoState.Loading
            },
        )
    }
    LaunchedEffect(key) {
        if (state is LogoState.Loading && url != null && key != null) {
            val loaded = loadLogo(assets, url, maxPx)
            state = if (loaded != null) {
                logoCache.put(key, loaded)
                LogoState.Ready(loaded)
            } else {
                markFailedLogo(key)
                LogoState.Failed
            }
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        when (val current = state) {
            is LogoState.Ready -> {
                // A tall badge (an emblem over its wordmark) fitted whole into a
                // small square shrinks to a sliver. A tall one shows its top square.
                val tall = current.bitmap.height > current.bitmap.width * 5 / 4
                Image(
                    current.bitmap,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = if (topSquare && tall) ContentScale.Crop else ContentScale.Fit,
                    alignment = Alignment.TopCenter,
                )
            }
            LogoState.Failed -> fallback?.invoke()
            LogoState.Loading -> Unit
        }
    }
}

/**
 * Club crest: the feed's logo, else a looked-up badge for that sport, else the
 * club's initials on its own colour while nothing better is known, or when the
 * artwork itself cannot be drawn.
 */
@Composable
fun Crest(name: String, logo: String?, tint: Color, size: Dp, sportKey: String? = null) {
    val context = LocalContext.current
    // Remembered per club: a recycled row never shows the previous club's badge.
    var resolved by remember(name, logo, sportKey) { mutableStateOf(logo) }
    LaunchedEffect(name, logo, sportKey) {
        if (logo == null && sportKey != null) resolved = SportLogos.teamBadge(context, name, sportKey)
    }
    val url = resolved
    if (url != null) {
        LogoImage(url, Modifier.size(size), maxPx = 160, fallback = { Monogram(name, tint, size) })
    } else {
        Monogram(name, tint, size)
    }
}

/** The club's initials on its own colour. */
@Composable
private fun Monogram(name: String, tint: Color, size: Dp) {
    Box(
        Modifier
            .size(size)
            .background(tint.copy(alpha = 0.18f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Txt(monogram(name), cond((size.value * 0.36f).sp, tint, 0.4.sp), maxLines = 1)
    }
}

/**
 * True once the bundled logo folders have been read. That scan is asset I/O,
 * so it runs off the composition and never inside it (M48).
 */
@Composable
private fun logosReady(context: android.content.Context): Boolean {
    if (SportLogos.isLoaded) return true
    val ready by produceState(false) {
        logosInitMutex.withLock {
            if (!SportLogos.isLoaded) {
                withContext(Dispatchers.IO) { runCatching { SportLogos.init(context) } }
            }
        }
        value = SportLogos.isLoaded
    }
    return ready
}

/**
 * League logo on a light plate, so dark and light artwork both read on the
 * dark theme. Falls back to the league's short name.
 */
@Composable
fun LeagueLogo(key: String?, short: String, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val ready = logosReady(context)
    val url = if (ready) SportLogos.league(key) else null
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.22f))
            .background(if (url != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            LogoImage(
                url,
                Modifier.fillMaxSize().padding(size * 0.12f),
                fallback = { LeagueShort(short, size) },
                topSquare = true,
            )
        } else {
            LeagueShort(short, size)
        }
    }
}

@Composable
private fun LeagueShort(short: String, size: Dp) {
    Txt(short.take(4), cond((size.value * 0.3f).sp, MaterialTheme.colorScheme.primary, 0.6.sp), maxLines = 1)
}

/** Sport pictogram, or nothing when the sport has none. */
@Composable
fun SportIcon(sportKey: String?, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    if (!logosReady(context)) return
    val url = SportLogos.sport(sportKey) ?: return
    if (url.contains("/league/")) {
        Box(
            modifier
                .size(size)
                .clip(RoundedCornerShape(size * 0.22f))
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            LogoImage(url, Modifier.fillMaxSize().padding(size * 0.12f), maxPx = 128, topSquare = true)
        }
    } else {
        LogoImage(url, modifier.size(size), maxPx = 128)
    }
}
