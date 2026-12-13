package com.aussie.tv.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aussie.tv.DebugSeed
import com.aussie.tv.R
import com.aussie.tv.data.AppState
import com.aussie.tv.data.DayForecast
import com.aussie.tv.data.Forecast
import com.aussie.tv.data.HourForecast
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.SearchText
import com.aussie.tv.data.SettingsStore
import com.aussie.tv.data.WeatherRepository
import com.aussie.tv.data.clockText
import com.aussie.tv.data.precipitationText
import com.aussie.tv.data.weatherKind
import com.aussie.tv.data.weatherText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalTime

private val CARD = RoundedCornerShape(Radii.xl)

/**
 * Sky palette for the headline panel. It borrows the live theme accent, so the
 * weather screen still belongs to the season or holiday art behind it.
 */
private data class Sky(val glow: Color, val top: Color, val bottom: Color)

@Composable
private fun skyFor(code: Int, isDay: Boolean): Sky {
    val rain = code in 51..67 || code in 80..82
    val snow = code == 71 || code == 73 || code == 75 || code == 77 || code == 85 || code == 86
    val storm = code in 95..99
    val cloud = code == 3 || code == 45 || code == 48
    return when {
        // Wet and overnight skies stay cool and neutral: a themed accent would
        // turn them olive and stop reading as sky.
        storm -> Sky(Color(0xFFBCA8FF), Color(0xFF2C2244), Color(0xFF0D0A16))
        // Snow keeps a pale, grey-blue sky of its own, so a cold day never reads
        // as a rain day. One screen covers every type; only the sky changes.
        snow -> Sky(Color(0xFFE6F1FB), Color(0xFF243343), Color(0xFF0F1720))
        rain -> Sky(Color(0xFFA9D8E8), Color(0xFF17313C), Color(0xFF0A1418))
        !isDay -> Sky(Color(0xFFCFD8F0), Color(0xFF141A2A), Color(0xFF080A12))
        cloud -> Sky(MaterialTheme.colorScheme.primary, lerp(MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.primary, 0.22f), MaterialTheme.colorScheme.background)
        else -> Sky(MaterialTheme.colorScheme.primary, lerp(MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.primary, 0.42f), MaterialTheme.colorScheme.background)
    }
}

/**
 * Two columns, the way a TV weather service reads: the conditions and the sun
 * on the left, the hours and the week on the right. Each column is one card
 * stack, so the eye never crosses more than one seam per answer.
 */
