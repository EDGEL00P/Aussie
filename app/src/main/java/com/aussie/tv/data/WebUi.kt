package com.aussie.tv.data

import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import kotlin.math.pow

/**
 * Shared web UI kit for AUSSIE's embedded pages ([RemoteServer] and
 * [SetupServer]): the fixed AUSSIE palette as CSS variables, fonts and HTML
 * escaping, plus the POST vetting both servers share. There is no appearance
 * picker on the web side; both pages draw the one fixed look.
 */
object WebUi {

    /** Shared web font stack — defined here so server pages never inline raw font families. */
    const val FONT_SANS = """-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Inter,sans-serif"""
    const val FONT_MONO = """ui-monospace,SFMono-Regular,Menlo,Consolas,monospace"""

    // The one AUSSIE palette: OLED minimal, matching ui.Theme.DesignPalette.
    // `cream` is the label ink drawn on accent fills.
    private val NIGHT = 0x000000
    private val PANEL = 0x0D0D0D
    private val PANEL_HI = 0x1A1A1A
    private val CREAM = 0xF5F5F7
    private val ACCENT = 0xF5F5F7
    private val SECONDARY = 0x8A8A8A
    private val GLOW2 = 0xFFFFFF

    fun metaColor(): String = hex(NIGHT)

    // Remote/setup web UI labels (centralized; embedded HTML has no Android string resources).
    const val REMOTE_HAPTIC_LABEL = "Toggle haptic feedback"
    const val REMOTE_HAPTIC_TITLE = "Haptics"
    const val REMOTE_PIN_LABEL = "Change PIN"
    const val REMOTE_PIN_TITLE = "Change PIN"
    const val REMOTE_NAV_MODE_LABEL = "Navigation mode"
    const val REMOTE_TOUCHPAD_LABEL = "Swipe touchpad. Swipe to move, tap to select OK"
    const val REMOTE_SUBTITLE = "TV REMOTE"
    const val REMOTE_LOCKED = "Locked"
    const val REMOTE_TAB_DPAD = "D-PAD"
    const val REMOTE_TAB_TOUCHPAD = "TOUCHPAD"
    const val REMOTE_UP = "Up"
    const val REMOTE_DOWN = "Down"
    const val REMOTE_LEFT = "Left"
    const val REMOTE_RIGHT = "Right"
    const val REMOTE_OK = "OK"
    const val REMOTE_PLAYBACK_AUDIO_LABEL = "Playback and audio"
    const val REMOTE_REWIND = "Rewind"
    const val REMOTE_PLAY_PAUSE = "Play or pause"
    const val REMOTE_FAST_FORWARD = "Fast forward"
    const val REMOTE_MUTE = "Mute"
    const val REMOTE_VOLUME_DOWN = "Volume down"
    const val REMOTE_VOLUME_UP = "Volume up"
    const val REMOTE_LIVE_TV_LABEL = "Live TV controls"
    const val REMOTE_SELECT_OK = "Select OK"
    const val REMOTE_SYSTEM_NAV_LABEL = "System navigation"
    const val REMOTE_BACK = "BACK"
    const val REMOTE_HOME = "HOME"
    const val REMOTE_MENU = "MENU"
    const val REMOTE_TV_GUIDE = "TV GUIDE"
    const val REMOTE_LAST_CH = "LAST CH"
    const val REMOTE_PLAYBACK_AUDIO_TITLE = "PLAYBACK & AUDIO"
    const val REMOTE_KBD_HINT = "Arrows · Enter · Esc · Space · +/-"
    const val REMOTE_RW = "RW"
    const val REMOTE_PLAY = "PLAY"
    const val REMOTE_PAUSE_LABEL = "PAUSE"
    const val REMOTE_FF = "FF"
    const val REMOTE_VOL_DOWN = "VOL -"
    const val REMOTE_MUTE_LABEL = "MUTE"
    const val REMOTE_VOL_UP = "VOL +"
    const val REMOTE_STATUS_READY = "Ready"
    const val REMOTE_STATUS_CONNECTED = "Connected to AUSSIE"
    const val REMOTE_STATUS_CONNECTING = "Connecting..."
    const val REMOTE_STATUS_OFFLINE = "Offline"
    const val REMOTE_STATUS_CONNECTED_SHORT = "Connected"
    const val REMOTE_STATUS_LOCKED = "Locked"
    const val REMOTE_STATUS_CHECK_PIN = "Check PIN"
    const val REMOTE_PIN_TITLE_TEXT = "Connect to AUSSIE"
    const val REMOTE_PIN_DESC = "Enter the 4-digit PIN shown on your TV screen."
    const val REMOTE_PIN_CONNECT = "CONNECT"
    const val REMOTE_PIN_CONNECTING = "CONNECTING..."
    const val REMOTE_PIN_INCORRECT = "Incorrect PIN. Check your TV screen."
    const val REMOTE_PIN_OFFLINE = "Could not reach AUSSIE on Wi-Fi."
    const val REMOTE_PIN_LOCKED_PREFIX = "Too many attempts. Wait "
    const val REMOTE_PIN_LOCKED_SUFFIX = "s."
    const val REMOTE_FOOTER_HINT = "M Menu · G Guide · L Last"
    const val REMOTE_SENT_PREFIX = "Sent "
    const val REMOTE_NOT_CONNECTED = "Not connected"
    const val REMOTE_SESSION_EXPIRED = "Session expired. Enter PIN."
    const val REMOTE_PIN_TOO_MANY = "Too many attempts. Try again in "
    const val REMOTE_WAIT_PREFIX = "WAIT "
    const val REMOTE_WAIT_SUFFIX = "S"
    const val REMOTE_WAIT_CONN_PREFIX = "Wait "
    const val REMOTE_WAIT_CONN_SUFFIX = "s"
    const val REMOTE_CHECKING = "CHECKING..."
    const val REMOTE_CONNECTING = "Connecting"
    const val REMOTE_PIN_EXPIRED = "PIN expired or changed on the TV."
    const val REMOTE_PIN_REJECTED = "PIN rejected"
    const val REMOTE_COMMAND_FAILED = "Command failed"
    const val REMOTE_CONNECTION_LOST = "Connection lost"
    const val REMOTE_HAPTICS_ENABLED = "Haptics enabled"
    const val REMOTE_HAPTICS_MUTED = "Haptics muted"





