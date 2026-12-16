package com.aussie.tv.data

data class Channel(
    val id: String,
    val name: String,
    val url: String,
    val logo: String?,
    val group: String,
    val headers: Map<String, String> = emptyMap(),
    val kind: Kind = Kind.LIVE,
    val epgId: String? = null,
    /**
     * Other guide keys the playlist gave: a second id attribute (`channel-id`,
     * `tvg-epgid`) and `tvg-name`, which Kodi matches against the XMLTV
     * display-name before trying the channel's own name. Tried after [epgId].
     */
    val epgAliases: List<String> = emptyList(),
    /** Other copies of this channel, normally at a lower quality. */
    val variants: List<Channel> = emptyList(),
    /** Quality read from the raw playlist name: 8K=7, 4K=6, FHD=5, HD=4, SD=3, unknown=1. */
    val quality: Int = 0,
    /** English market read from the raw name or group: us, uk, ca, au, nz, ie. Null when unknown. */
    val market: String? = null,
    /** Panel rating out of 10, when the provider sends one. */
    val rating: String? = null,
    /** Unix seconds the provider added this title; 0 when unknown. */
    val added: Long = 0L,
    /** Days of catch-up the panel keeps for this channel; 0 when none. */
    val archiveDays: Int = 0,
    /**
     * Catch-up URL with `{start}` (server local `yyyy-MM-dd:HH-mm`) and
     * `{minutes}` placeholders. Null when the channel has no archive.
     */
    val catchupTemplate: String? = null,
    /** Time zone the panel reads `{start}` in. Null means the device zone. */
    val catchupZone: String? = null,
    /**
     * How far the provider's clock runs ahead of UTC for catch-up, in seconds
     * (`catchup-correction`). 0 when the playlist does not say.
     */
    val catchupCorrectionSec: Long = 0L,
) {
    enum class Kind { LIVE, MOVIE }
}

/**
 * The channel under the guide's own name. Panels print provider junk in front
 * of the real name ("VIP OLYMPICS"), and the guide is the better source.
 */
fun Channel.titled(name: String?): Channel =
    if (name.isNullOrBlank() || name == this.name) this else copy(name = name)

/** True when [program] can be replayed from the panel's archive. */
fun Channel.canReplay(program: Program, now: Long = System.currentTimeMillis()): Boolean =
    catchupTemplate != null && archiveDays > 0 &&
        program.start < now &&
        program.start >= now - archiveDays * 86_400_000L

/** Play [program] from its start out of the panel's archive, or null when it cannot be. */
fun Channel.catchupRequest(program: Program, now: Long = System.currentTimeMillis()): PlayRequest? {
    if (!canReplay(program, now)) return null
    // A little slack either side: guide times and archive cuts rarely agree to the minute.
    val minutes = ((program.stop - program.start) / 60_000L + 10).coerceAtLeast(10)
    val url = archiveUrl(program.start - 2 * 60_000L - ARCHIVE_LEAD_MS, minutes + 1) ?: return null
    return PlayRequest(
        title = program.title,
        subtitle = "CATCH-UP - $name",
        url = hlsOf(url),
        alternates = listOf(url),
        isLive = false,
        headers = headers,
        mediaKey = "catchup:$id:${program.start}",
        timeshiftOf = id,
        startPositionMs = ARCHIVE_LEAD_MS + 500L,
    )
}

/** True when live playback of this channel can be paused and resumed from the archive. */
val Channel.canTimeshift: Boolean get() = catchupTemplate != null && archiveDays > 0

/**
 * Live TV resumed from [fromMs] out of the archive: the pause button on a
 * channel that keeps catch-up. It runs on past the present; when the
 * recording runs out the player hands back to live.
 */
fun Channel.timeshiftRequest(fromMs: Long, now: Long = System.currentTimeMillis()): PlayRequest? {
    if (!canTimeshift || fromMs < now - archiveDays * 86_400_000L) return null
    val behind = ((now - fromMs) / 60_000L).coerceAtLeast(0)
    val url = archiveUrl(fromMs - ARCHIVE_LEAD_MS, behind + 181) ?: return null
    return PlayRequest(
        title = name,
        subtitle = "TIMESHIFT - $group",
        url = hlsOf(url),
        alternates = listOf(url),
        isLive = false,
        headers = headers,
        mediaKey = "timeshift:$id:$fromMs",
        timeshiftOf = id,
        startPositionMs = ARCHIVE_LEAD_MS + 500L,
    )
}

/**
 * The panel answers 502 for the first segment of an archive window, so every
 * window opens a minute early and playback starts past that lead-in.
 */
