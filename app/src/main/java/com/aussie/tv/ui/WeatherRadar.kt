package com.aussie.tv.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aussie.tv.data.Forecast
import com.aussie.tv.data.Net
import com.aussie.tv.data.WeatherRepository
import com.aussie.tv.data.attempt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tan

private const val MIN_ZOOM = 7
/** OpenStreetMap serves every level up to 19. */
private const val MAX_ZOOM = 18
/** RainViewer radar tiles stop at 7, so deeper views zoom the 7 tile up. */
private const val RADAR_MAX_ZOOM = 7
private const val TILE_UA = "AndroidTV/1.0 (Android TV launcher; +https://github.com/aussie-tv)"
private val RADAR_SHAPE = RoundedCornerShape(Radii.xl)

/**
 * Rain radar over a real street map.
 *
 * The map is OpenStreetMap raster: no key, every street, every zoom. Radar is
 * RainViewer, which is free for personal use but stops at zoom 7, so deeper
 * views scale the zoom 7 tile up instead of asking for tiles that do not exist.
 * Both services require visible credit, so the map carries it.
 */
@Composable
fun RadarOverlay(forecast: Forecast, clock24: Boolean = true, onClose: () -> Unit) {
    // Under an active player: draw nothing so the Android Dialog window never covers video.
    if (LocalPlayerActive.current) return
    var radar by remember { mutableStateOf<WeatherRepository.Radar?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var index by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var zoom by remember { mutableIntStateOf(9) }
    var satellite by remember { mutableStateOf(false) }

    BackHandler(enabled = !LocalPlayerActive.current) { onClose() }

    LaunchedEffect(attempt) {
        val first = radar == null
        if (first) loading = true
        error = null
        try {
            attempt { WeatherRepository.radar() }
                .onSuccess { loaded ->
                    radar = loaded
                    val last = loaded.frames.lastIndex.coerceAtLeast(0)
                    index = if (first) last else index.coerceIn(0, last)
                    if (first) playing = loaded.frames.isNotEmpty()
                }
                .onFailure { if (first) error = it.message ?: "Radar is unavailable. Check your connection." }
        } finally {
            loading = false
        }
    }

    // A new sweep lands every ten minutes; pick it up while the map is open.
    LaunchedEffect(Unit) {
        while (true) {
            delay(5 * 60_000)
            attempt++
        }
    }

    val frames = radar?.frames.orEmpty()
    LaunchedEffect(playing, frames.size, attempt) {
        if (!playing || frames.isEmpty()) return@LaunchedEffect
        while (true) {
            delay(800)
            index = (index + 1) % frames.size
        }
    }
    val frame = frames.getOrNull(index)
    val radarHost = radar?.host.orEmpty()
    // Radar is drawn from the zoom 7 tile, viewport-clipped on Canvas so deep zoom never overflows Constraints.
    val radarZoom = zoom.coerceAtMost(RADAR_MAX_ZOOM)

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Row(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.97f))
                .padding(horizontal = Overlay.edgeH, vertical = Overlay.edgeV),
            horizontalArrangement = Arrangement.spacedBy(Overlay.gap),
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RADAR_SHAPE)
                    .background(Color(0xFF0D1218))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RADAR_SHAPE),
            ) {
                if (forecast.lat != 0.0 || forecast.lon != 0.0) {
                    MapTiles(
                        lat = forecast.lat,
                        lon = forecast.lon,
                        zoom = zoom,
                        tile = 300.dp,
                        fallback = if (satellite) { x, y -> streetTile(zoom, x, y) } else null,
                    ) { x, y ->
                        if (satellite) imageryTile(zoom, x, y) else streetTile(zoom, x, y)
                    }
                    // A light map is shaded down, so it still sits in the dark UI.
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = if (satellite) 0.12f else 0.16f))
                    )
                    if (frame != null) {
                        RadarTiles(
                            lat = forecast.lat,
                            lon = forecast.lon,
                            zoom = zoom,
                            radarZoom = radarZoom,
                            baseTile = 300.dp,
                            alpha = 0.85f,
                        ) { x, y -> frame.tileUrl(radarZoom, x, y, radarHost) }
                    }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        GlyphIcon(Glyph.MyLocation, 22.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f))
                    }
                } else {
                    Txt(
                        "Choose a location to centre the map.",
                        body(18.sp, MaterialTheme.colorScheme.muted),
                        Modifier.align(Alignment.Center),
                        maxLines = 1,
                    )
                }

                Row(
                    Modifier.fillMaxWidth().padding(Space.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Chip(forecast.place.uppercase().take(26), MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.width(Space.xs))
                    Chip(if (satellite) "SATELLITE" else "STREETS", MaterialTheme.colorScheme.secondary)
                    Spacer(Modifier.width(Space.xs))
                    Chip("ZOOM $zoom", MaterialTheme.colorScheme.muted)
                    Spacer(Modifier.weight(1f))
                    if (frame != null) {
                        Chip(
                            if (frame.nowcast) "FORECAST" else "OBSERVED",
                            if (frame.nowcast) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.muted,
                        )
                    }
                }

                Column(Modifier.align(Alignment.BottomStart).padding(Space.sm)) {
                    Txt(
                        "%.3f, %.3f".format(forecast.lat, forecast.lon),
                        cond(10.sp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f), 1.2.sp),
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(2.dp))
                    Txt(
                        "MAP (c) OPENSTREETMAP CONTRIBUTORS   IMAGERY (c) ESRI",
                        slab(7.sp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), 1.1.sp),
                        maxLines = 1,
                    )
                    Txt(
                        "WEATHER DATA BY RAINVIEWER.COM",
                        slab(7.sp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), 1.1.sp),
                        maxLines = 1,
                    )
                }
            }

            Column(Modifier.width(250.dp).fillMaxHeight()) {
                // The radar picture covers every kind of precipitation, so the
                // title does not name rain alone.
                Txt("PRECIP RADAR", display(28.sp, MaterialTheme.colorScheme.onSurface, 1.sp), maxLines = 1)
                Spacer(Modifier.height(2.dp))
                Txt(
                    forecast.region.uppercase().take(28),
                    slab(8.sp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), 1.2.sp),
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))

                when {
                    loading -> Txt("Loading radar...", cond(12.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
                    error != null -> {
                        Txt(error ?: "", body(14.sp, MaterialTheme.colorScheme.error), maxLines = 3)
                        Spacer(Modifier.height(Space.xs))
                        GhostButton("Try again", { attempt++ }, glyph = Glyph.Refresh)
                    }
                    else -> {
                        Txt(
                            frame?.let { frameTime(it.time, clock24) } ?: "--:--",
                            digits(40.sp, MaterialTheme.colorScheme.onSurface, 1.sp),
                            maxLines = 1,
                        )
                        Txt(
                            if (frame?.nowcast == true) "FORECAST" else "OBSERVED",
                            slab(8.sp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), 1.4.sp),
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(Space.xs))
                        FrameStrip(
                            frames = frames,
                            index = index,
                            onStep = { step ->
                                if (frames.isNotEmpty()) {
                                    playing = false
                                    index = (index + step).coerceIn(0, frames.lastIndex)
                                }
                            },
                            onTogglePlay = { if (frames.isNotEmpty()) playing = !playing },
                        )
                        Spacer(Modifier.height(Space.xxs))
                        Txt(
                            if (playing) "PLAYING  -  OK TO PAUSE" else "OK TO PLAY  -  LEFT/RIGHT TO STEP",
                            slab(7.sp, MaterialTheme.colorScheme.muted, 1.1.sp),
                            maxLines = 1,
                        )
                    }
                }

                Spacer(Modifier.weight(1f))
                GhostButton(
                    if (satellite) "street map" else "satellite",
                    { satellite = !satellite },
                    glyph = Glyph.Layers,
                )
                Spacer(Modifier.height(Space.xs))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    GhostButton("", { zoom = (zoom - 1).coerceAtLeast(MIN_ZOOM) }, glyph = Glyph.Minus)
                    GhostButton("", { zoom = (zoom + 1).coerceAtMost(MAX_ZOOM) }, glyph = Glyph.Plus)
                }
                Spacer(Modifier.height(Space.xs))
                Legend()
                Spacer(Modifier.height(Overlay.gap))
                BackButton(onClose)
            }
        }
    }
}