@Composable
fun WeatherScreen(
    state: AppState,
    prefs: Prefs,
    store: SettingsStore,
    modifier: Modifier = Modifier,
    pane: AppsPane = AppsPane.Weather,
    focusTick: Int = 0,
    onPane: (AppsPane) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var searchOpen by remember { mutableStateOf(false) }
    var radarOpen by remember { mutableStateOf(false) }
    // Radar pressed before the forecast arrives must not open by itself later (H57).
    LaunchedEffect(state.weather == null) {
        if (state.weather == null) radarOpen = false
    }

    // The hour labels follow the 12/24 dial straight from each hour's own time,
    // so the strip is relabelled at once, with no new forecast (M47).
    val forecast = state.weather
    // The switch's chip: Radar points its own Left at it, so the D-pad can
    // always get back to the APPS | WEATHER pair from the header.
    val paneFocus = remember { FocusRequester() }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().heightIn(min = TabBarHeight), verticalAlignment = Alignment.CenterVertically) {
            PaneSwitch(pane, focusTick, paneFocus, onPane)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Txt("WEATHER", display(21.sp, MaterialTheme.colorScheme.onSurface, 0.5.sp), maxLines = 1)
                Txt(
                    forecast?.let { "${it.place} - ${it.region}".uppercase() }
                        ?: "FORECAST AND LOCAL CONDITIONS",
                    slab(10.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.5.sp),
                    maxLines = 1,
                )
            }
            if (forecast != null) {
                GhostButton(
                    "Radar",
                    { radarOpen = true },
                    Modifier.focusProperties { left = paneFocus },
                    glyph = Glyph.Live,
                )
                Spacer(Modifier.width(6.dp))
            }
            GhostButton(
                if (prefs.hasPlace) "Change location" else "Not my city?",
                { searchOpen = true },
                if (forecast == null) Modifier.focusProperties { left = paneFocus } else Modifier,
                glyph = Glyph.Weather,
            )
        }
        Spacer(Modifier.height(6.dp))

        when {
            forecast == null && state.weatherLoading -> WeatherSkeleton()
            forecast == null -> EmptyPanel(
                title = "Forecast Unavailable",
                message = state.weatherError ?: "The forecast is currently unavailable. Please check your connection and try again.",
                action = "Try again",
                onAction = { scope.launch { state.loadWeather(prefs, force = true) } },
            )
            else -> {
                val sky = skyFor(forecast.code, forecast.isDay)
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HeroCard(forecast, sky, prefs.clock24, Modifier.weight(0.40f).fillMaxHeight())
                    Column(
                        Modifier.weight(0.60f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val hasHours = forecast.hours.isNotEmpty()
                        if (hasHours) {
                            HourCard(forecast, prefs.clock24, Modifier.weight(0.44f).fillMaxWidth())
                        }
                        WeekCard(
                            forecast,
                            Modifier.weight(if (hasHours) 0.56f else 1f).fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }

    if (radarOpen) {
        state.weather?.let { current -> RadarOverlay(current, clock24 = prefs.clock24) { radarOpen = false } }
    }

    if (searchOpen) {
        // The new city is saved here; the place change loads the forecast once.
        // Loading it here as well asked for the same forecast twice.
        PlaceSearchDialog(store) { searchOpen = false }
    }
}

/** The one panel that answers "what is it like out" before any detail. */
@Composable
private fun HeroCard(forecast: Forecast, sky: Sky, clock24: Boolean, modifier: Modifier) {
    Box(
        modifier
            .clip(CARD)
            .background(Brush.verticalGradient(listOf(sky.top, sky.bottom)))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CARD),
    ) {
        SkyArt(forecast.code, forecast.isDay)
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 15.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Txt(
                        forecast.place.uppercase(),
                        display(24.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp),
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(2.dp))
                    Txt(
                        forecast.region.uppercase().take(34),
                        slab(10.sp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f), 1.3.sp),
                        maxLines = 1,
                    )
                }
                WeatherGlyph(forecast.code, 44.dp, sky.glow.copy(alpha = 0.92f))
            }
            Spacer(Modifier.height(6.dp))
            // The number is the answer: one big figure, its degree in the sky's
            // own colour, and the condition on the next line.
            Row(verticalAlignment = Alignment.Top) {
                Txt("${forecast.temp}", display(74.sp, MaterialTheme.colorScheme.onSurface, 0.sp), maxLines = 1)
                Txt(
                    "C",
                    display(26.sp, sky.glow, 0.sp),
                    Modifier.padding(top = 6.dp),
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(
                    weatherText(forecast.code).uppercase(),
                    slab(12.sp, sky.glow, 2.sp),
                    Modifier.weight(1f, fill = false),
                    maxLines = 1,
                )
                Spacer(Modifier.width(8.dp))
                // The chance is for the hour ahead, so the word comes from that
                // hour's code: snow here is snow, not rain.
                if (forecast.precip > 0) {
                    val word = precipWord(forecast.hours.firstOrNull()?.code ?: forecast.code)
                    Chip("${forecast.precip}% $word", MaterialTheme.colorScheme.secondary)
                }
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Stat("FEELS LIKE", "${forecast.feels} C")
                Stat("WIND", "${forecast.wind} KM/H")
                Stat("HUMIDITY", "${forecast.humidity}%")
            }
            Spacer(Modifier.height(10.dp))
            SunTrack(
                forecast.sunrise, forecast.sunset, forecast.localTime,
                forecast.isDay, sky.glow, clock24,
            )
        }
    }
}

