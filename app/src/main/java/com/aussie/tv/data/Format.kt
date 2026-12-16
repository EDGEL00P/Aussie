package com.aussie.tv.data

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val CLOCK_24: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
private val CLOCK_12: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM", Locale.US)

fun bytesLabel(bytes: Long): String {
    if (bytes <= 0) return "--"
    val gb = bytes / 1_073_741_824.0
    return if (gb >= 1.0) String.format(Locale.US, "%.1f GB", gb)
    else String.format(Locale.US, "%.0f MB", bytes / 1_048_576.0)
}

fun durationLabel(seconds: Long): String {
    if (seconds <= 0) return ""
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}

/** Always returns at least "0:00" for player timelines and mini-player timestamps. */
fun timecodeLabel(seconds: Long): String =
    if (seconds <= 0) "0:00" else durationLabel(seconds)

/** Global default updated by SettingsStore so every hhmm() call honors 12/24h preference. */
@Volatile
var clock24Default: Boolean = true

/** The header clock, on the viewer's chosen 12 or 24 hour dial. */
fun clockLabel(use24: Boolean = clock24Default): String =
    LocalTime.now().format(if (use24) CLOCK_24 else CLOCK_12)

/** A forecast time ("HH:mm") on the viewer's dial, e.g. "17:25" or "5:25 PM". */
fun clockText(hhmm: String, use24: Boolean): String {
    if (use24) return hhmm
    val time = runCatching { LocalTime.parse(hhmm) }.getOrNull() ?: return hhmm
    return time.format(CLOCK_12).uppercase(Locale.US)
}

fun dateLabel(): String = LocalDate.now().format(DATE_FMT).uppercase(Locale.US)

/** Clock time for guide blocks and live cards, respecting the viewer's 12/24h preference. */
fun hhmm(millis: Long, use24: Boolean = clock24Default): String =
    java.time.Instant.ofEpochMilli(millis)
        .atZone(ZoneId.systemDefault())
        .toLocalTime()
        .format(if (use24) CLOCK_24 else CLOCK_12)

fun tempLabel(celsius: Int): String = "$celsius\u00B0C"

private val VIDEO_EXTENSIONS = listOf(".mkv", ".mp4", ".avi", ".m4v", ".mov", ".webm", ".ts", ".wmv", ".mpg", ".mpeg")

fun isVideoFile(name: String): Boolean {
    val lower = name.lowercase(Locale.US)
    return VIDEO_EXTENSIONS.any { lower.endsWith(it) }
}