@Composable
private fun FrameStrip(
    frames: List<WeatherRepository.RadarFrame>,
    index: Int,
    onStep: (Int) -> Unit,
    onTogglePlay: () -> Unit,
) {
    Focusable(
        modifier = Modifier
            .fillMaxWidth()
            .height(Overlay.row)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> { onStep(-1); true }
                    Key.DirectionRight -> { onStep(1); true }
                    else -> false
                }
            },
        shape = RoundedCornerShape(Radii.md),
        onClick = onTogglePlay,
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.xxs),
        ) {
            frames.forEachIndexed { i, item ->
                val current = i == index
                Box(
                    Modifier
                        .weight(1f)
                        .height(if (current) 28.dp else 14.dp)
                        .background(
                            when {
                                current -> MaterialTheme.colorScheme.primary
                                item.nowcast -> MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
                                else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
                            },
                            RoundedCornerShape(2.dp),
                        )
                )
            }
        }
    }
}

@Composable
private fun Legend() {
    Column {
        Txt("PRECIP", slab(7.sp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), 1.2.sp), maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(Radii.xs))
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color(0xFF3B7DD8),
                            Color(0xFF3FBFA0),
                            Color(0xFFF2CE4B),
                            Color(0xFFE8573F),
                            Color(0xFFB03AA8),
                        )
                    )
                )
        )
        Spacer(Modifier.height(3.dp))
        Row {
            Txt("LIGHT", slab(6.sp, MaterialTheme.colorScheme.muted, 1.sp), Modifier.weight(1f), maxLines = 1)
            Txt("HEAVY", slab(6.sp, MaterialTheme.colorScheme.muted, 1.sp), maxLines = 1)
        }
    }
}