    const val SETUP_CLEAR_SAVED_TITLE = "Clear saved value on TV"
    const val SETUP_SHOW_HIDE_LABEL = "Show or hide value"
    const val SETUP_SHOW_HIDE_TITLE = "Show / hide"
    const val SETUP_PIN_LABEL = "4-digit TV PIN"
    const val SETUP_CLEAR_FILTER_LABEL = "Clear filter"
    const val SETUP_JUMP_TO_SECTION_LABEL = "Jump to section"
    const val SETUP_PIN_PLACEHOLDER = "0000"
    const val SETUP_FILTER_PLACEHOLDER = "Filter settings... (e.g. Real-Debrid, Xtream, Stalker, TMDB)"
    const val SETUP_TITLE = "AUSSIE Setup"
    const val SETUP_SUBTITLE = "Fill only what you want to add or update. Blank fields keep their saved values on the TV; location, EPG, and playback stay untouched."
    const val SETUP_PIN_REQUIRED = "TV PIN (Required)"
    const val SETUP_PIN_DESC = "Enter the 4-digit PIN displayed on your TV screen to authorise saving."
    const val SETUP_PIN_DIGITS = "4 digits"
    const val SETUP_COLLAPSE_ALL = "Collapse all"
    const val SETUP_EXPAND_ALL = "Expand all"
    const val SETUP_JUMP_LIVETV = "Live TV"
    const val SETUP_JUMP_DEBRID = "Debrid"
    const val SETUP_JUMP_METADATA = "Metadata"
    const val SETUP_JUMP_INTEGRATIONS = "Integrations"
    const val SETUP_JUMP_AI = "AI"
    const val SETUP_JUMP_SOURCES = "Sources"
    const val SETUP_JUMP_COLLECTIONS = "Collections"
    const val SETUP_JUMP_JSON = "JSON Helper"
    const val SETUP_SAVED_BANNER_TITLE = "Saved to your TV"
    const val SETUP_SAVED_BANNER_BODY = "You can close this page, or keep editing and save again."
    const val SETUP_COPY = "Copy"
    const val SETUP_COPIED = "Copied"
    const val SETUP_SAVING = "Saving..."
    const val SETUP_SAVE = "Save to TV"
    const val SETUP_SAVE_HINT = "Your TV will apply changes in a few seconds."
    const val SETUP_JSON_TITLE = "JSON import/export"
    const val SETUP_JSON_SUB = "Pre-fill this form from an AUSSIE JSON file or copy what you typed"
    const val SETUP_JSON_COPY = "Copy typed as JSON"
    const val SETUP_JSON_HINT = "Loaded values only fill the form above. Press Save to TV with your PIN to apply them."
    const val SETUP_SAVE_TO_TV = "Save to TV"
    const val SETUP_READY_TO_SAVE = "Ready to save to TV"
    const val SETUP_ENTER_PIN_FROM_TV = "Enter the 4-digit PIN from your TV"
    const val SETUP_SAVED = "Saved"
    const val SETUP_PIN_OK = "PIN OK"
    const val SETUP_NO_FILTER_MATCH = "No settings match your filter."
    const val SETUP_ENABLE_COLLECTIONS = "Enable collections"
    const val SETUP_ENABLE_COLLECTIONS_DETAIL = "Show curated franchise and thematic collections inside On Demand."
    const val SETUP_JSON_IMPORT_BACKUP = "JSON Import & Backup Helper"
    const val SETUP_JSON_PASTE_LABEL = "Paste AUSSIE config JSON"
    const val SETUP_JSON_PLACEHOLDER = "{\"tmdb\":\"...\",\"rd\":\"...\",\"xthost\":\"http://...\"}"
    const val SETUP_JSON_LOAD_FILE = "Load .json file"
    const val SETUP_JSON_FILL_FORM = "Fill form from JSON"
    const val SETUP_NO_PENDING_CHANGES = "No pending changes"
    const val SETUP_ENTER_PIN_FROM_TV_SHORT = "Enter the 4-digit PIN from your TV"
    const val SETUP_LOCKOUT_CLEARED = "Lockout cleared. Enter the 4-digit PIN and press Save to TV."
    const val SETUP_UPDATED_SUFFIX = " updated"
    const val SETUP_CLEARED_SUFFIX = " cleared"
    const val SETUP_COLLECTIONS_PREFIX = "collections "
    const val SETUP_ON = "on"
    const val SETUP_OFF = "off"
    const val SETUP_SET_SUFFIX = " set"



