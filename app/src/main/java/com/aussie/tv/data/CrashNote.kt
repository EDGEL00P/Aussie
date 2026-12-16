package com.aussie.tv.data

import android.content.Context
import androidx.core.content.edit
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Captures the root cause of uncaught JVM crashes into private prefs (with URLs
 * and secrets redacted) so TV crashes can be inspected in Options > About
 * without attaching ADB.
 */
object CrashNote {
    private const val FILE = "aussie_crash_note"
    private const val KEY_SUMMARY = "summary"
    private const val KEY_AT = "at"
    private const val MAX_LINES = 24

    private val URL_RE = Regex("""\b[a-zA-Z][a-zA-Z0-9+.-]*://\S+""")
    private val SECRET_RE = Regex(
        """(?i)\b((?:[a-z0-9_-]*[_-])?(?:token|api[_-]?key|password|passwd|secret|auth(?:orization)?|xtpass|stalkermac)|pass)\s*[:=]\s*(?:(?:bearer|basic|token)\s+)?\S+""",
    )
    private val JSON_SECRET_RE = Regex(
        """(?i)"((?:[a-z0-9_-]*[_-])?(?:token|api[_-]?key|password|passwd|secret|auth(?:orization)?|xtpass|stalkermac)|pass|rd|tb|pm)"\s*:\s*"[^"]*"""",
    )

    /**
     * Credentials that arrive with no label at all: Google `AIza…` API keys, the
     * 32-hex TMDB v3 key, and Stalker MAC addresses.
     */
    private val BARE_SECRET_RE = Regex(
        """\bAIza[0-9A-Za-z_-]{20,}|\b[0-9a-fA-F]{32}\b|\b[0-9A-Fa-f]{2}(?::[0-9A-Fa-f]{2}){5}\b""",
    )
    private val TIME_FMT = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.US)

    @Volatile
    private var installed = false

    @Synchronized
    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val summary = format(throwable)
                app.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit(commit = true) {
                    putString(KEY_SUMMARY, summary)
                    putLong(KEY_AT, System.currentTimeMillis())
                }
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    internal fun format(throwable: Throwable): String {
        var root: Throwable = throwable
        val seen = HashSet<Throwable>()
        while (true) {
            val cause = root.cause ?: break
            if (!seen.add(cause)) break
            root = cause
        }
        val sw = StringWriter()
        if (root !== throwable) {
            sw.append(throwable::class.java.name)
            throwable.message?.takeIf { it.isNotBlank() }?.let { sw.append(": ").append(it) }
            sw.append("\nCaused by: ")
        }
        root.printStackTrace(PrintWriter(sw))
        val raw = sw.toString()
            .lineSequence()
            .take(MAX_LINES)
            .joinToString("\n")
        return redact(raw)
    }

    internal fun redact(text: String): String = text
        .replace(URL_RE, "<url>")
        .replace(JSON_SECRET_RE) { m -> "\"${m.groupValues[1]}\":\"<redacted>\"" }
        .replace(SECRET_RE) { m -> "${m.groupValues[1]}=<redacted>" }
        .replace(BARE_SECRET_RE, "<redacted>")

    fun lastSummary(context: Context): String? {
        val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val summary = prefs.getString(KEY_SUMMARY, null)?.takeIf { it.isNotBlank() } ?: return null
        val at = prefs.getLong(KEY_AT, 0L)
        val stamp = if (at > 0L) {
            Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(TIME_FMT) + "\n"
        } else {
            ""
        }
        return stamp + summary
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit { clear() }
    }
}