/**
 * Map tiles laid out around one latitude and longitude, in Web Mercator, the
 * same grid every map service uses.
 */
@Composable
private fun MapTiles(
    lat: Double,
    lon: Double,
    zoom: Int,
    tile: Dp,
    alpha: Float = 1f,
    fallback: ((Int, Int) -> String)? = null,
    url: (Int, Int) -> String,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val size = tile.value
        val grid = 1 shl zoom
        val originX = lonToTileX(lon, zoom) - maxWidth.value / (2f * size)
        val originY = latToTileY(lat, zoom) - maxHeight.value / (2f * size)
        val firstX = floor(originX).toInt()
        val lastX = floor(originX + maxWidth.value / size).toInt()
        val firstY = floor(originY).toInt()
        val lastY = floor(originY + maxHeight.value / size).toInt()
        for (iy in firstY..lastY) {
            if (iy !in 0 until grid) continue
            for (ix in firstX..lastX) {
                val wx = Math.floorMod(ix, grid)
                key(zoom, ix, iy) {
                    Tile(
                        url = url(wx, iy),
                        fallback = fallback?.invoke(wx, iy),
                        modifier = Modifier
                            .offset(x = ((ix - originX) * size).dp, y = ((iy - originY) * size).dp)
                            .size(tile)
                            .graphicsLayer { this.alpha = alpha },
                    )
                }
            }
        }
    }
}

/**
 * Viewport-clipped radar overlay drawn onto Canvas. Scaling zoom-7 tiles in
 * source/destination pixel math avoids giant layout boxes that overflow Compose
 * Constraints above zoom 12, and keeps unloaded/missing rain tiles transparent.
 */
@Composable
private fun RadarTiles(
    lat: Double,
    lon: Double,
    zoom: Int,
    radarZoom: Int,
    baseTile: Dp,
    alpha: Float,
    url: (Int, Int) -> String,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val viewW = with(density) { maxWidth.toPx() }.toDouble()
        val viewH = with(density) { maxHeight.toPx() }.toDouble()
        val tilePx = with(density) { baseTile.toPx() }.toDouble() * 2.0.pow(zoom - radarZoom)
        val grid = 1 shl radarZoom
        val originX = lonToTileX(lon, radarZoom) - viewW / (2.0 * tilePx)
        val originY = latToTileY(lat, radarZoom) - viewH / (2.0 * tilePx)
        val firstX = floor(originX).toInt()
        val lastX = floor(originX + viewW / tilePx).toInt()
        val firstY = floor(originY).toInt()
        val lastY = floor(originY + viewH / tilePx).toInt()

        val specs = buildList {
            for (iy in firstY..lastY) {
                if (iy !in 0 until grid) continue
                for (ix in firstX..lastX) {
                    val wx = Math.floorMod(ix, grid)
                    add(Triple(ix, iy, url(wx, iy)))
                }
            }
        }
        val bitmaps = remember { mutableStateMapOf<String, ImageBitmap>() }
        val urls = specs.map { it.third }
        LaunchedEffect(urls) {
            for (tileUrl in urls) {
                tileMemory.get(tileUrl)?.let { bitmaps[tileUrl] = it; continue }
                launch {
                    val loaded = loadTile(context, tileUrl)
                    if (loaded != null) bitmaps[tileUrl] = loaded
                }
            }
            if (bitmaps.size > 48) {
                val keep = urls.toSet()
                bitmaps.keys.retainAll(keep)
            }
        }

        Canvas(Modifier.fillMaxSize()) {
            for ((ix, iy, tileUrl) in specs) {
                val bmp = bitmaps[tileUrl] ?: tileMemory.get(tileUrl) ?: continue
                val left = (ix - originX) * tilePx
                val top = (iy - originY) * tilePx
                val right = left + tilePx
                val bottom = top + tilePx
                val dstL = left.coerceAtLeast(0.0)
                val dstT = top.coerceAtLeast(0.0)
                val dstR = right.coerceAtMost(viewW)
                val dstB = bottom.coerceAtMost(viewH)
                if (dstR <= dstL || dstB <= dstT) continue
                val srcL = ((dstL - left) / tilePx * bmp.width).toInt().coerceIn(0, bmp.width - 1)
                val srcT = ((dstT - top) / tilePx * bmp.height).toInt().coerceIn(0, bmp.height - 1)
                val srcR = ceil((dstR - left) / tilePx * bmp.width).toInt().coerceIn(srcL + 1, bmp.width)
                val srcB = ceil((dstB - top) / tilePx * bmp.height).toInt().coerceIn(srcT + 1, bmp.height)
                drawImage(
                    image = bmp,
                    srcOffset = IntOffset(srcL, srcT),
                    srcSize = IntSize(srcR - srcL, srcB - srcT),
                    dstOffset = IntOffset(dstL.roundToInt(), dstT.roundToInt()),
                    dstSize = IntSize((dstR - dstL).roundToInt().coerceAtLeast(1), (dstB - dstT).roundToInt().coerceAtLeast(1)),
                    alpha = alpha,
                )
            }
        }
    }
}