    fun setupConfiguredCount(configured: Int, total: Int): String = "$configured of $total configured"

    const val SETUP_CLEAR_ACTION = "Clear"



    fun hex(rgb: Int): String = String.format("#%06X", rgb and 0xFFFFFF)

    internal fun rgbTriplet(rgb: Int): String {
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        return "$r,$g,$b"
    }

    /** Picks black (`#000000` per DESIGN.md) or warm ink over [accentRgb] using WCAG relative luminance. */
    internal fun accentInkHex(accentRgb: Int): String {
        fun lin(c: Int): Double {
            val s = c / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        val r = (accentRgb shr 16) and 0xFF
        val g = (accentRgb shr 8) and 0xFF
        val b = accentRgb and 0xFF
        val lum = 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
        val contrastBlack = (lum + 0.05) / 0.05
        val contrastWhite = 1.05 / (lum + 0.05)
        return if (contrastBlack >= contrastWhite) "#000000" else "#F5F5F7"
    }

    internal fun esc(s: String): String = buildString(s.length) {
        for (c in s) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }

    /*
     * Request plumbing shared by both embedded servers, so the two pages cannot
     * drift apart on how a POST is vetted. Response rendering stays per-server.
     */

    /** The response headers both pages send: no caching, no framing, no referrer leakage, a tight CSP. */
    internal fun respond(status: NanoHTTPD.Response.IStatus, mime: String, body: String): NanoHTTPD.Response =
        NanoHTTPD.newFixedLengthResponse(status, mime, body).apply {
            addHeader("Cache-Control", "no-store")
            addHeader("X-Content-Type-Options", "nosniff")
            addHeader("X-Frame-Options", "DENY")
            addHeader("Referrer-Policy", "no-referrer")
            addHeader(
                "Content-Security-Policy",
                "default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'",
            )
        }

    /**
     * A browser sends Origin on every POST, so a form post from another site (or a
     * sandboxed "null" origin) is refused: a page open on the LAN cannot spend the
     * viewer's PIN attempts. A request with neither Origin nor Referer is a non-browser client.
     */
    internal fun isCrossOrigin(session: NanoHTTPD.IHTTPSession): Boolean {
        val host = session.headers["host"]?.trim()?.lowercase().orEmpty()
        if (host.isEmpty()) return false
        val source = session.headers["origin"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: session.headers["referer"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: return false
        if (source.equals("null", true)) return true
        val authority = runCatching { java.net.URI(source) }.getOrNull()?.let { uri ->
            val originHost = uri.host?.lowercase() ?: return@isCrossOrigin true
            if (uri.port > 0) "$originHost:${uri.port}" else originHost
        } ?: return true
        return authority != host
    }

    /** A POST body, either parsed form fields or a rejection the server renders through its `respond`. */
    internal sealed interface PostBody {
        data class Form(val fields: Map<String, String>) : PostBody
        data class Reject(val status: NanoHTTPD.Response.IStatus, val code: String) : PostBody
    }

    /**
     * One POST-body reader for both servers. Requires a plain, sized body: a chunked
     * transfer carries no Content-Length for the size cap to vet, and NanoHTTPD's own
     * parseBody() spills bodies >= 1 KB to temp files on flash and merges URL query
     * params ahead of POST fields, so the bytes are read straight into memory.
     */
    /** The most a rejected POST will read back before surrendering the connection. */
    private const val DRAIN_CAP_BYTES = 2L * 1024L * 1024L

    /**
     * Eats a rejected POST's unread body so a keep-alive connection stays framed
     * for the next request: browsers send the body before reading the response,
     * so the bytes are there to skip. Chunked bodies are walked by chunk header;
     * sized bodies are skipped up to [DRAIN_CAP_BYTES] — beyond that, or on any
     * read error, the connection is left to NanoHTTPD's next parse, which resets
     * it. Per RFC 7230 that is the correct outcome for a stream we cannot frame.
     */
    internal fun drainPostBody(session: NanoHTTPD.IHTTPSession) {
        try {
            if (!session.headers["transfer-encoding"].isNullOrBlank()) {
                drainChunked(session.inputStream)
            } else {
                val len = session.headers["content-length"]?.trim()?.toLongOrNull() ?: return
                if (len in 1..DRAIN_CAP_BYTES) skipFully(session.inputStream, len)
            }
        } catch (_: Throwable) {
            // Unframeable or stalled: the next parse resets the connection.
        }
    }

    private fun skipFully(input: java.io.InputStream, bytes: Long) {
        val buf = ByteArray(8192)
        var left = bytes
        while (left > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n <= 0) return
            left -= n
        }
    }

    /** Walks `size;ext CRLF bytes CRLF` to the zero chunk and its trailer section. */
    private fun drainChunked(input: java.io.InputStream) {
        while (true) {
            val size = readLineCrlf(input)?.substringBefore(';')?.trim()?.toLongOrNull(16) ?: return
            if (size == 0L) {
                while (!readLineCrlf(input).isNullOrEmpty()) { /* trailers */ }
                return
            }
            skipFully(input, size + 2)
        }
    }

    private fun readLineCrlf(input: java.io.InputStream): String? {
        val sb = StringBuilder(64)
        while (true) {
            val c = input.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().removeSuffix("\r")
            sb.append(c.toChar())
            if (sb.length > 64) return null
        }
    }

    /**
     * A rejected POST has body bytes the response does not consume; drain them so
     * a keep-alive retry on the same socket parses cleanly instead of desyncing
     * into "Connection lost" on the phone.
     */
    private fun reject(status: NanoHTTPD.Response.IStatus, code: String, session: NanoHTTPD.IHTTPSession): PostBody {
        drainPostBody(session)
        return PostBody.Reject(status, code)
    }

    internal fun readPostBody(session: NanoHTTPD.IHTTPSession, maxBytes: Long): PostBody {
        if (!session.headers["transfer-encoding"].isNullOrBlank()) {
            return reject(NanoHTTPD.Response.Status.BAD_REQUEST, "bad_request", session)
        }
        val contentLength = session.headers["content-length"]?.trim()?.toLongOrNull()
        if (contentLength == null || contentLength < 0L) {
            return reject(NanoHTTPD.Response.Status.BAD_REQUEST, "bad_request", session)
        }
        if (contentLength > maxBytes) {
            return reject(NanoHTTPD.Response.Status.PAYLOAD_TOO_LARGE, "payload_too_large", session)
        }
        val raw = try {
            val want = contentLength.toInt()
            val out = ByteArrayOutputStream(want)
            val buf = ByteArray(minOf(want, 4096).coerceAtLeast(1))
            var remaining = want
            while (remaining > 0) {
                val n = session.inputStream.read(buf, 0, minOf(buf.size, remaining))
                if (n <= 0) break
                out.write(buf, 0, n)
                remaining -= n
            }
            if (remaining != 0) throw IllegalStateException("truncated body")
            out.toString("UTF-8")
        } catch (_: Throwable) {
            // The stream is in an unknown state mid-body, so drain would guess
            // wrong; NanoHTTPD resets the socket on its next parse, which is the
            // correct outcome for a truncated body.
            return PostBody.Reject(NanoHTTPD.Response.Status.BAD_REQUEST, "bad_request")
        }
        return PostBody.Form(parseFormUrlEncoded(raw))
    }

    internal fun parseFormUrlEncoded(raw: String): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in raw.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val rawKey = if (eq >= 0) pair.substring(0, eq) else pair
            val rawVal = if (eq >= 0) pair.substring(eq + 1) else ""
            val key = runCatching { URLDecoder.decode(rawKey, "UTF-8") }.getOrDefault(rawKey)
            val value = runCatching { URLDecoder.decode(rawVal, "UTF-8") }.getOrDefault(rawVal)
            if (key.isNotEmpty() && key !in out) out[key] = value
        }
        return out
    }