/**
 * The sky photograph for a WMO code, cut by scripts/PhotoArt.java. Null only for
 * a code outside the documented set, which keeps the panel's plain gradient.
 */
private fun skyArt(code: Int, isDay: Boolean): Int? = when {
    code in 95..99 -> R.drawable.sky_storm
    code in 71..77 || code == 85 || code == 86 -> R.drawable.sky_snow
    code in 51..67 || code in 80..82 -> R.drawable.sky_rain
    !isDay -> R.drawable.sky_night
    code == 3 || code == 45 || code == 48 -> R.drawable.sky_cloud
    code in 0..2 -> R.drawable.sky_clear
    else -> null
}

/**
 * A real sky behind the numbers, shaded so the type reads. When no photograph
 * matches the code, the panel's own gradient shows through as the spare.
 */
@Composable
private fun SkyArt(code: Int, isDay: Boolean) {
    val art = skyArt(code, isDay) ?: return
    Box(Modifier.fillMaxSize()) {
        Image(
            painter = painterResource(art),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to MaterialTheme.colorScheme.background.copy(alpha = 0.42f),
                    0.45f to MaterialTheme.colorScheme.background.copy(alpha = 0.28f),
                    1f to MaterialTheme.colorScheme.background.copy(alpha = 0.78f),
                ),
            ),
        )
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column {
        Txt(label, slab(10.sp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), 1.2.sp), maxLines = 1)
        Spacer(Modifier.height(3.dp))
        Txt(value, cond(14.sp, MaterialTheme.colorScheme.onSurface, 0.8.sp), maxLines = 1)
    }
}

/** Sunrise to sunset as a dashed arc, with a dot for the current sun position. */
@Composable
private fun SunTrack(
    sunrise: String,
    sunset: String,
    nowLocal: String,
    isDay: Boolean,
    tint: Color,
    use24: Boolean,
) {
    val progress = sunProgress(sunrise, sunset, nowLocal)
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt("SUN", slab(10.sp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), 1.2.sp), maxLines = 1)
            Spacer(Modifier.weight(1f))
            Txt(
                if (isDay) "DAYLIGHT" else "AFTER DARK",
                slab(10.sp, tint.copy(alpha = 0.9f), 1.2.sp),
                maxLines = 1,
            )
        }
        Box(Modifier.fillMaxWidth().height(24.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val left = Offset(3.dp.toPx(), h - 2.dp.toPx())
                val control = Offset(w / 2f, -h * 0.62f)
                val right = Offset(w - 3.dp.toPx(), h - 2.dp.toPx())
                val arc = Path().apply {
                    moveTo(left.x, left.y)
                    quadraticTo(control.x, control.y, right.x, right.y)
                }
                drawPath(
                    arc,
                    tint.copy(alpha = 0.35f),
                    style = Stroke(
                        width = 1.2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f)),
                    ),
                )
                val t = progress
                val u = 1f - t
                val x = u * u * left.x + 2f * u * t * control.x + t * t * right.x
                val y = u * u * left.y + 2f * u * t * control.y + t * t * right.y
                drawCircle(tint.copy(alpha = 0.25f), radius = 6.dp.toPx(), center = Offset(x, y))
                drawCircle(tint, radius = 2.8.dp.toPx(), center = Offset(x, y))
            }
        }
        Row {
            Txt("RISE ${clockText(sunrise, use24)}", cond(11.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.sp), Modifier.weight(1f), maxLines = 1)
            Txt("SET ${clockText(sunset, use24)}", cond(11.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.sp), maxLines = 1)
        }
    }
}

/**
 * 0 at sunrise, 1 at sunset. Night parks the dot at the nearest end. The now
 * time is the place's own clock, because sunrise and sunset are too.
 */