const val ARCHIVE_LEAD_MS = 60_000L

/**
 * The HLS form of an Xtream archive link. The panel serves the same window as
 * a VOD playlist of one-minute segments: exact length, fast seeking, and past
 * the present it lists only what is recorded. The `.ts` form stays as backup.
 */
internal fun hlsOf(tsUrl: String): String =
    if (tsUrl.endsWith(".ts")) tsUrl.removeSuffix(".ts") + ".m3u8" else tsUrl

/**
 * The archive URL for [startMs] (floored to the minute) running [minutes].
 *
 * The template comes from the panel (Xtream: `{start}` and `{minutes}`) or from
 * the playlist's `catchup-source` and Kodi's standard placeholders. The
 * provider's clock correction, when the playlist gives one, moves the start.
 */
private fun Channel.archiveUrl(startMs: Long, minutes: Long): String? {
    val template = catchupTemplate ?: return null
    val start = startMs + catchupCorrectionSec * 1000L
    val format = java.text.SimpleDateFormat("yyyy-MM-dd:HH-mm", java.util.Locale.US).apply {
        timeZone = catchupZone?.let { IptvRepository.panelZone(it) } ?: java.util.TimeZone.getDefault()
    }
    return expandCatchup(template, url, start / 1000L, (start + minutes * 60_000L) / 1000L, catchupCorrectionSec)
        .replace("{start}", format.format(java.util.Date(start)))
        .replace("{minutes}", minutes.toString())
}

/**
 * Kodi's standard catch-up placeholders, in the units its documentation gives:
 * `{utc}` and `${start}` the start, `{lutc}` and `${now}` the end, both in UTC
 * Unix seconds; `{duration}` and `{duration:X}` the length in seconds, divided
 * by X when one is given; `{offset:X}` the clock correction likewise; and
 * `{Y}{m}{d}{H}{M}{S}` the start's UTC date and time. `{url}` is the channel's
 * own address and `{url?}` the separator that follows it.
 */
internal fun expandCatchup(
    template: String,
    channelUrl: String,
    startSec: Long,
    stopSec: Long,
    offsetSec: Long,
): String {
    val start = java.time.Instant.ofEpochMilli(startSec * 1000L).atZone(java.time.ZoneOffset.UTC)
    val duration = (stopSec - startSec).coerceAtLeast(0L)
    fun pad(value: Long, width: Int) = value.toString().padStart(width, '0')
    fun two(value: Int) = value.toString().padStart(2, '0')
    var out = template
        .replace("{url?}", if ('?' in channelUrl) "&" else "?")
        .replace("{url}", channelUrl)
        .replace("{utc}", startSec.toString())
        .replace("${'$'}{start}", startSec.toString())
        .replace("{lutc}", stopSec.toString())
        .replace("${'$'}{now}", stopSec.toString())
        .replace("{duration}", duration.toString())
        .replace("${'$'}{duration}", duration.toString())
        .replace("{Y}", pad(start.year.toLong(), 4))
        .replace("{m}", two(start.monthValue))
        .replace("{d}", two(start.dayOfMonth))
        .replace("{H}", two(start.hour))
        .replace("{M}", two(start.minute))
        .replace("{S}", two(start.second))
    return DIVIDED.replace(out) { match ->
        val divisor = match.groupValues[2].toLongOrNull()?.takeIf { it > 0L } ?: 1L
        val base = if (match.groupValues[1] == "duration") duration else offsetSec
        (base / divisor).toString()
    }
}

private val DIVIDED = Regex("""\{(?:\$)?(duration|offset):(\d+)\}""")

fun Channel.toPlayRequest(): PlayRequest = PlayRequest(
    title = name,
    subtitle = if (kind == Channel.Kind.MOVIE) "MOVIE - $group" else "LIVE - $group",
    url = url,
    isLive = kind == Channel.Kind.LIVE,
    headers = headers,
    alternates = variants.map { it.url }.filter { it != url }.distinct(),
    channelId = id,
)

data class Program(
    val title: String,
    val description: String,
    val start: Long,
    val stop: Long,
    /** XMLTV sub-title: often "Team A v Team B" for sport. */
    val subTitle: String = "",
    /** XMLTV category values, e.g. "Sports", "Football". */
    val categories: List<String> = emptyList(),
    /** Episode label, e.g. "S2E5" or the raw onscreen number. */
    val episode: String = "",
    /** Programme image/icon URL from the guide. */
    val icon: String? = null,
    /** Production year or full date from XMLTV. */
    val date: String = "",
    /** Rating value, e.g. "TV-MA" or "PG-13". */
    val rating: String = "",
    /** XMLTV <new/> or <premiere/> flag. */
    val isNew: Boolean = false,
    /** True when the guide marked this as previously shown. */
    val previouslyShown: Boolean = false,
) {
    val minutes: Long get() = ((stop - start) / 60_000L).coerceAtLeast(1L)
}

