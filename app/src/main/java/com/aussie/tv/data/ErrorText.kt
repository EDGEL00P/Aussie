package com.aussie.tv.data

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

private const val CALM_FAILURE = "Something went wrong. Try again."
private const val CONNECTION_FAILURE = "Can't connect. Check your connection and try again."
private const val LOAD_FAILURE = "Can't load this right now. Check your settings and try again."
private const val RETRY_FAILURE = "Can't load this right now. Try again shortly."

/** Network text that starts a failure, so a sentence about the connection passes. */
private val NETWORK_START = Regex(
    """^(?:java\.net\.)?(?:unable to resolve host|unknownhost|sockettimeoutexception|connectexception|""" +
        """econnrefused|econnreset|enotfound|etimedout|enetunreach|ehostunreach|""" +
        """network is unreachable|no address associated with hostname|no route to host|""" +
        """software caused connection abort|stream was reset|""" +
        """connection (?:refused|reset|abort|closed)|socket closed|broken pipe|""" +
        """premature end|reset by peer|failed to connect)""",
)

/** A bare timeout message, not a sentence that mentions a timeout. */
private val TIMEOUT_ONLY = Regex(
    """^(?:timeout|timed out|read timed out|connect timed out|request timed out|""" +
        """connection timed out|the read operation timed out)$""",
)

/** TLS and certificate failures, again only when the message starts with them. */
private val TLS_START = Regex(
    """^(?:ssl|tls|handshake|certificate|certification path|trust anchor|hostname|cleartext)""",
)

/** Machine text with no useful meaning for a viewer. */
private val MACHINE_MARKERS = listOf(
    "exception", "stack trace", "caused by:", "suppressed:",
    "java.", "javax.", "kotlin.", "org.json", "okhttp",
    "android.content", "android.os", "android.app",
    "json", "http", "response code", "status code", "status line",
    "lateinit property", "has not been initialized",
    "out of bounds for length", "null object reference", "cannot invoke",
)

/** Parser text that is not a sentence written for a viewer. */
private val PARSE_MARKERS = listOf(
    "for input string", "unparseable", "invalid value for", "temporalaccessor",
    "cannot parse null string", "invalid date:", "failed to parse",
    "unable to parse", "parse error", "parsing error",
)

/** Whole replies that are status text, not a sentence for the viewer. */
private val STATUS_ONLY = setOf(
    "bad request", "forbidden", "not found", "server error", "unauthorized",
    "unknown error",
)

/** HTTP status phrases that are never written for a viewer. */
private val STATUS_MARKERS = listOf(
    "bad gateway", "internal server error", "service unavailable",
    "too many requests", "400 bad request", "401 unauthorized",
    "403 forbidden", "404 not found",
)

/** SQLite failures that arrive as plain text, without an exception class. */
private val DATABASE_MARKERS = listOf(
    "sql",
    "unable to open database", "cannot open database", "failed to open database",
    "could not open database", "error opening database",
    "database not found", "database not open", "database is locked",
    "database table is locked", "database is corrupt", "database corruption",
    "database schema", "database disk image is malformed", "database or disk is full",
    "readonly database", "read-only database", "constraint failed",
    "has no column named", "duplicate column name", "table already exists",
    "cannot start a transaction", "unfinalized statements", "due to rollback",
    "disk i/o error", "not a database", "unrecognized token",
)

/** SQLite object errors: "no such table", "no such index", and their siblings. */
private val NO_SUCH_OBJECT = Regex("""no such (?:table|column|function|module|trigger|index|view|collation|database)""")

/** JSON parser messages, which name the bad token and its position. */
private val JSON_PARSE = Regex(
    """^(?:unexpected (?:char|character|token|end)|unterminated|end of input|""" +
        """no value for|expected (?:begin|a string|name|':'|',')|duplicate key)""",
)

/** A date parser echoes the bad text and an index or field. */
private val DATE_PARSE = Regex(
    """^(?:text .+ could not be parsed(?:$| at (?:index|line|offset)|:)|""" +
        """could not be parsed at (?:index|line|offset))""",
)

/** A cancelled coroutine names itself first; a bare Canceled is OkHttp. */
private val CANCELLATION = Regex(
    """^(?:job (?:was|is|has been) cancel|parent job is cancel|""" +
        """\w*coroutine was cancel|canceled$|cancelled$)""",
)