private fun sunProgress(sunrise: String, sunset: String, nowLocal: String): Float {
    val rise = runCatching { LocalTime.parse(sunrise) }.getOrNull() ?: return 0.5f
    val set = runCatching { LocalTime.parse(sunset) }.getOrNull() ?: return 0.5f
    val now = runCatching { LocalTime.parse(nowLocal) }.getOrNull() ?: LocalTime.now()
    val span = java.time.Duration.between(rise, set).seconds.toFloat()
    if (span <= 0f) return 0.5f
    return (java.time.Duration.between(rise, now).seconds / span).coerceIn(0f, 1f)
}

/**
 * The word on a chance chip. A code with no precipitation of its own falls back
 * to rain, because the chip only appears on a chance above zero.
 */
private fun precipWord(code: Int): String = weatherKind(code).ifBlank { "RAIN" }

/** The sky colour of one hour's precipitation: snow reads pale, rain reads teal. */
@Composable
private fun precipTint(code: Int): Color =
    if (weatherKind(code) == "SNOW") Color(0xFFE3F2FF) else MaterialTheme.colorScheme.secondary

/**
 * The next twelve hours as one line: the hours across the top, the temperature
 * curve, then each hour's mark and figure, then its chance of precipitation.
 * A curve answers "is it warming or cooling" before the numbers are read.
 */