data class ChannelGuide(
    val channel: Channel,
    val programs: List<Program>,
)

/** Guide rows plus the audit trail produced by the auto-matcher. */
data class EpgLoadResult(
    val guides: List<ChannelGuide>,
    val matches: List<EpgMatch.Result>,
    val sources: List<String>,
    /** Channel icons published by the guide, keyed by EPG id. */
    val icons: Map<String, String> = emptyMap(),
    /** The guide's own channel name, keyed by playlist channel id. */
    val titles: Map<String, String> = emptyMap(),
    /** Coverage of this load, for the Settings line. */
    val health: GuideHealth = GuideHealth(),
)

/**
 * What the last guide load covered, for the Settings status line.
 *
 * [filled] counts the channels that got listings, [channels] the playlist
 * channels the load looked at, [gaps] the rest per market, [bytes] the stored
 * guide on disk, and [dropped] says the programme ceiling left rows out.
 */
data class GuideHealth(
    val sources: List<String> = emptyList(),
    val filled: Int = 0,
    val channels: Int = 0,
    val gaps: Map<String, Int> = emptyMap(),
    val bytes: Long = 0L,
    val loaded: Int = 0,
    val dropped: Boolean = false,
)

data class IptvData(
    val channels: List<Channel>,
    val movies: List<Channel>,
    val groups: List<String>,
    val movieGroups: List<String>,
    /** Provider series: one card per show, episodes loaded on open. */
    val series: List<SeriesShow> = emptyList(),
    val seriesGroups: List<String> = emptyList(),
    val sourceLabel: String,
    val epgUrl: String? = null,
    /** Live channels dropped because their market is not English-speaking. */
    val hiddenChannels: Int = 0,
    /** Kept live channels with no market signal at all. */
    val unresolvedChannels: Int = 0,
    /** Streams the account may open at once (Xtream max_connections); 0 when unknown. */
    val maxConnections: Int = 0,
) {
    val isEmpty: Boolean get() = channels.isEmpty() && movies.isEmpty() && series.isEmpty()
}

/**
 * The on-demand half of an Xtream panel. Loaded after the live channels so
 * the guide and the channel wall never wait on a 100 MB movie catalogue.
 */
data class IptvCatalog(
    val movies: List<Channel>,
    val movieGroups: List<String>,
    val series: List<SeriesShow>,
    val seriesGroups: List<String>,
) {
    val isEmpty: Boolean get() = movies.isEmpty() && series.isEmpty()
}

data class DebridFile(
    val id: String,
    val name: String,
    val bytes: Long,
)

data class DebridItem(
    val key: String,
    val provider: String,
    val title: String,
    val bytes: Long,
    val status: String,
    val files: List<DebridFile> = emptyList(),
) {
    val ready: Boolean
        get() = status.lowercase() in setOf("downloaded", "completed", "cached", "finished", "uploading")
}

/** A skippable range, in milliseconds. [source] is manual, aniskip or provided. */
data class SkipSegment(
    val type: String,
    val startMs: Long,
    val endMs: Long,
    val source: String = "manual",
) {
    val key: String get() = "$type:$startMs:$endMs"

    val isIntro: Boolean get() = type in setOf("intro", "op", "mixed-op", "recap")
    val isOutro: Boolean get() = type in setOf("outro", "ed", "mixed-ed", "credits")

    val label: String get() = when (type) {
        "op", "mixed-op" -> "SKIP OPENING"
        "ed", "mixed-ed" -> "SKIP ENDING"
        "recap" -> "SKIP RECAP"
        "credits" -> "SKIP CREDITS"
        "outro" -> "SKIP OUTRO"
        else -> "SKIP INTRO"
    }
}