/** Java's format error quotes the bad text; a sentence after a colon is viewer copy. */
private val INVALID_FORMAT = Regex("""^invalid format:\s*["']""")

/** A raw parser failure, not a sentence that says the guide is malformed. */
private val MALFORMED_START = Regex("""^malformed\b""")

/** A raw URL parser echo, e.g. "Invalid URL host: foo". */
private val URL_PARSE = Regex("""^invalid url host\b""")

/** SQLite puts "syntax error" after the token it rejected. */
private val SQLITE_SYNTAX = Regex("""^near .+: syntax error""")

/** A single stack frame on one line, e.g. ...parse(Iptv.kt:42). */
private val STACK_FRAME = Regex("""[\w.$]+\([A-Za-z0-9_]+\.(?:kt|java):\d+\)""")

/**
 * The one place a failure becomes viewer copy. Home, Live TV and the guide
 * show this directly, so known network cases get an action and everything else
 * either passes a human sentence through or gets calm copy.
 */
internal fun viewerErrorMessage(raw: String?): String {
    val message = raw?.trim().orEmpty()
    val lower = message.lowercase()
    return when {
        lower.startsWith("http 400") || lower.startsWith("http 401") ||
            lower.startsWith("http 403") || lower.startsWith("http 404") -> LOAD_FAILURE
        lower.startsWith("http ") -> RETRY_FAILURE
        NETWORK_START.containsMatchIn(lower) || TIMEOUT_ONLY.matches(lower) -> CONNECTION_FAILURE
        else -> safeHumanMessage(message, lower)
    }
}

/**
 * Type-aware entry for failures whose message is only a hostname or is empty,
 * such as a DNS failure. The string fallback still handles every other case.
 */
internal fun viewerErrorMessage(error: Throwable): String = when (error) {
    is TubePlayException -> when (error.reason) {
        TubeFailReason.RATE_LIMIT -> error.message ?: "YouTube is rate limiting requests. Try again shortly."
        TubeFailReason.NOT_AVAILABLE, TubeFailReason.NO_STREAMS -> error.message ?: "This video isn't available."
        TubeFailReason.AUTH -> "YouTube sign-in is needed for this."
        TubeFailReason.NETWORK -> CONNECTION_FAILURE
        TubeFailReason.UNKNOWN -> viewerErrorMessage(error.message)
    }
    is UnknownHostException, is ConnectException, is NoRouteToHostException, is SocketTimeoutException ->
        CONNECTION_FAILURE
    is SSLException -> CALM_FAILURE
    else -> viewerErrorMessage(error.message)
}

private fun safeHumanMessage(message: String, lower: String): String {
    if (message.isEmpty()) return CALM_FAILURE
    if (message.none { it.isLetter() }) return CALM_FAILURE
    if (message.length > 180) return CALM_FAILURE
    if (message.any { it == '\n' || it == '\r' }) return CALM_FAILURE
    if (message.startsWith("{") || message.startsWith("[") || message.startsWith("<")) return CALM_FAILURE
    if (lower == "null" || lower == "undefined") return CALM_FAILURE
    if (lower in STATUS_ONLY) return CALM_FAILURE
    if (STATUS_MARKERS.any { lower.contains(it) }) return CALM_FAILURE
    if (NO_SUCH_OBJECT.containsMatchIn(lower)) return CALM_FAILURE
    if (JSON_PARSE.containsMatchIn(lower)) return CALM_FAILURE
    if (DATE_PARSE.containsMatchIn(lower)) return CALM_FAILURE
    if (CANCELLATION.containsMatchIn(lower)) return CALM_FAILURE
    if (INVALID_FORMAT.containsMatchIn(lower)) return CALM_FAILURE
    if (MALFORMED_START.containsMatchIn(lower)) return CALM_FAILURE
    if (URL_PARSE.containsMatchIn(lower)) return CALM_FAILURE
    if (SQLITE_SYNTAX.containsMatchIn(lower)) return CALM_FAILURE
    if (DATABASE_MARKERS.any { lower.contains(it) }) return CALM_FAILURE
    if (STACK_FRAME.containsMatchIn(message)) return CALM_FAILURE
    if (TLS_START.containsMatchIn(lower)) return CALM_FAILURE
    if (PARSE_MARKERS.any { lower.contains(it) }) return CALM_FAILURE
    return if (MACHINE_MARKERS.any { lower.contains(it) }) CALM_FAILURE else message
}