@Composable
private fun HourCard(forecast: Forecast, clock24: Boolean, modifier: Modifier) {
    val hours: List<HourForecast> = forecast.hours
    val peak = hours.maxOfOrNull { it.precip } ?: 0
    Column(
        modifier
            .clip(CARD)
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.42f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CARD)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt("NEXT 12 HOURS", slab(11.sp, MaterialTheme.colorScheme.onSurface, 2.6.sp), maxLines = 1)
            Spacer(Modifier.weight(1f))
            if (peak > 0) {
                // Name what falls in the likeliest hour, snow included.
                val word = precipWord(hours.maxByOrNull { it.precip }?.code ?: forecast.code)
                Chip("$word $peak%", MaterialTheme.colorScheme.secondary)
            }
        }
        Spacer(Modifier.height(3.dp))
        Row(Modifier.fillMaxWidth()) {
            hours.forEachIndexed { index, hour ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    // Relabelled from the hour's own time, so a new dial applies at once (M47).
                    Txt(
                        if (hour.time.isBlank()) hour.label else WeatherRepository.hourLabel(hour.time, index == 0, clock24),
                        cond(10.sp, if (index == 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.muted, 1.sp),
                        maxLines = 1,
                    )
                }
            }
        }
        // The curve takes whatever the card has left, so a short card still
        // shows the trend without pushing the marks off the band.
        TempCurve(hours, MaterialTheme.colorScheme.primary, Modifier.fillMaxWidth().weight(1f).padding(vertical = 2.dp))
        Row(Modifier.fillMaxWidth()) {
            hours.forEachIndexed { index, hour ->
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WeatherGlyph(hour.code, 13.dp, if (index == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(3.dp))
                    Txt("${hour.temp} C", cond(14.sp, MaterialTheme.colorScheme.onSurface, 0.5.sp), maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(3.dp))
        Row(Modifier.fillMaxWidth()) {
            hours.forEach { hour -> PrecipBar(hour, Modifier.weight(1f)) }
        }
    }
}

/** A smooth line through the twelve temperatures, filled down to the baseline. */
@Composable
private fun TempCurve(hours: List<HourForecast>, tint: Color, modifier: Modifier = Modifier) {
    if (hours.size < 2) return
    val lo = hours.minOf { it.temp }
    val hi = hours.maxOf { it.temp }
    Canvas(modifier) {
        val n = hours.size
        val pad = 4.dp.toPx()
        val band = size.height - pad * 2
        val span = (hi - lo).coerceAtLeast(1).toFloat()
        fun x(i: Int): Float = (i + 0.5f) / n * size.width
        fun y(temp: Int): Float =
            if (hi == lo) size.height / 2f else pad + band - ((temp - lo) / span) * band
        val points = hours.mapIndexed { index, hour -> Offset(x(index), y(hour.temp)) }
        val line = Path().apply {
            moveTo(points.first().x, points.first().y)
            for (index in 0 until points.lastIndex) {
                val a = points[index]
                val b = points[index + 1]
                val mid = (a.x + b.x) / 2f
                cubicTo(mid, a.y, mid, b.y, b.x, b.y)
            }
        }
        val fill = Path().apply {
            addPath(line)
            lineTo(points.last().x, size.height)
            lineTo(points.first().x, size.height)
            close()
        }
        drawPath(
            fill,
            Brush.verticalGradient(listOf(tint.copy(alpha = 0.22f), Color.Transparent)),
        )
        drawPath(
            line,
            tint.copy(alpha = 0.9f),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
        )
        points.forEach { drawCircle(tint, radius = 2.dp.toPx(), center = it) }
    }
}

/** One hour's chance of precipitation: a bar as tall as the chance is high. */
@Composable
private fun PrecipBar(hour: HourForecast, modifier: Modifier) {
    Box(modifier.height(8.dp), contentAlignment = Alignment.BottomCenter) {
        if (hour.precip > 0) {
            Box(
                Modifier
                    .width(18.dp)
                    .height((2 + hour.precip / 9).dp.coerceAtMost(8.dp))
                    .background(precipTint(hour.code).copy(alpha = 0.85f), RoundedCornerShape(2.dp)),
            )
        }
    }
}

/** Seven days on one scale, so a warm day looks warmer than the day beside it. */
@Composable
private fun WeekCard(forecast: Forecast, modifier: Modifier) {
    val days = forecast.days
    val low = days.minOfOrNull { it.min } ?: 0
    val high = days.maxOfOrNull { it.max } ?: 1
    Column(
        modifier
            .clip(CARD)
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.36f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CARD)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt("7-DAY OUTLOOK", slab(11.sp, MaterialTheme.colorScheme.onSurface, 2.6.sp), maxLines = 1)
            Spacer(Modifier.weight(1f))
            Txt("$low C TO $high C", slab(11.sp, MaterialTheme.colorScheme.muted, 1.4.sp), maxLines = 1)
        }
        Spacer(Modifier.height(1.dp))
        Column(Modifier.fillMaxSize()) {
            days.forEachIndexed { index, day ->
                DayRow(
                    day = day,
                    isToday = index == 0,
                    last = index == days.lastIndex,
                    low = low,
                    high = high,
                    currentTemp = forecast.temp,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun DayRow(
    day: DayForecast,
    isToday: Boolean,
    last: Boolean,
    low: Int,
    high: Int,
    currentTemp: Int,
    modifier: Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // Today is marked by a rule, so the eye finds it without reading.
            Box(
                Modifier
                    .width(3.dp)
                    .height(14.dp)
                    .background(if (isToday) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(2.dp)),
            )
            Spacer(Modifier.width(7.dp))
            Txt(
                day.label,
                cond(12.sp, if (isToday) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant, 1.2.sp),
                Modifier.width(50.dp),
                maxLines = 1,
            )
            WeatherGlyph(day.code, 15.dp, if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Txt(
                "${day.min} C",
                cond(12.sp, MaterialTheme.colorScheme.muted, 0.5.sp),
                Modifier.width(30.dp),
                maxLines = 1,
                align = TextAlign.End,
            )
            Box(Modifier.weight(1f).height(10.dp).padding(horizontal = 8.dp)) {
                RangeBar(day.min, day.max, low, high, if (isToday) currentTemp else null)
            }
            Txt(
                precipitationText(day.snow, day.precip),
                cond(11.sp, if (day.snow >= 0.05) Color(0xFFE3F2FF) else MaterialTheme.colorScheme.secondary, 0.4.sp),
                Modifier.width(56.dp),
                maxLines = 1,
                align = TextAlign.End,
            )
            Txt(
                "${day.max} C",
                cond(13.sp, MaterialTheme.colorScheme.onSurface, 0.5.sp),
                Modifier.width(34.dp),
                maxLines = 1,
                align = TextAlign.End,
            )
        }
        if (!last) Hairline(Modifier.padding(start = 10.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    }
}

@Composable
private fun RangeBar(min: Int, max: Int, low: Int, high: Int, marker: Int?) {
    // Read once here: a Canvas body is a DrawScope, not a composable, and the
    // extended roles below are composable getters.
    val scheme = MaterialTheme.colorScheme
    val accentStrong = scheme.accentStrong
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val span = (high - low).coerceAtLeast(1).toFloat()
        fun x(value: Int): Float = ((value - low) / span).coerceIn(0f, 1f) * w
        drawRoundRect(
            color = scheme.onSurface.copy(alpha = 0.10f),
            topLeft = Offset(0f, h * 0.3f),
            size = Size(w, h * 0.4f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(h * 0.2f),
        )
        val start = x(min)
        val end = x(max).coerceAtLeast(start + 2.dp.toPx())
        drawRoundRect(
            brush = Brush.horizontalGradient(
                listOf(scheme.secondary.copy(alpha = 0.85f), scheme.primary, accentStrong),
                startX = start,
                endX = end,
            ),
            topLeft = Offset(start, h * 0.3f),
            size = Size(end - start, h * 0.4f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(h * 0.2f),
        )
        if (marker != null) {
            drawCircle(
                scheme.onSurface,
                radius = 2.2.dp.toPx(),
                center = Offset(x(marker), h * 0.5f),
            )
        }
    }
}

@Composable
fun WeatherGlyph(
    code: Int,
    size: Dp = 32.dp,
    tint: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier,
) {
    Image(
        painter = painterResource(weatherIcon(code)),
        contentDescription = null,
        modifier = modifier.size(size),
        colorFilter = ColorFilter.tint(tint),
    )
}

/** WMO weather code to a Material Symbols weather icon (res/drawable/ic_wx_*.xml). */
@DrawableRes
private fun weatherIcon(code: Int): Int = when (code) {
    0 -> R.drawable.ic_wx_clear
    1, 2 -> R.drawable.ic_wx_fair
    3 -> R.drawable.ic_wx_cloud
    45, 48 -> R.drawable.ic_wx_fog
    in 51..57 -> R.drawable.ic_wx_drizzle
    in 61..67, in 80..82 -> R.drawable.ic_wx_rain
    in 71..77, 85, 86 -> R.drawable.ic_wx_snow
    in 95..99 -> R.drawable.ic_wx_storm
    else -> R.drawable.ic_wx_fair
}

/** The same shape as the loaded screen, so the swap does not jump. */
@Composable
private fun WeatherSkeleton() {
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier.weight(0.40f).fillMaxHeight()
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.30f), CARD)
        )
        Column(Modifier.weight(0.60f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.weight(0.44f).fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.26f), CARD)
            )
            Box(
                Modifier.weight(0.56f).fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.22f), CARD)
            )
        }
    }
}