data class PlayRequest(
    val title: String,
    val subtitle: String,
    val url: String,
    val audioUrl: String? = null,
    val isLive: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
    val fallbackUrl: String? = null,
    /** Stable identity for resume, skip tables and scrobbling. */
    val mediaKey: String? = null,
    val mediaType: String? = null, // "movie" or "show"
    val imdbId: String? = null,
    val tmdbId: Int? = null,
    val traktId: Int? = null,
    val malId: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val artUrl: String? = null,
    val segments: List<SkipSegment> = emptyList(),
    /** Other copies of a live channel (backup feeds, other qualities), tried when [url] drops. */
    val alternates: List<String> = emptyList(),
    /** Playlist channel id for live TV, so the last channel can be resumed. */
    val channelId: String? = null,
    /** Archive playback (catch-up or a paused live channel): the channel id "go live" returns to. */
    val timeshiftOf: String? = null,
    /** Where an HLS [url] starts playing; the .ts alternates always start at 0. */
    val startPositionMs: Long = 0L,
    /** Maturity/age rating (PG-13, MA 15+, TV-MA) shown beside playback badges. */
    val certification: String? = null,
    /** Transient playback (e.g. trailers): never saves resume, marks watched, scrobbles, or publishes Watch Next. */
    val transient: Boolean = false,
) {
    /** Best available key for persisted progress, in the app's one key format. Never blank. */
    val progressKey: String
        get() = mediaKey?.takeIf { it.isNotBlank() }
            ?: MediaKeys.forTitle(imdbId, tmdbId, mediaType, season, episode)
            ?: "url:${url.hashCode()}"
}

data class DayForecast(
    val label: String,
    val code: Int,
    val max: Int,
    val min: Int,
    /** Snow expected that day, in centimetres. */
    val snow: Double = 0.0,
    /** Rain and showers expected that day, in millimetres. */
    val precip: Double = 0.0,
)

/** One hour of the strip under the headline. */
data class HourForecast(
    /** "NOW" for the current hour, then "9PM" style labels. */
    val label: String,
    val temp: Int,
    val code: Int,
    /** Chance of precipitation, 0-100. */
    val precip: Int,
    /** Local time at the place, ISO "2026-01-05T21:00": the strip can be relabelled without a new forecast (M47). */
    val time: String = "",
)

data class Forecast(
    val place: String,
    val region: String,
    val temp: Int,
    val feels: Int,
    val code: Int,
    val wind: Int,
    val humidity: Int,
    val sunrise: String,
    val sunset: String,
    val days: List<DayForecast>,
    /** Day or night at the place, so the sky panel can dim and show a moon. */
    val isDay: Boolean = true,
    /** Chance of precipitation right now, 0-100. */
    val precip: Int = 0,
    val hours: List<HourForecast> = emptyList(),
    /** Centre of the forecast, so the radar map points at the right street. */
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    /** Clock at the place, "14:30", so the sun arc follows the place's own day. */
    val localTime: String = "",
    /** True when a lookup or the saved city named this place, not the fallback. */
    val placeFound: Boolean = false,
)

data class AppEntry(
    val label: String,
    val packageName: String,
    val activity: String,
    val icon: android.graphics.drawable.Drawable?,
    /** The TV banner (320x180), when the app ships one. */
    val banner: android.graphics.drawable.Drawable? = null,
)

fun weatherText(code: Int): String = when (code) {
    0 -> "Clear"
    1 -> "Mostly clear"
    2 -> "Partly cloudy"
    3 -> "Overcast"
    45, 48 -> "Fog"
    51, 53, 55 -> "Drizzle"
    56, 57 -> "Freezing drizzle"
    61, 63, 65 -> "Rain"
    66, 67 -> "Freezing rain"
    71, 73, 75 -> "Snow"
    77 -> "Light snow"
    80, 81, 82 -> "Rain showers"
    85, 86 -> "Snow showers"
    // 97 is the heavy thunderstorm the newer model runs report.
    95, 97 -> "Storm"
    96, 99 -> "Hailstorm"
    else -> "Weather"
}

/**
 * The one-word form of a code's precipitation, for a chance chip: "SNOW",
 * "SHOWERS". Blank when the code carries no precipitation.
 */
fun weatherKind(code: Int): String = when (code) {
    in 51..57 -> "DRIZZLE"
    61, 63, 65 -> "RAIN"
    66, 67 -> "ICE"
    71, 73, 75, 77, 85, 86 -> "SNOW"
    80, 81, 82 -> "SHOWERS"
    95, 96, 97, 99 -> "STORM"
    else -> ""
}

/**
 * The amount that falls in a day: snow in centimetres, rain and showers in
 * millimetres. Blank on a dry day, so a row holds only real amounts.
 */
fun precipitationText(snowCm: Double, rainMm: Double): String = when {
    snowCm >= 0.05 -> amountText(snowCm, "cm")
    rainMm >= 0.05 -> amountText(rainMm, "mm")
    else -> ""
}

/** One decimal under ten, a whole number above, so the column stays narrow. */
private fun amountText(value: Double, unit: String): String =
    if (value < 10) String.format(java.util.Locale.US, "%.1f %s", value, unit)
    else String.format(java.util.Locale.US, "%.0f %s", value, unit)