    /** Shared CSS variables for the fixed AUSSIE palette (solid material). */
    fun baseCss(): String = cachedBaseCss

    private val cachedBaseCss: String by lazy {
        buildString {
            append(
                """
                :root{
                  color-scheme:dark;
                  --ink:#F5F5F7;
                  --ink-2:#EBEBF5;
                  --ok:#32D74B;
                  --ok-rgb:50,215,75;
                  --ok-ink:#9EF2AB;
                  --danger:#FF453A;
                  --danger-rgb:255,69,58;
                  --danger-ink:#FFB4AE;
                  --bg:${hex(NIGHT)};--bg-rgb:${rgbTriplet(NIGHT)};
                  --panel-rgb:${rgbTriplet(PANEL)};--panel-hi-rgb:${rgbTriplet(PANEL_HI)};
                  --cream:${hex(CREAM)};--cream-rgb:${rgbTriplet(CREAM)};
                  --accent:${hex(ACCENT)};--accent-rgb:${rgbTriplet(ACCENT)};--accent-ink:${accentInkHex(ACCENT)};
                  --muted:${hex(SECONDARY)};--muted-rgb:${rgbTriplet(SECONDARY)};
                  --glow2-rgb:${rgbTriplet(GLOW2)};
                  --panel-a:1;
                  --panel-hi-a:1;
                  --btn-a:1;
                  --btn-hover-a:1;
                  --input-a:1;
                  --dock-a:1;
                  --blur:0px;
                  --sat:1;
                  --rim-a:.12;
                  --rim-strong-a:.22;
                  --spec-a:0;
                  --glow-a:.12;
                }
                :root{
                  --panel:rgba(var(--panel-rgb),var(--panel-a));
                  --panel-hi:rgba(var(--panel-hi-rgb),var(--panel-hi-a));
                  --btn:rgba(var(--panel-hi-rgb),var(--btn-a));
                  --btn-hover:rgba(var(--panel-hi-rgb),var(--btn-hover-a));
                  --input:rgba(var(--bg-rgb),var(--input-a));
                  --dock-bg:rgba(var(--panel-rgb),var(--dock-a));
                  --border:rgba(255,255,255,var(--rim-a));
                  --border-strong:rgba(255,255,255,var(--rim-strong-a));
                  --accent-soft:rgba(var(--accent-rgb),.18);
                  --ok-soft:rgba(var(--ok-rgb),.16);
                  --danger-soft:rgba(var(--danger-rgb),.16);
                  scrollbar-color:rgba(var(--muted-rgb),.32) transparent;
                }
                ::selection{background:rgba(var(--accent-rgb),.32);color:var(--cream)}
                """.trimIndent()
            )
        }
    }
}