private val CITY_PREFIX_RE = Regex("""(?i)^\s*(find|search|weather in|place)\s+""")

private fun cityQuery(raw: String): String {
    val phrase = SearchText.searchPhrase(raw)
    return phrase.replace(CITY_PREFIX_RE, "")
        .trim()
        .ifBlank { phrase }
}

@Composable
internal fun PlaceSearchDialog(store: SettingsStore, onDismiss: () -> Unit) {
    val placeField = rememberTextFieldState()
    var results by remember { mutableStateOf<List<WeatherRepository.Place>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var focused by remember { mutableStateOf(false) }
    var searchToken by remember { mutableStateOf(0) }
    var searchJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val fieldFocus = remember { FocusRequester() }
    val downFocus = remember { FocusRequester() }

    // The field opens ready to type, and the keyboard comes up this once: not
    // again every time focus walks back to it from a button (H57).
    LaunchedEffect(Unit) {
        delay(120)
        runCatching { fieldFocus.requestFocus() }
        keyboard?.show()
    }

    fun runSearch() {
        // A new search supersedes the one in flight: its late results, and its
        // "finished" flag, can never land over the new one (H57).
        val token = ++searchToken
        searchJob?.cancel()
        searchJob = scope.launch {
            loading = true
            note = null
            try {
                com.aussie.tv.data.attempt {
                    if (DebugSeed.weatherFailure) error("Location search is unavailable. Check your connection and try again.")
                    WeatherRepository.search(cityQuery(placeField.text.toString()))
                }
                    .onSuccess {
                        if (token == searchToken) {
                            results = it
                            if (it.isEmpty()) note = "No places match that name."
                        }
                    }
                    .onFailure { if (token == searchToken) note = it.message ?: "Location search failed." }
            } finally {
                if (token == searchToken) loading = false
            }
        }
    }

    DialogFrame(onDismiss = onDismiss, width = 720.dp) {
        Txt("CHANGE LOCATION", display(24.sp), maxLines = 1)
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .width(400.dp)
                    .height(46.dp)
                    .border(1.dp, if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(Radii.sm))
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.42f), RoundedCornerShape(Radii.sm))
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (placeField.text.isEmpty()) Txt("City name", body(13.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                BasicTextField(
                    state = placeField,
                    // DOWN leaves the field for Search: the field must not trap the remote (H57).
                    modifier = Modifier.fillMaxWidth()
                        .focusRequester(fieldFocus)
                        .leaveFieldOnDown(downFocus)
                        .onFocusChanged { focused = it.isFocused },
                    textStyle = body(14.sp, MaterialTheme.colorScheme.onSurface),
                    lineLimits = TextFieldLineLimits.SingleLine,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    onKeyboardAction = { runSearch() },
                )
            }
            Spacer(Modifier.width(12.dp))
            PrimaryButton("Search", { runSearch() }, modifier = Modifier.focusRequester(downFocus), glyph = Glyph.Search)
        }
        Spacer(Modifier.height(14.dp))
        when {
            loading -> Txt("Searching...", cond(12.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
            note != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(note ?: "", body(13.sp, MaterialTheme.colorScheme.error), Modifier.weight(1f), maxLines = 2)
                Spacer(Modifier.width(12.dp))
                GhostButton("Try again", { runSearch() }, glyph = Glyph.Refresh)
            }
            results.isEmpty() -> Txt("Enter a city name, then select Search.", body(13.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 1)
            else -> Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                results.take(6).forEach { place ->
                    Focusable(
                        modifier = Modifier.fillMaxWidth().height(58.dp),
                        shape = RoundedCornerShape(Radii.sm),
                        onClick = {
                            store.update {
                                it.copy(
                                    placeName = place.name,
                                    latitude = place.latitude,
                                    longitude = place.longitude,
                                )
                            }
                            onDismiss()
                        },
                    ) {
                        Row(
                            Modifier.fillMaxSize().padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GlyphIcon(Glyph.Weather, 18.dp, MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Txt(place.name, cond(15.sp, MaterialTheme.colorScheme.onSurface, 1.sp), maxLines = 1)
                                Txt(place.region, slab(10.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.2.sp), maxLines = 1)
                            }
                            Txt(
                                String.format(java.util.Locale.US, "%.2f, %.2f", place.latitude, place.longitude),
                                cond(10.sp, MaterialTheme.colorScheme.muted, 1.sp),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        GhostButton("Cancel", onDismiss, glyph = Glyph.Close)
    }
}