private val tileMemory = object : android.util.LruCache<String, ImageBitmap>(24 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int =
        (value.width * value.height * 4 / 1024).coerceAtLeast(1)
}

private const val MAX_DISK_TILES = 160

/**
 * One map tile. Tiles are cached in memory and on disk, because the map
 * services ask clients to cache and because zooming back must be instant.
 */
@Composable
private fun Tile(url: String, fallback: String?, modifier: Modifier) {
    val context = LocalContext.current
    var bitmap by remember(url, fallback) { mutableStateOf(tileMemory.get(url)) }
    LaunchedEffect(url, fallback) {
        if (bitmap == null) {
            bitmap = loadTile(context, url) ?: fallback?.let { loadTile(context, it) }
        }
    }
    val current = bitmap
    if (current != null) {
        Image(
            bitmap = current,
            contentDescription = null,
            modifier = modifier,
            contentScale = ContentScale.Crop,
        )
    } else {
        Box(modifier.background(Color(0xFF10161C)))
    }
}

private fun tileFileName(url: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
    return digest.take(12).joinToString("") { "%02x".format(it) } + ".tile"
}

private val diskPruneLock = Any()

private fun pruneDiskTiles(dir: File) {
    synchronized(diskPruneLock) {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".tile") } ?: return
        if (files.size <= MAX_DISK_TILES) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_DISK_TILES)
            .forEach { runCatching { it.delete() } }
    }
}

private suspend fun loadTile(context: android.content.Context, url: String): ImageBitmap? =
    withContext(Dispatchers.IO) {
        tileMemory.get(url)?.let { return@withContext it }
        val dir = File(context.cacheDir, "map-tiles")
        val file = File(dir, tileFileName(url))
        val fromDisk = file.exists() && file.length() > 0L
        val bytes = (if (fromDisk) runCatching { file.readBytes() }.getOrNull() else null)
            ?: attempt {
                Net.bytes(url, mapOf("User-Agent" to TILE_UA), timeoutMs = 12_000).also { data ->
                    runCatching {
                        dir.mkdirs()
                        val tmp = File(dir, file.name + ".tmp")
                        tmp.writeBytes(data)
                        if (!tmp.renameTo(file)) {
                            file.delete()
                            tmp.renameTo(file)
                        }
                        pruneDiskTiles(dir)
                    }
                }
            }.getOrNull()
            ?: return@withContext null

        val decoded = runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }.getOrNull()
        if (decoded == null) {
            if (fromDisk) runCatching { file.delete() }
            return@withContext null
        }
        tileMemory.put(url, decoded)
        decoded
    }

/** OpenStreetMap: no key, every street, every zoom level. */
private fun streetTile(zoom: Int, x: Int, y: Int): String =
    "https://tile.openstreetmap.org/$zoom/$x/$y.png"

/** Esri satellite imagery: also keyless. */
private fun imageryTile(zoom: Int, x: Int, y: Int): String =
    "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/$zoom/$y/$x"

private fun lonToTileX(lon: Double, zoom: Int): Double {
    val scale = (1 shl zoom).toDouble()
    return (lon + 180.0) / 360.0 * scale
}

private fun latToTileY(lat: Double, zoom: Int): Double {
    val scale = (1 shl zoom).toDouble()
    val clamped = lat.coerceIn(-85.0, 85.0)
    val rad = Math.toRadians(clamped)
    return (1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) / 2.0 * scale
}

private val RADAR_TIME_24 = java.time.format.DateTimeFormatter.ofPattern("HH:mm", Locale.US)
private val RADAR_TIME_12 = java.time.format.DateTimeFormatter.ofPattern("h:mm a", Locale.US)

private fun frameTime(epoch: Long, clock24: Boolean = true): String =
    java.time.Instant.ofEpochSecond(epoch)
        .atZone(java.time.ZoneId.systemDefault())
        .format(if (clock24) RADAR_TIME_24 else RADAR_TIME_12)
