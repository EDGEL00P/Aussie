package com.aussie.tv.data

import fi.iki.elonen.NanoHTTPD
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.MessageDigest
import kotlin.math.ceil

/**
 * Phone form for keys. A blank field keeps the value on the TV (unless
 * explicitly marked to clear), and fields the form does not show (location,
 * EPG URLs, playback) are never touched.
 */
class SetupServer(
    private val current: () -> Prefs,
    private val onTransform: ((Prefs) -> Prefs) -> Unit,
    port: Int = 8765,
    val pin: String = RemoteServer.newPin(),
) : NanoHTTPD(port) {

    private val authLock = Any()
    private var failures = 0
    private var lockedUntilNs = 0L

    private fun respond(status: Response.IStatus, mime: String, body: String): Response =
        WebUi.respond(status, mime, body)

    private fun isAjax(session: IHTTPSession): Boolean {
        val xrw = session.headers["x-requested-with"].orEmpty()
        val accept = session.headers["accept"].orEmpty()
        return xrw.equals("fetch", ignoreCase = true) || accept.contains("application/json", ignoreCase = true)
    }

    private fun lockedRemainSecLocked(nowNs: Long): Int {
        val remainNs = lockedUntilNs - nowNs
        if (remainNs <= 0L) return 0
        return ceil(remainNs.coerceAtLeast(1_000_000_000L) / 1_000_000_000.0).toInt()
    }

    private fun lockedResponse(ajax: Boolean, remainSec: Int): Response = if (ajax) {
        respond(
            Response.Status.FORBIDDEN,
            "application/json; charset=utf-8",
            """{"ok":false,"error":"locked","retryAfter":$remainSec}""",
        ).apply { addHeader("Retry-After", remainSec.toString()) }
    } else {
        respond(Response.Status.FORBIDDEN, "text/html; charset=utf-8", page(lockedSec = remainSec))
            .apply { addHeader("Retry-After", remainSec.toString()) }
    }

    private fun readFormBody(session: IHTTPSession): Pair<Response?, Map<String, String>> {
        val ajax = isAjax(session)
        fun error(status: Response.IStatus, code: String): Response = if (ajax) {
            respond(status, "application/json; charset=utf-8", """{"ok":false,"error":"$code"}""")
        } else {
            respond(status, "text/plain", code.replace('_', ' '))
        }
        return when (val body = WebUi.readPostBody(session, MAX_POST_BYTES)) {
            is WebUi.PostBody.Reject -> error(body.status, body.code) to emptyMap()
            is WebUi.PostBody.Form -> null to body.fields
        }
    }

    private fun configuredMap(p: Prefs): Map<String, Boolean> =
        FIELDS.associateTo(LinkedHashMap(FIELDS.size)) { it.key to it.get(p).isNotBlank() }

    private fun configuredJson(p: Prefs): String = buildString {
        append('{')
        var first = true
        for ((k, v) in configuredMap(p)) {
            if (!first) append(',')
            first = false
            append('"').append(k).append("\":").append(v)
        }
        append('}')
    }

    override fun serve(session: IHTTPSession): Response {
        val ajax = isAjax(session)
        val uri = session.uri.orEmpty()
        if (uri != "/" && uri.isNotEmpty()) {
            return respond(Response.Status.NOT_FOUND, "text/plain", "not found")
        }
        return when (session.method) {
            Method.GET -> respond(Response.Status.OK, "text/html; charset=utf-8", page())
            Method.POST -> {
                if (WebUi.isCrossOrigin(session)) {
                    WebUi.drainPostBody(session)
                    return if (ajax) {
                        respond(Response.Status.FORBIDDEN, "application/json; charset=utf-8", """{"ok":false,"error":"cross_origin"}""")
                    } else {
                        respond(Response.Status.FORBIDDEN, "text/plain", "forbidden")
                    }
                }
                val preLocked = synchronized(authLock) { lockedRemainSecLocked(System.nanoTime()) }
                if (preLocked > 0) {
                    WebUi.drainPostBody(session)
                    return lockedResponse(ajax, preLocked)
                }

                val (bodyError, form) = readFormBody(session)
                if (bodyError != null) return bodyError
                fun get(key: String): String = form[key].orEmpty().trim()

                val authError = synchronized(authLock) {
                    val nowNs = System.nanoTime()
                    val lockedSec = lockedRemainSecLocked(nowNs)
                    if (lockedSec > 0) {
                        lockedResponse(ajax, lockedSec)
                    } else if (!MessageDigest.isEqual(
                            get("pin").toByteArray(Charsets.UTF_8),
                            pin.toByteArray(Charsets.UTF_8),
                        )
                    ) {
                        val count = ++failures
                        if (count >= MAX_FAILURES) {
                            lockedUntilNs = nowNs + LOCKOUT_NS
                            failures = 0
                            lockedResponse(ajax, (LOCKOUT_MS / 1000L).toInt())
                        } else {
                            val left = (MAX_FAILURES - count).coerceAtLeast(1)
                            if (ajax) {
                                respond(Response.Status.FORBIDDEN, "application/json; charset=utf-8", """{"ok":false,"error":"bad_pin","attemptsLeft":$left}""")
                            } else {
                                respond(Response.Status.FORBIDDEN, "text/html; charset=utf-8", page(badPin = true))
                            }
                        }
                    } else {
                        failures = 0
                        null
                    }
                }
                if (authError != null) return authError

                var changedCount = 0
                var updatedPrefs: Prefs? = null
                fun resolve(key: String, old: String): String {
                    val v = get(key)
                    val next = when {
                        v.isNotBlank() -> v
                        get("clear_$key") == "1" -> ""
                        else -> old
                    }
                    if (next != old) changedCount++
                    return next
                }

                val saved = runCatching {
                    onTransform { base ->
                        changedCount = 0
                        // The hidden "aussie" field marks a post from this form, so an absent checkbox means the user turned collections off.
                        val collections = if (form.containsKey("aussie")) {
                            get("collections") == "on"
                        } else {
                            base.collectionsEnabled
                        }
                        if (collections != base.collectionsEnabled) changedCount++
                        var next = base.copy(collectionsEnabled = collections)
                        for (spec in FIELDS) {
                            val old = spec.get(base)
                            val updated = resolve(spec.key, old)
                            if (updated != old) {
                                next = spec.set(next, updated)
                            }
                        }
                        // Paired tokens belong to the client ID and the pairing that issued them.
                        val beforeTokens = next
                        if (next.simklClientId != base.simklClientId) {
                            next = next.copy(simklAccessToken = "", simklRefreshToken = "")
                        }
                        if (next.traktClientId != base.traktClientId) {
                            next = next.copy(
                                traktAccessToken = if (next.traktAccessToken == base.traktAccessToken) "" else next.traktAccessToken,
                                traktRefreshToken = "",
                            )
                        } else if (next.traktAccessToken != base.traktAccessToken) {
                            next = next.copy(traktRefreshToken = "")
                        }
                        changedCount += listOf(
                            next.simklAccessToken != beforeTokens.simklAccessToken,
                            next.simklRefreshToken != beforeTokens.simklRefreshToken,
                            next.traktAccessToken != beforeTokens.traktAccessToken,
                            next.traktRefreshToken != beforeTokens.traktRefreshToken,
                        ).count { it }
                        updatedPrefs = next
                        next
                    }
                }
                if (saved.isFailure) {
                    return if (ajax) {
                        respond(Response.Status.INTERNAL_ERROR, "application/json; charset=utf-8", """{"ok":false,"error":"save_failed"}""")
                    } else {
                        respond(Response.Status.INTERNAL_ERROR, "text/plain", "failed to save settings")
                    }
                }
                val finalPrefs = updatedPrefs ?: current()
                if (ajax) {
                    respond(
                        Response.Status.OK,
                        "application/json; charset=utf-8",
                        """{"ok":true,"updated":$changedCount,"collections":${finalPrefs.collectionsEnabled},"configured":${configuredJson(finalPrefs)}}""",
                    )
                } else {
                    respond(Response.Status.OK, "text/html; charset=utf-8", success(changedCount))
                }
            }
            else -> respond(Response.Status.METHOD_NOT_ALLOWED, "text/plain", "method not allowed")
        }
    }

    private fun field(spec: FieldSpec, configured: Boolean): String {
        val id = "f_${spec.key}"
        val ph = if (configured) SAVED_PLACEHOLDER else spec.placeholder
        val badge = if (configured) {
            """<span class="badge ok" data-badge-for="${spec.key}">Configured</span>"""
        } else {
            """<span class="badge" data-badge-for="${spec.key}"></span>"""
        }
        val clearBtn = """<button type="button" class="mini-btn clear-btn${if (configured) "" else " hide"}" data-clear-for="${spec.key}" aria-pressed="false" title="${WebUi.SETUP_CLEAR_SAVED_TITLE}">${WebUi.SETUP_CLEAR_ACTION}</button>"""
        val eyeBtn = if (spec.secret) {
            """<button type="button" class="eye-btn" data-eye-for="$id" aria-label="${WebUi.SETUP_SHOW_HIDE_LABEL}" aria-pressed="false" title="${WebUi.SETUP_SHOW_HIDE_TITLE}"><svg viewBox="0 0 24 24"><path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7-10-7-10-7z"></path><circle cx="12" cy="12" r="3"></circle></svg></button>"""
        } else ""
        val inputType = when {
            spec.secret -> "password"
            spec.url -> "url"
            else -> "text"
        }
        val urlAttr = if (spec.url) """ data-url="1"""" else ""
        val phAttr = WebUi.esc(ph)
        val defaultPhAttr = WebUi.esc(spec.placeholder)
        val control = if (spec.multiline) {
            """<textarea id="$id" name="${spec.key}" rows="3" placeholder="$phAttr" data-placeholder="$defaultPhAttr" autocomplete="off" autocapitalize="off" spellcheck="false" data-configured="${if (configured) "1" else "0"}"></textarea>"""
        } else {
            """<input id="$id" name="${spec.key}" type="$inputType" placeholder="$phAttr" data-placeholder="$defaultPhAttr" autocomplete="off" autocapitalize="off" spellcheck="false"$urlAttr data-configured="${if (configured) "1" else "0"}">"""
        }
        val hintHtml = if (spec.hint.isNotBlank()) """<div class="hint">${WebUi.esc(spec.hint)}</div>""" else ""
        val searchAttr = WebUi.esc("${spec.label} ${spec.key} ${spec.keywords}".lowercase())
        val cls = if (spec.span2) "field span-2" else "field"
        return """
        <div class="$cls" data-field="${spec.key}" data-search="$searchAttr">
          <div class="flabel">
            <label for="$id">${WebUi.esc(spec.label)}</label>
            <div class="fmeta">$badge$clearBtn</div>
          </div>
          <div class="inwrap${if (spec.secret) " has-eye" else ""}">
            $control
            $eyeBtn
          </div>
          <input type="hidden" name="clear_${spec.key}" value="0" data-clear-input="${spec.key}">
          <div class="field-msg" data-msg-for="${spec.key}"></div>
          $hintHtml
        </div>
        """.trimIndent()
    }

    private fun section(
        spec: SectionSpec,
        configuredCount: Int,
        totalCount: Int,
        body: String,
    ): String {
        val countCls = if (configuredCount > 0) "sec-count ok" else "sec-count"
        return """
        <details class="card sec-card" id="sec-${spec.id}" data-section="${spec.id}" open>
          <summary class="sec-sum">
            <div class="sec-left">
              <span class="sec-ico" aria-hidden="true">${spec.iconSvg}</span>
              <div>
                <h2>${WebUi.esc(spec.title)}</h2>
                <p class="sec-sub">${WebUi.esc(spec.subtitle)}</p>
              </div>
            </div>
            <div class="sec-right">
              <span class="$countCls" data-sec-count="${spec.id}">$configuredCount / $totalCount set</span>
              <svg class="chev" viewBox="0 0 24 24" aria-hidden="true"><path d="M6 9l6 6 6-6"></path></svg>
            </div>
          </summary>
          <div class="sec-body">
            <div class="grid">$body</div>
          </div>
        </details>
        """.trimIndent()
    }

    internal fun page(badPin: Boolean = false, lockedSec: Int = 0): String {
        val p = current()
        // A GET has not presented the PIN, so the form renders with no configured
        // state at all: badges, counts and saved placeholders would tell anyone on
        // the LAN which services this household runs. A successful POST refreshes
        // the real state client-side through its "configured" JSON.
        val cfg = FIELDS.associateTo(LinkedHashMap(FIELDS.size)) { it.key to false }
        fun isSet(k: String): Boolean = cfg[k] == true

        val totalConfigured = cfg.values.count { it }
        val totalFields = cfg.size
        val checkedAttr = if (p.collectionsEnabled) " checked" else ""

        val initialBanner = when {
            lockedSec > 0 -> """<div class="banner err" id="banner" role="alert">Too many wrong PIN attempts. Please wait ${lockedSec}s before trying again.</div>"""
            badPin -> """<div class="banner err" id="banner" role="alert">Wrong PIN. Check the 4-digit PIN shown on your TV and try again.</div>"""
            else -> """<div class="banner hide" id="banner" role="status" aria-live="polite"></div>"""
        }

        val sectionsHtml = SECTIONS.joinToString("\n\n") { sec ->
            val secFields = FIELDS.filter { it.section == sec.id }
            section(
                spec = sec,
                configuredCount = secFields.count { isSet(it.key) },
                totalCount = secFields.size,
                body = secFields.joinToString("\n") { field(it, isSet(it.key)) },
            )
        }
        val sectionKeysJs = SECTIONS.joinToString(",\n") { sec ->
            val keys = FIELDS.filter { it.section == sec.id }.joinToString(",") { "'${it.key}'" }
            "            ${sec.id}: [$keys]"
        }
        val statDotClass = if (totalConfigured > 0) "stat-dot ok" else "stat-dot"

        val metaColor = WebUi.metaColor()
        val themeCss = WebUi.baseCss()

        return """
        <!doctype html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
        <meta name="theme-color" content="$metaColor">
        <title>AUSSIE Setup</title>
        <style>
        $themeCss
        :root{
          --radius-lg:20px;
          --radius-md:12px;
        }
        *,*::before,*::after{box-sizing:border-box}
        html{scroll-behavior:smooth}
        body{
          margin:0;
          min-height:100vh;
          min-height:100dvh;
          background:
            radial-gradient(circle at 14% 0%,rgba(var(--accent-rgb),var(--glow-a)),transparent 420px) no-repeat,
            var(--bg);
          color:var(--ink);
          font-family:${WebUi.FONT_SANS};
          line-height:1.45;
          -webkit-font-smoothing:antialiased;
          padding:max(18px,env(safe-area-inset-top)) max(14px,env(safe-area-inset-right)) calc(108px + env(safe-area-inset-bottom)) max(14px,env(safe-area-inset-left));
          transition:background-color .22s ease,color .22s ease;
        }
        .wrap{width:100%;max-width:780px;margin:0 auto;display:flex;flex-direction:column;gap:16px}
        .hero{
          display:flex;align-items:flex-start;justify-content:space-between;gap:14px;flex-wrap:wrap;
          padding:4px 2px 2px;
        }
        .hero-brand{display:flex;align-items:center;gap:12px;min-width:0;flex:1 1 320px}
        .hero-actions{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
        .logo{
          width:44px;height:44px;border-radius:13px;flex-shrink:0;
          display:grid;place-items:center;
          background:linear-gradient(135deg,rgba(var(--accent-rgb),.26),rgba(var(--panel-hi-rgb),.92));
          border:1px solid rgba(var(--accent-rgb),.46);color:var(--accent);
          box-shadow:0 8px 22px rgba(0,0,0,.32),inset 0 1px 0 rgba(255,255,255,.14);
        }
        .hero h1{margin:0;font-size:22px;font-weight:700;letter-spacing:.03em;color:var(--cream);line-height:1.15}
        .hero p{margin:4px 0 0;font-size:13px;color:var(--muted);max-width:540px}
        .stat-pill{
          display:inline-flex;align-items:center;gap:7px;
          height:34px;padding:0 12px;border-radius:999px;
          background:var(--panel);border:1px solid var(--border);
          font-size:12px;font-weight:600;color:var(--ink-2);
          font-variant-numeric:tabular-nums;white-space:nowrap;
        }
        .stat-dot{width:8px;height:8px;border-radius:50%;background:var(--muted)}
        .stat-dot.ok{background:var(--ok);box-shadow:0 0 8px rgba(var(--ok-rgb),.65)}
        .card{
          background:
            linear-gradient(135deg,rgba(255,255,255,var(--spec-a)),transparent 42%),
            var(--panel);
          border:1px solid var(--border);
          border-radius:var(--radius-lg);
          box-shadow:0 14px 36px rgba(0,0,0,.32),inset 0 1px 0 rgba(255,255,255,var(--spec-a));
        }
        @supports (backdrop-filter:blur(1px)){
          .card,.dock-inner,.stat-pill{
            backdrop-filter:blur(var(--blur)) saturate(var(--sat));
            -webkit-backdrop-filter:blur(var(--blur)) saturate(var(--sat));
          }
        }
        .pin-card{
          padding:16px 18px;
          border-color:rgba(var(--accent-rgb),.38);
          background:linear-gradient(135deg,rgba(var(--accent-rgb),.12),rgba(var(--panel-rgb),var(--panel-hi-a)));
        }
        .pin-row{
          display:flex;align-items:center;justify-content:space-between;gap:14px;flex-wrap:wrap;
        }
        .pin-copy{min-width:0;flex:1 1 240px}
        .pin-copy h2{margin:0;font-size:14px;font-weight:700;letter-spacing:.1em;color:var(--accent);text-transform:uppercase}
        .pin-copy p{margin:3px 0 0;font-size:12.5px;color:var(--ink-2)}
        .pin-input-wrap{display:flex;align-items:center;gap:10px}
        #f_pin{
          width:152px;
          padding:11px 12px;
          font-size:24px;
          font-weight:700;
          font-variant-numeric:tabular-nums;
          letter-spacing:.35em;
          text-indent:.35em;
          text-align:center;
          border-radius:12px;
          border:1.5px solid rgba(var(--accent-rgb),.52);
          background:var(--input);
          color:var(--cream);
        }
        #f_pin:focus{outline:none;border-color:var(--accent);box-shadow:0 0 0 3px rgba(var(--accent-rgb),.24)}
        #f_pin.valid{border-color:var(--ok);box-shadow:0 0 0 3px rgba(var(--ok-rgb),.2)}
        .pin-state{font-size:12px;font-weight:600;color:var(--muted);min-width:68px}
        .pin-state.ok{color:var(--ok-ink)}
        .banner{
          padding:13px 16px;border-radius:14px;font-size:13.5px;font-weight:600;
          display:flex;align-items:center;justify-content:space-between;gap:12px;
        }
        .banner.err{background:var(--danger-soft);border:1px solid rgba(var(--danger-rgb),.44);color:var(--danger-ink)}
        .banner.ok{background:var(--ok-soft);border:1px solid rgba(var(--ok-rgb),.44);color:var(--ok-ink)}
        .banner.info{background:var(--accent-soft);border:1px solid rgba(var(--accent-rgb),.44);color:var(--cream)}
        .toolbar{display:flex;flex-direction:column;gap:10px}
        .search-row{display:flex;align-items:center;gap:8px}
        .search-box{position:relative;flex:1;min-width:0}
        .search-box svg{position:absolute;left:13px;top:50%;transform:translateY(-50%);color:var(--muted);pointer-events:none}
        .search-box input{
          width:100%;height:42px;padding:0 36px 0 38px;
          border-radius:12px;border:1px solid var(--border);
          background:var(--panel);color:var(--ink);font:inherit;font-size:14px;
        }
        .search-box input:focus{outline:none;border-color:var(--accent);box-shadow:0 0 0 3px rgba(var(--accent-rgb),.2)}
        .search-box input::placeholder{color:rgba(var(--muted-rgb),.7)}
        .search-clear{
          position:absolute;right:8px;top:50%;transform:translateY(-50%);
          width:26px;height:26px;border:0;border-radius:8px;background:rgba(255,255,255,.08);
          color:var(--ink-2);cursor:pointer;display:grid;place-items:center;font-size:14px;
        }
        .ghost-btn{
          height:42px;padding:0 13px;border-radius:12px;
          border:1px solid var(--border);background:var(--panel);color:var(--ink-2);
          font:inherit;font-size:12.5px;font-weight:600;cursor:pointer;white-space:nowrap;
          transition:background .15s,border-color .15s,color .15s;
        }
        .ghost-btn:hover{background:var(--panel-hi);border-color:var(--border-strong);color:var(--ink)}
        .pills{
          display:flex;align-items:center;gap:7px;overflow-x:auto;padding-bottom:2px;
          scrollbar-width:none;
        }
        .pills::-webkit-scrollbar{display:none}
        .jump{
          flex-shrink:0;padding:6px 12px;border-radius:999px;
          border:1px solid var(--border);background:var(--panel);
          color:var(--muted);font-size:12px;font-weight:600;text-decoration:none;
          transition:background .14s,color .14s,border-color .14s;
        }
        .jump:hover{background:var(--panel-hi);color:var(--cream);border-color:var(--border-strong)}
        form{display:flex;flex-direction:column;gap:14px}
        .sec-card{overflow:hidden;scroll-margin-top:16px}
        #sec-collections,#sec-pin{scroll-margin-top:16px}
        .sec-sum{
          list-style:none;cursor:pointer;
          display:flex;align-items:center;justify-content:space-between;gap:12px;
          padding:15px 18px;
          transition:background .14s;
        }
        .sec-sum::-webkit-details-marker{display:none}
        .sec-sum:hover{background:rgba(255,255,255,.025)}
        .sec-left{display:flex;align-items:center;gap:12px;min-width:0}
        .sec-ico{
          width:36px;height:36px;border-radius:10px;flex-shrink:0;
          display:grid;place-items:center;
          background:rgba(var(--accent-rgb),.10);border:1px solid rgba(var(--accent-rgb),.24);color:var(--accent);
        }
        .sec-left h2{margin:0;font-size:15px;font-weight:700;color:var(--cream);letter-spacing:.02em}
        .sec-sub{margin:2px 0 0;font-size:12px;color:var(--muted)}
        .sec-right{display:flex;align-items:center;gap:10px;flex-shrink:0}
        .sec-count{
          padding:4px 9px;border-radius:999px;font-size:11px;font-weight:600;
          background:rgba(255,255,255,.05);border:1px solid var(--border);color:var(--muted);
          font-variant-numeric:tabular-nums;white-space:nowrap;
        }
        .sec-count.ok{background:var(--ok-soft);border-color:rgba(var(--ok-rgb),.34);color:var(--ok-ink)}
        .chev{color:var(--muted);transition:transform .18s ease}
        details[open] > .sec-sum .chev{transform:rotate(180deg)}
        .sec-body{
          padding:4px 18px 18px;
          border-top:1px solid rgba(255,255,255,.06);
        }
        .grid{
          display:grid;
          grid-template-columns:repeat(2,minmax(0,1fr));
          gap:14px 16px;
          padding-top:12px;
        }
        .field{min-width:0;display:flex;flex-direction:column;gap:6px}
        .span-2{grid-column:1 / -1}
        .flabel{display:flex;align-items:center;justify-content:space-between;gap:8px;min-height:20px}
        .flabel label{font-size:12.5px;font-weight:600;color:var(--ink-2);cursor:pointer;min-width:0}
        .fmeta{display:flex;align-items:center;gap:6px;flex-shrink:0}
        .badge{
          font-size:10.5px;font-weight:700;letter-spacing:.04em;
          padding:2px 7px;border-radius:999px;white-space:nowrap;
        }
        .badge:empty{display:none}
        .badge.ok{background:var(--ok-soft);color:var(--ok-ink);border:1px solid rgba(var(--ok-rgb),.3)}
        .badge.mod{background:var(--accent-soft);color:var(--accent);border:1px solid rgba(var(--accent-rgb),.38)}
        .badge.clr{background:var(--danger-soft);color:var(--danger-ink);border:1px solid rgba(var(--danger-rgb),.38)}
        .mini-btn{
          border:1px solid var(--border);background:rgba(255,255,255,.04);color:var(--muted);
          border-radius:7px;padding:2px 7px;font:inherit;font-size:11px;font-weight:600;cursor:pointer;
          transition:background .14s,color .14s,border-color .14s;
        }
        .mini-btn:hover{background:var(--danger-soft);border-color:rgba(var(--danger-rgb),.44);color:var(--danger-ink)}
        .mini-btn.active{background:var(--danger-soft);border-color:rgba(var(--danger-rgb),.48);color:var(--danger-ink)}
        .inwrap{position:relative;width:100%}
        .field input[type="text"],
        .field input[type="password"],
        .field input[type="url"],
        .field textarea{
          width:100%;
          padding:11px 12px;
          border:1px solid var(--border);
          background:var(--input);
          color:var(--ink);
          border-radius:var(--radius-md);
          font:inherit;
          font-size:14px;
          transition:border-color .15s,box-shadow .15s,background .15s;
        }
        .field textarea{
          font-family:${WebUi.FONT_MONO};
          font-size:12.5px;line-height:1.5;resize:vertical;min-height:84px;
        }
        .json-lbl{font-size:12.5px;font-weight:600;color:var(--ink-2)}
        .json-btn{height:38px}
        .inwrap.has-eye input{padding-right:42px}
        .field input:focus,.field textarea:focus{
          outline:none;border-color:var(--accent);
          box-shadow:0 0 0 3px rgba(var(--accent-rgb),.2);
          background:rgba(var(--bg-rgb),.94);
        }
        .field input::placeholder,.field textarea::placeholder{color:rgba(var(--muted-rgb),.52)}
        .field.marked-clear input,.field.marked-clear textarea{
          border-color:rgba(var(--danger-rgb),.48);opacity:.65;
        }
        .eye-btn{
          position:absolute;right:6px;top:50%;transform:translateY(-50%);
          width:32px;height:32px;border:0;border-radius:9px;
          background:transparent;color:var(--muted);cursor:pointer;
          display:grid;place-items:center;
          transition:background .14s,color .14s;
        }
        .eye-btn:hover{background:rgba(255,255,255,.08);color:var(--ink)}
        .eye-btn.shown{color:var(--accent)}
        .hint{font-size:11.5px;color:var(--muted)}
        .field-msg{font-size:11.5px;color:var(--accent);min-height:0}
        .field-msg:empty{display:none}
        .toggle-row{
          display:flex;align-items:center;justify-content:space-between;gap:14px;
          padding:16px 18px;cursor:pointer;
        }
        .toggle-copy h2{margin:0;font-size:15px;font-weight:700;color:var(--cream)}
        .toggle-copy p{margin:3px 0 0;font-size:12.5px;color:var(--muted)}
        .switch{position:relative;width:52px;height:30px;flex-shrink:0}
        .switch input{position:absolute;opacity:0;width:100%;height:100%;margin:0;cursor:pointer}
        .slider{
          position:absolute;inset:0;border-radius:999px;
          background:rgba(255,255,255,.14);border:1px solid var(--border-strong);
          transition:background .18s,border-color .18s;
        }
        .slider::before{
          content:"";position:absolute;left:3px;top:3px;width:22px;height:22px;border-radius:50%;
          background:var(--cream);box-shadow:0 2px 6px rgba(0,0,0,.35);
          transition:transform .18s ease;
        }
        .switch input:checked + .slider{background:var(--accent);border-color:var(--accent)}
        .switch input:checked + .slider::before{transform:translateX(22px);background:var(--accent-ink)}
        .switch input:focus-visible + .slider{outline:2px solid var(--accent);outline-offset:3px}
        .json-tools{display:flex;flex-direction:column;gap:10px;padding-top:12px}
        .json-actions{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
        .file-label{
          display:inline-flex;align-items:center;gap:6px;
          height:38px;padding:0 13px;border-radius:10px;
          border:1px solid var(--border);background:rgba(255,255,255,.05);
          color:var(--ink-2);font-size:12.5px;font-weight:600;cursor:pointer;
        }
        .file-label:hover{background:var(--panel-hi);border-color:var(--border-strong)}
        .file-label input{display:none}
        .dock{
          position:fixed;left:0;right:0;bottom:0;z-index:40;
          padding:10px max(14px,env(safe-area-inset-right)) max(12px,env(safe-area-inset-bottom)) max(14px,env(safe-area-inset-left));
          pointer-events:none;
        }
        .dock-inner{
          max-width:780px;margin:0 auto;pointer-events:auto;
          display:flex;align-items:center;justify-content:space-between;gap:12px;
          padding:11px 14px;border-radius:18px;
          background:var(--dock-bg);
          border:1px solid var(--border-strong);
          box-shadow:0 16px 40px rgba(0,0,0,.55),inset 0 1px 0 rgba(255,255,255,var(--spec-a));
        }
        .dock-info{min-width:0}
        .dock-title{font-size:13px;font-weight:700;color:var(--cream);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
        .dock-sub{font-size:11.5px;color:var(--muted);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
        .dock-btns{display:flex;align-items:center;gap:8px;flex-shrink:0}
        .btn-primary{
          height:44px;padding:0 20px;border:0;border-radius:12px;
          background:var(--accent);color:var(--accent-ink);
          font:inherit;font-size:14px;font-weight:700;letter-spacing:.03em;
          cursor:pointer;display:inline-flex;align-items:center;gap:8px;
          box-shadow:0 6px 18px rgba(var(--accent-rgb),.28);
          transition:filter .15s,transform .1s,opacity .15s;
        }
        .btn-primary:hover{filter:brightness(1.06)}
        .btn-primary:active{transform:scale(.98)}
        .btn-primary:disabled{opacity:.55;cursor:not-allowed}
        .btn-sec{
          height:44px;padding:0 14px;border-radius:12px;
          border:1px solid var(--border);background:rgba(255,255,255,.05);color:var(--ink-2);
          font:inherit;font-size:13px;font-weight:600;cursor:pointer;
          transition:background .14s,border-color .14s;
        }
        .btn-sec:hover{background:var(--panel-hi);border-color:var(--border-strong)}
        .empty-filter{
          text-align:center;padding:28px 16px;color:var(--muted);font-size:14px;
        }
        svg{width:17px;height:17px;flex-shrink:0;stroke:currentColor;fill:none;stroke-width:2;stroke-linecap:round;stroke-linejoin:round}
        .logo svg{width:22px;height:22px}
        .hide{display:none !important}
        @media (max-width:600px){
          .grid{grid-template-columns:minmax(0,1fr)}
          .hero h1{font-size:20px}
          .pin-row{flex-direction:column;align-items:stretch}
          .pin-input-wrap{justify-content:space-between}
          #f_pin{flex:1;max-width:200px}
          .sec-sum{padding:13px 14px}
          .sec-body{padding:4px 14px 16px}
          .dock-inner{padding:10px 12px}
          .btn-sec{padding:0 11px;font-size:12.5px}
          .btn-primary{padding:0 16px}
        }
        @media (prefers-reduced-motion:reduce){
          html{scroll-behavior:auto}
          *{transition:none !important;animation:none !important}
        }
        </style>
        </head>
        <body>
        <div class="wrap">
          <header class="hero">
            <div class="hero-brand">
              <div class="logo" aria-hidden="true">
                <svg viewBox="0 0 24 24"><rect x="3" y="5" width="18" height="12" rx="2.5"></rect><path d="M8 21h8M12 17v4"></path></svg>
              </div>
              <div>
                <h1>${WebUi.SETUP_TITLE}</h1>
                <p>${WebUi.SETUP_SUBTITLE}</p>
              </div>
            </div>
            <div class="hero-actions">
              <div class="stat-pill" id="overall-pill">
                <span class="$statDotClass" id="overall-dot"></span>
                <span id="overall-count">${WebUi.setupConfiguredCount(totalConfigured, totalFields)}</span>
              </div>
            </div>
          </header>

          $initialBanner

          <form method="post" id="setup-form" novalidate>
            <input type="hidden" name="aussie" value="1">

            <section class="card pin-card" id="sec-pin">
              <div class="pin-row">
                <div class="pin-copy">
                  <h2>${WebUi.SETUP_PIN_REQUIRED}</h2>
                  <p>${WebUi.SETUP_PIN_DESC}</p>
                </div>
                <div class="pin-input-wrap">
                  <input id="f_pin" name="pin" type="tel" inputmode="numeric" pattern="[0-9]{4}" maxlength="4" autocomplete="one-time-code" required placeholder="${WebUi.SETUP_PIN_PLACEHOLDER}" aria-label="${WebUi.SETUP_PIN_LABEL}">
                  <span class="pin-state" id="pin-state">${WebUi.SETUP_PIN_DIGITS}</span>
                </div>
              </div>
            </section>

            <div class="toolbar">
              <div class="search-row">
                <div class="search-box">
                  <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="11" cy="11" r="7"></circle><path d="M21 21l-4.3-4.3"></path></svg>
                  <input id="filter-input" type="search" placeholder="${WebUi.SETUP_FILTER_PLACEHOLDER}" autocomplete="off">
                  <button type="button" class="search-clear hide" id="filter-clear" aria-label="${WebUi.SETUP_CLEAR_FILTER_LABEL}">&times;</button>
                </div>
                <button type="button" class="ghost-btn" id="toggle-all">${WebUi.SETUP_COLLAPSE_ALL}</button>
              </div>
              <nav class="pills" aria-label="${WebUi.SETUP_JUMP_TO_SECTION_LABEL}">
                <a class="jump" href="#sec-livetv">${WebUi.SETUP_JUMP_LIVETV}</a>
                <a class="jump" href="#sec-debrid">${WebUi.SETUP_JUMP_DEBRID}</a>
                <a class="jump" href="#sec-metadata">${WebUi.SETUP_JUMP_METADATA}</a>
                <a class="jump" href="#sec-integrations">${WebUi.SETUP_JUMP_INTEGRATIONS}</a>
                <a class="jump" href="#sec-ai">${WebUi.SETUP_JUMP_AI}</a>
                <a class="jump" href="#sec-sources">${WebUi.SETUP_JUMP_SOURCES}</a>
                <a class="jump" href="#sec-collections">${WebUi.SETUP_JUMP_COLLECTIONS}</a>
                <a class="jump" href="#sec-json">${WebUi.SETUP_JUMP_JSON}</a>
              </nav>
            </div>

            <div class="card empty-filter hide" id="empty-filter">${WebUi.SETUP_NO_FILTER_MATCH}</div>

            $sectionsHtml

            <section class="card" id="sec-collections" data-section="collections">
              <label class="toggle-row" for="f_collections">
                <div class="toggle-copy">
                  <h2>${WebUi.SETUP_ENABLE_COLLECTIONS}</h2>
                  <p>${WebUi.SETUP_ENABLE_COLLECTIONS_DETAIL}</p>
                </div>
                <span class="switch">
                  <input id="f_collections" type="checkbox" name="collections" value="on"$checkedAttr>
                  <span class="slider"></span>
                </span>
              </label>
            </section>

            <details class="card sec-card" id="sec-json" data-section="json">
              <summary class="sec-sum">
                <div class="sec-left">
                  <span class="sec-ico" aria-hidden="true"><svg viewBox="0 0 24 24"><path d="M8 4H6a2 2 0 0 0-2 2v4a2 2 0 0 1-2 2 2 2 0 0 1 2 2v4a2 2 0 0 0 2 2h2"></path><path d="M16 4h2a2 2 0 0 1 2 2v4a2 2 0 0 0 2 2 2 2 0 0 0-2 2v4a2 2 0 0 1-2 2h-2"></path></svg></span>
                  <div>
                    <h2>${WebUi.SETUP_JSON_IMPORT_BACKUP}</h2>
                    <p class="sec-sub">${WebUi.SETUP_JSON_SUB}</p>
                  </div>
                </div>
                <div class="sec-right">
                  <svg class="chev" viewBox="0 0 24 24" aria-hidden="true"><path d="M6 9l6 6 6-6"></path></svg>
                </div>
              </summary>
              <div class="sec-body">
                <div class="json-tools">
                  <div class="field">
                    <label for="json-paste" class="json-lbl">${WebUi.SETUP_JSON_PASTE_LABEL}</label>
                    <textarea id="json-paste" rows="3" placeholder='${WebUi.SETUP_JSON_PLACEHOLDER}' autocomplete="off" autocapitalize="off" spellcheck="false"></textarea>
                  </div>
                  <div class="json-actions">
                    <label class="file-label">
                      <svg viewBox="0 0 24 24"><path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"></path><polyline points="17 8 12 3 7 8"></polyline><line x1="12" y1="3" x2="12" y2="15"></line></svg>
                      <span>${WebUi.SETUP_JSON_LOAD_FILE}</span>
                      <input type="file" id="json-file" accept=".json,application/json,text/plain">
                    </label>
                    <button type="button" class="ghost-btn json-btn" id="json-apply">${WebUi.SETUP_JSON_FILL_FORM}</button>
                    <button type="button" class="ghost-btn json-btn" id="json-copy">${WebUi.SETUP_JSON_COPY}</button>
                  </div>
                  <div class="hint" id="json-msg">${WebUi.SETUP_JSON_HINT}</div>
                </div>
              </div>
            </details>

            <div class="dock">
              <div class="dock-inner">
                <div class="dock-info">
                  <div class="dock-title" id="dock-title">${WebUi.SETUP_NO_PENDING_CHANGES}</div>
                  <div class="dock-sub" id="dock-sub">${WebUi.SETUP_ENTER_PIN_FROM_TV_SHORT}</div>
                </div>
                <div class="dock-btns">
                  <button type="button" class="btn-sec" id="reset-btn">Reset</button>
                  <button type="submit" class="btn-primary" id="save-btn">
                    <svg viewBox="0 0 24 24"><polyline points="20 6 9 17 4 12"></polyline></svg>
                    <span id="save-label">${WebUi.SETUP_SAVE_TO_TV}</span>
                  </button>
                </div>
              </div>
            </div>
          </form>
        </div>

        <script>
        (function () {
          var form = document.getElementById('setup-form');
          var pinEl = document.getElementById('f_pin');
          var pinState = document.getElementById('pin-state');
          var banner = document.getElementById('banner');
          var filterInput = document.getElementById('filter-input');
          var filterClear = document.getElementById('filter-clear');
          var emptyFilter = document.getElementById('empty-filter');
          var toggleAllBtn = document.getElementById('toggle-all');
          var saveBtn = document.getElementById('save-btn');
          var saveLabel = document.getElementById('save-label');
          var resetBtn = document.getElementById('reset-btn');
          var dockTitle = document.getElementById('dock-title');
          var dockSub = document.getElementById('dock-sub');
          var overallCount = document.getElementById('overall-count');
          var overallDot = document.getElementById('overall-dot');
          var colCheck = document.getElementById('f_collections');
          var initialCollections = colCheck.checked;
          var initialLockedSec = $lockedSec;
          var lockTimer = null;
          var inFlight = false;
          var savedPlaceholder = '$SAVED_PLACEHOLDER';

          var SECTION_KEYS = {
$sectionKeysJs
          };

          function showBanner(kind, text) {
            banner.className = 'banner ' + kind;
            banner.textContent = text;
            banner.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
          }

          function hideBanner() {
            banner.className = 'banner hide';
            banner.textContent = '';
          }

          function getFieldControl(name) {
            return document.getElementById('f_' + name);
          }

          function remaskAllSecrets() {
            document.querySelectorAll('[data-eye-for]').forEach(function (btn) {
              var input = document.getElementById(btn.getAttribute('data-eye-for'));
              if (input) { input.type = 'password'; }
              btn.classList.remove('shown');
              btn.setAttribute('aria-pressed', 'false');
            });
          }

          function clearJsonTransient() {
            if (jsonPaste) { jsonPaste.value = ''; }
            if (jsonFile) { jsonFile.value = ''; }
          }

          function updateFieldVisual(name) {
            var ctrl = getFieldControl(name);
            if (!ctrl) { return; }
            var box = document.querySelector('[data-field="' + name + '"]');
            var badge = document.querySelector('[data-badge-for="' + name + '"]');
            var clrInput = document.querySelector('[data-clear-input="' + name + '"]');
            var clrBtn = document.querySelector('[data-clear-for="' + name + '"]');
            var msgEl = document.querySelector('[data-msg-for="' + name + '"]');
            var isConf = ctrl.getAttribute('data-configured') === '1';
            var val = ctrl.value.trim();
            var isClear = clrInput && clrInput.value === '1';

            if (val.length > 0 && isClear) {
              clrInput.value = '0';
              isClear = false;
            }
            if (box) { box.classList.toggle('marked-clear', isClear); }
            if (clrBtn) {
              clrBtn.classList.toggle('hide', !isConf);
              clrBtn.classList.toggle('active', isClear);
              clrBtn.setAttribute('aria-pressed', isClear ? 'true' : 'false');
              clrBtn.textContent = isClear ? 'Undo' : 'Clear';
            }
            if (badge) {
              if (val.length > 0) {
                badge.className = 'badge mod';
                badge.textContent = isConf ? 'Will replace' : 'New';
              } else if (isClear) {
                badge.className = 'badge clr';
                badge.textContent = 'Will clear';
              } else if (isConf) {
                badge.className = 'badge ok';
                badge.textContent = 'Configured';
              } else {
                badge.className = 'badge';
                badge.textContent = '';
              }
            }
            if (msgEl) {
              if (ctrl.getAttribute('data-url') === '1' && val.length > 0 && !/^https?:\/\//i.test(val)) {
                msgEl.textContent = 'Tip: include http:// or https:// at the start.';
              } else {
                msgEl.textContent = '';
              }
            }
          }

          function updateSummary() {
            var pinClean = pinEl.value.replace(/\D/g, '').slice(0, 4);
            if (pinEl.value !== pinClean) { pinEl.value = pinClean; }
            var pinOk = pinClean.length === 4;
            pinEl.classList.toggle('valid', pinOk);
            pinState.textContent = pinOk ? 'PIN ready' : (4 - pinClean.length) + ' left';
            pinState.className = 'pin-state' + (pinOk ? ' ok' : '');

            var edits = 0;
            var clears = 0;
            document.querySelectorAll('[data-field]').forEach(function (wrap) {
              var name = wrap.getAttribute('data-field');
              var ctrl = getFieldControl(name);
              var clr = document.querySelector('[data-clear-input="' + name + '"]');
              if (ctrl && ctrl.value.trim().length > 0) { edits++; }
              else if (clr && clr.value === '1') { clears++; }
            });
            var colChanged = colCheck.checked !== initialCollections ? 1 : 0;
            var total = edits + clears + colChanged;

            if (total === 0) {
              dockTitle.textContent = '${WebUi.SETUP_NO_PENDING_CHANGES}';
            } else {
              var parts = [];
              if (edits > 0) { parts.push(edits + '${WebUi.SETUP_UPDATED_SUFFIX}'); }
              if (clears > 0) { parts.push(clears + '${WebUi.SETUP_CLEARED_SUFFIX}'); }
              if (colChanged > 0) { parts.push('${WebUi.SETUP_COLLECTIONS_PREFIX}' + (colCheck.checked ? '${WebUi.SETUP_ON}' : '${WebUi.SETUP_OFF}')); }
              dockTitle.textContent = parts.join(' · ');
            }
            dockSub.textContent = pinOk ? '${WebUi.SETUP_READY_TO_SAVE}' : '${WebUi.SETUP_ENTER_PIN_FROM_TV}';
          }

          function syncToggleAllLabel() {
            var cards = Array.prototype.slice.call(document.querySelectorAll('.sec-card')).filter(function (d) {
              return d.getAttribute('data-section') !== 'json';
            });
            allOpen = cards.length > 0 && cards.every(function (d) { return d.open; });
            toggleAllBtn.textContent = allOpen ? '${WebUi.SETUP_COLLAPSE_ALL}' : '${WebUi.SETUP_EXPAND_ALL}';
          }

          function refreshConfiguredCounts(cfg) {
            var allTotal = 0;
            var allSet = 0;
            Object.keys(SECTION_KEYS).forEach(function (sec) {
              var keys = SECTION_KEYS[sec];
              var set = 0;
              keys.forEach(function (k) {
                allTotal++;
                var isConf = !!cfg[k];
                if (isConf) { set++; allSet++; }
                var ctrl = getFieldControl(k);
                if (ctrl) {
                  ctrl.setAttribute('data-configured', isConf ? '1' : '0');
                  ctrl.placeholder = isConf ? savedPlaceholder : (ctrl.getAttribute('data-placeholder') || '');
                  ctrl.value = '';
                }
                var clr = document.querySelector('[data-clear-input="' + k + '"]');
                if (clr) { clr.value = '0'; }
                updateFieldVisual(k);
              });
              var pill = document.querySelector('[data-sec-count="' + sec + '"]');
              if (pill) {
                pill.textContent = set + ' / ' + keys.length + '${WebUi.SETUP_SET_SUFFIX}';
                pill.className = 'sec-count' + (set > 0 ? ' ok' : '');
              }
            });
            overallCount.textContent = allSet + ' of ' + allTotal + ' configured';
            if (overallDot) { overallDot.classList.toggle('ok', allSet > 0); }
            remaskAllSecrets();
            clearJsonTransient();
          }

          document.querySelectorAll('[data-field]').forEach(function (wrap) {
            var name = wrap.getAttribute('data-field');
            var ctrl = getFieldControl(name);
            if (ctrl) {
              ctrl.addEventListener('input', function () {
                updateFieldVisual(name);
                updateSummary();
              });
            }
            var clrBtn = document.querySelector('[data-clear-for="' + name + '"]');
            if (clrBtn) {
              clrBtn.addEventListener('click', function () {
                var clrInput = document.querySelector('[data-clear-input="' + name + '"]');
                if (!clrInput) { return; }
                var next = clrInput.value === '1' ? '0' : '1';
                clrInput.value = next;
                if (next === '1' && ctrl) { ctrl.value = ''; }
                updateFieldVisual(name);
                updateSummary();
              });
            }
          });

          document.querySelectorAll('[data-eye-for]').forEach(function (btn) {
            btn.addEventListener('click', function () {
              var input = document.getElementById(btn.getAttribute('data-eye-for'));
              if (!input) { return; }
              var showing = input.type === 'text';
              input.type = showing ? 'password' : 'text';
              btn.classList.toggle('shown', !showing);
              btn.setAttribute('aria-pressed', showing ? 'false' : 'true');
            });
          });

          pinEl.addEventListener('input', updateSummary);
          colCheck.addEventListener('change', updateSummary);

          function applyFilter() {
            var q = filterInput.value.trim().toLowerCase();
            filterClear.classList.toggle('hide', q.length === 0);
            var anyVisible = false;
            document.querySelectorAll('.sec-card').forEach(function (sec) {
              var id = sec.getAttribute('data-section');
              if (id === 'json') {
                sec.classList.toggle('hide', q.length > 0 && 'json import backup'.indexOf(q) === -1);
                if (!sec.classList.contains('hide')) { anyVisible = true; }
                return;
              }
              var fields = sec.querySelectorAll('[data-field]');
              var shown = 0;
              fields.forEach(function (f) {
                var hay = f.getAttribute('data-search') || '';
                var ok = q.length === 0 || hay.indexOf(q) !== -1;
                f.classList.toggle('hide', !ok);
                if (ok) { shown++; }
              });
              sec.classList.toggle('hide', shown === 0);
              if (shown > 0) {
                anyVisible = true;
                if (q.length > 0) { sec.open = true; }
              }
            });
            var colSec = document.getElementById('sec-collections');
            if (colSec) {
              var colMatch = q.length === 0 || 'collections enable on demand franchise'.indexOf(q) !== -1;
              colSec.classList.toggle('hide', !colMatch);
              if (colMatch) { anyVisible = true; }
            }
            emptyFilter.classList.toggle('hide', anyVisible);
            syncToggleAllLabel();
          }
          filterInput.addEventListener('input', applyFilter);
          filterClear.addEventListener('click', function () {
            filterInput.value = '';
            applyFilter();
            filterInput.focus();
          });

          var allOpen = true;
          document.querySelectorAll('.sec-card').forEach(function (d) {
            if (d.getAttribute('data-section') !== 'json') {
              d.addEventListener('toggle', syncToggleAllLabel);
            }
          });
          toggleAllBtn.addEventListener('click', function () {
            allOpen = !allOpen;
            document.querySelectorAll('.sec-card').forEach(function (d) {
              if (d.getAttribute('data-section') !== 'json') { d.open = allOpen; }
            });
            toggleAllBtn.textContent = allOpen ? '${WebUi.SETUP_COLLAPSE_ALL}' : '${WebUi.SETUP_EXPAND_ALL}';
          });

          document.querySelectorAll('.jump').forEach(function (a) {
            a.addEventListener('click', function () {
              if (filterInput.value.trim().length > 0) {
                filterInput.value = '';
                applyFilter();
              }
              var target = document.querySelector(a.getAttribute('href'));
              if (target && target.tagName === 'DETAILS') {
                target.open = true;
                syncToggleAllLabel();
              }
            });
          });

          resetBtn.addEventListener('click', function () {
            document.querySelectorAll('[data-field]').forEach(function (wrap) {
              var name = wrap.getAttribute('data-field');
              var ctrl = getFieldControl(name);
              var clr = document.querySelector('[data-clear-input="' + name + '"]');
              if (ctrl) { ctrl.value = ''; }
              if (clr) { clr.value = '0'; }
              updateFieldVisual(name);
            });
            colCheck.checked = initialCollections;
            remaskAllSecrets();
            clearJsonTransient();
            hideBanner();
            updateSummary();
          });

          var jsonPaste = document.getElementById('json-paste');
          var jsonFile = document.getElementById('json-file');
          var jsonApply = document.getElementById('json-apply');
          var jsonCopy = document.getElementById('json-copy');
          var jsonMsg = document.getElementById('json-msg');

          function applyJsonText(raw) {
            var parsed;
            try { parsed = JSON.parse(raw); } catch (_) {
              jsonMsg.textContent = 'Invalid JSON. Check quotes and brackets and try again.';
              return;
            }
            if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
              jsonMsg.textContent = 'JSON must be an object with AUSSIE setting keys.';
              return;
            }
            // Unwrap BackupStore {"settings":{...}} envelopes as well as flat config JSON.
            var source = (parsed.settings && typeof parsed.settings === 'object' && !Array.isArray(parsed.settings))
              ? parsed.settings
              : parsed;
            var filled = 0;
            Object.keys(SECTION_KEYS).forEach(function (sec) {
              SECTION_KEYS[sec].forEach(function (k) {
                if (Object.prototype.hasOwnProperty.call(source, k) && typeof source[k] === 'string' && source[k].trim().length > 0) {
                  var ctrl = getFieldControl(k);
                  if (ctrl) {
                    ctrl.value = source[k].trim();
                    updateFieldVisual(k);
                    filled++;
                  }
                }
              });
            });
            var colVal = typeof source.collectionsEnabled === 'boolean'
              ? source.collectionsEnabled
              : (typeof source.collections === 'boolean' ? source.collections : null);
            if (colVal !== null) {
              colCheck.checked = colVal;
              filled++;
            }
            updateSummary();
            jsonMsg.textContent = filled > 0
              ? 'Filled ' + filled + ' field(s) from JSON. Review above and press Save to TV.'
              : 'No matching non-empty AUSSIE fields found in that JSON.';
          }

          jsonApply.addEventListener('click', function () { applyJsonText(jsonPaste.value); });
          jsonFile.addEventListener('change', function () {
            var f = jsonFile.files && jsonFile.files[0];
            if (!f) { return; }
            if (f.size > 512 * 1024) {
              jsonMsg.textContent = 'File is too large (max 512 KB).';
              jsonFile.value = '';
              return;
            }
            var reader = new FileReader();
            reader.onload = function () {
              jsonPaste.value = String(reader.result || '');
              applyJsonText(jsonPaste.value);
              jsonFile.value = '';
            };
            reader.readAsText(f);
          });
          jsonCopy.addEventListener('click', function () {
            var out = {};
            var n = 0;
            Object.keys(SECTION_KEYS).forEach(function (sec) {
              SECTION_KEYS[sec].forEach(function (k) {
                var ctrl = getFieldControl(k);
                if (ctrl && ctrl.value.trim().length > 0) {
                  out[k] = ctrl.value.trim();
                  n++;
                }
              });
            });
            out.collectionsEnabled = colCheck.checked;
            var txt = JSON.stringify(out, null, 2);
            jsonPaste.value = txt;
            if (navigator.clipboard && navigator.clipboard.writeText) {
              navigator.clipboard.writeText(txt).then(function () {
                jsonMsg.textContent = 'Copied ' + n + ' typed field(s) as JSON.';
              }).catch(function () {
                jsonMsg.textContent = 'Generated JSON in the box above (' + n + ' field(s)).';
              });
            } else {
              jsonMsg.textContent = 'Generated JSON in the box above (' + n + ' field(s)).';
            }
          });

          function startLockTimer(sec) {
            if (lockTimer) { clearInterval(lockTimer); lockTimer = null; }
            var left = Math.max(1, parseInt(sec, 10) || 30);
            function tick() {
              if (left <= 0) {
                clearInterval(lockTimer);
                lockTimer = null;
                saveBtn.disabled = false;
                saveLabel.textContent = '${WebUi.SETUP_SAVE_TO_TV}';
                showBanner('info', '${WebUi.SETUP_LOCKOUT_CLEARED}');
                return;
              }
              saveBtn.disabled = true;
              saveLabel.textContent = 'Wait ' + left + 's';
              showBanner('err', 'Too many wrong PIN attempts. Try again in ' + left + 's. Your typed values are still preserved.');
              left -= 1;
            }
            tick();
            lockTimer = setInterval(tick, 1000);
          }

          // AJAX submit so wrong PIN never wipes typed fields
          form.addEventListener('submit', function (e) {
            e.preventDefault();
            if (inFlight || lockTimer) { return; }
            var pinClean = pinEl.value.replace(/\D/g, '').slice(0, 4);
            if (pinClean.length < 4) {
              showBanner('err', 'Enter the 4-digit PIN shown on your TV before saving.');
              pinEl.focus();
              return;
            }
            inFlight = true;
            saveBtn.disabled = true;
            saveLabel.textContent = '${WebUi.SETUP_SAVING}';
            hideBanner();

            var body = new URLSearchParams(new FormData(form)).toString();
            fetch('/', {
              method: 'POST',
              headers: {
                'Content-Type': 'application/x-www-form-urlencoded',
                'X-Requested-With': 'fetch',
                'Accept': 'application/json'
              },
              body: body
            }).then(function (r) {
              return r.json().catch(function () { return { ok: false, error: 'bad_response' }; }).then(function (data) {
                return { status: r.status, ok: r.ok, data: data };
              });
            }).then(function (res) {
              inFlight = false;
              saveBtn.disabled = false;
              saveLabel.textContent = '${WebUi.SETUP_SAVE_TO_TV}';
              if (res.ok && res.data && res.data.ok) {
                if (typeof res.data.collections === 'boolean') {
                  initialCollections = res.data.collections;
                  colCheck.checked = res.data.collections;
                }
                if (res.data.configured) {
                  refreshConfiguredCounts(res.data.configured);
                }
                updateSummary();
                var n = res.data.updated || 0;
                showBanner('ok', n > 0
                  ? 'Saved ' + n + ' setting change(s) to AUSSIE on your TV.'
                  : 'Connected and verified. No settings changed.');
              } else if (res.data && res.data.error === 'locked') {
                startLockTimer(res.data.retryAfter || 30);
              } else if (res.data && res.data.error === 'bad_pin') {
                var left = res.data.attemptsLeft;
                var extra = left ? ' (' + left + ' attempt' + (left === 1 ? '' : 's') + ' left)' : '';
                showBanner('err', 'Wrong PIN' + extra + '. Check your TV screen — all your typed fields are still intact.');
                pinEl.focus();
                pinEl.select();
              } else {
                showBanner('err', 'Could not save settings to AUSSIE. Make sure Quick Setup is still open on the TV.');
              }
            }).catch(function () {
              inFlight = false;
              saveBtn.disabled = false;
              saveLabel.textContent = '${WebUi.SETUP_SAVE_TO_TV}';
              showBanner('err', 'Connection lost. Check that your phone is on the same Wi-Fi network as the TV.');
            });
          });

          if (initialLockedSec > 0) { startLockTimer(initialLockedSec); }
          updateSummary();
        })();
        </script>
        </body>
        </html>
        """.trimIndent()
    }

    internal fun success(updated: Int = 0): String {
        val p = current()
        val metaColor = WebUi.metaColor()
        val baseCss = WebUi.baseCss()
        val summary = if (updated > 0) {
            "Saved $updated setting change${if (updated == 1) "" else "s"} to AUSSIE on your TV."
        } else {
            "Your settings have been saved to AUSSIE on your TV."
        }
        return """
        <!doctype html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
        <meta name="theme-color" content="$metaColor">
        <title>AUSSIE Setup — Saved</title>
        <style>
        $baseCss
        *,*::before,*::after{box-sizing:border-box}
        body{
          margin:0;min-height:100vh;min-height:100dvh;padding:24px;
          background:
            radial-gradient(circle at 50% 10%,rgba(var(--ok-rgb),.18),transparent 48%) no-repeat,
            var(--bg);
          color:var(--ink);
          font-family:${WebUi.FONT_SANS};
          display:grid;place-items:center;
        }
        .card{
          width:100%;max-width:420px;text-align:center;
          padding:32px 26px;border-radius:22px;
          background:
            linear-gradient(135deg,rgba(255,255,255,var(--spec-a)),transparent 48%),
            var(--panel);
          border:1px solid rgba(var(--ok-rgb),.36);
          box-shadow:0 20px 50px rgba(0,0,0,.5),inset 0 1px 0 rgba(255,255,255,var(--spec-a));
        }
        @supports (backdrop-filter:blur(1px)){
          .card{backdrop-filter:blur(var(--blur)) saturate(var(--sat));-webkit-backdrop-filter:blur(var(--blur)) saturate(var(--sat))}
        }
        .ico{
          width:58px;height:58px;margin:0 auto 16px;border-radius:50%;
          display:grid;place-items:center;
          background:var(--ok-soft);border:1.5px solid rgba(var(--ok-rgb),.52);color:var(--ok);
        }
        h1{margin:0 0 8px;font-size:22px;color:var(--cream)}
        p{margin:0 0 22px;font-size:14px;line-height:1.5;color:var(--muted)}
        a.btn{
          display:inline-flex;align-items:center;justify-content:center;
          height:44px;padding:0 22px;border-radius:12px;
          background:var(--accent);color:var(--accent-ink);font-weight:700;font-size:14px;
          text-decoration:none;
          box-shadow:0 6px 18px rgba(var(--accent-rgb),.26);
        }
        a.btn:hover{filter:brightness(1.06)}
        </style>
        </head>
        <body>
        <main class="card">
          <div class="ico" aria-hidden="true">
            <svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"><polyline points="20 6 9 17 4 12"></polyline></svg>
          </div>
          <h1>Saved to TV</h1>
          <p>${WebUi.esc(summary)} You may now close this tab or go back to edit more settings.</p>
          <a class="btn" href="/">Edit settings</a>
        </main>
        </body>
        </html>
        """.trimIndent()
    }

    private data class SectionSpec(
        val id: String,
        val title: String,
        val subtitle: String,
        val iconSvg: String,
    )

    private data class FieldSpec(
        val key: String,
        val section: String,
        val label: String,
        val placeholder: String,
        val secret: Boolean = false,
        val url: Boolean = false,
        val multiline: Boolean = false,
        val span2: Boolean = false,
        val hint: String = "",
        val keywords: String = "",
        val get: (Prefs) -> String,
        val set: (Prefs, String) -> Prefs,
    )

    companion object {
        private const val MAX_POST_BYTES = 128 * 1024L
        private const val MAX_FAILURES = 5
        private const val LOCKOUT_MS = 30_000L
        private const val LOCKOUT_NS = LOCKOUT_MS * 1_000_000L
        private const val SAVED_PLACEHOLDER = "Saved on TV - enter new value to replace"

        private val SECTIONS: List<SectionSpec> = listOf(
            SectionSpec(
                id = "livetv",
                title = "Live TV & IPTV",
                subtitle = "M3U playlists, Xtream Codes, and Stalker portals",
                iconSvg = """<svg viewBox="0 0 24 24"><rect x="2" y="5" width="20" height="14" rx="2.5"></rect><path d="M8 21h8M12 19v2"></path></svg>""",
            ),
            SectionSpec(
                id = "debrid",
                title = "Debrid Services",
                subtitle = "Cached high-bitrate streaming providers",
                iconSvg = """<svg viewBox="0 0 24 24"><path d="M13 2L3 14h7l-1 8 10-12h-7l1-8z"></path></svg>""",
            ),
            SectionSpec(
                id = "metadata",
                title = "Metadata & Trackers",
                subtitle = "Artwork, catalogues, and watch-history sync",
                iconSvg = """<svg viewBox="0 0 24 24"><rect x="3" y="4" width="18" height="16" rx="2"></rect><path d="M7 4v16M17 4v16M3 10h4M17 10h4M3 14h4M17 14h4"></path></svg>""",
            ),
            SectionSpec(
                id = "integrations",
                title = "Posters & Extra Integrations",
                subtitle = "Rating posters, lists, and companion metadata feeds",
                iconSvg = """<svg viewBox="0 0 24 24"><polygon points="12 2 15.1 8.3 22 9.3 17 14.1 18.2 21 12 17.8 5.8 21 7 14.1 2 9.3 8.9 8.3 12 2"></polygon></svg>""",
            ),
            SectionSpec(
                id = "ai",
                title = "AI & Custom LLM",
                subtitle = "Natural-language search and recommendations",
                iconSvg = """<svg viewBox="0 0 24 24"><path d="M12 3l2.2 5.8L20 11l-5.8 2.2L12 19l-2.2-5.8L4 11l5.8-2.2L12 3z"></path></svg>""",
            ),
            SectionSpec(
                id = "sources",
                title = "Stream Sources",
                subtitle = "Stremio-compatible addons and Prowlarr indexers",
                iconSvg = """<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="9"></circle><path d="M3.6 9h16.8M3.6 15h16.8M12 3a14 14 0 0 1 0 18M12 3a14 14 0 0 0 0 18"></path></svg>""",
            ),
        )

        private val FIELDS: List<FieldSpec> = listOf(
            FieldSpec("m3u", "livetv", "M3U playlist URL", "https://provider.example/playlist.m3u8", url = true, span2 = true, keywords = "iptv live tv playlist m3u8", get = { it.m3uUrl }, set = { p, v -> p.copy(m3uUrl = v) }),
            FieldSpec("xthost", "livetv", "Xtream server URL", "http://panel.example:8080", url = true, keywords = "iptv xtream host server", get = { it.xtreamHost }, set = { p, v -> p.copy(xtreamHost = v) }),
            FieldSpec("xtuser", "livetv", "Xtream username", "Username", keywords = "iptv xtream login", get = { it.xtreamUser }, set = { p, v -> p.copy(xtreamUser = v) }),
            FieldSpec("xtpass", "livetv", "Xtream password", "Password", secret = true, span2 = true, keywords = "iptv xtream login", get = { it.xtreamPass }, set = { p, v -> p.copy(xtreamPass = v) }),
            FieldSpec("stalkerUrl", "livetv", "Stalker portal URL", "http://portal.example/c/", url = true, span2 = true, keywords = "iptv stalker mag ministra portal", get = { it.stalkerUrl }, set = { p, v -> p.copy(stalkerUrl = v) }),
            FieldSpec("stalkerMac", "livetv", "Stalker MAC address", "00:1A:79:00:00:00", secret = true, hint = "MAC registered with your portal", keywords = "iptv stalker mag mac", get = { it.stalkerMac }, set = { p, v -> p.copy(stalkerMac = v) }),
            FieldSpec("stalkerModel", "livetv", "Stalker box model", "MAG250 (default if blank)", keywords = "iptv stalker mag model", get = { it.stalkerModel }, set = { p, v -> p.copy(stalkerModel = v) }),
            FieldSpec("rd", "debrid", "Real-Debrid API key", "API token from real-debrid.com/apitoken", secret = true, span2 = true, keywords = "debrid realdebrid rd", get = { it.rdKey }, set = { p, v -> p.copy(rdKey = v) }),
            FieldSpec("tb", "debrid", "TorBox API key", "API key from torbox.app", secret = true, keywords = "debrid torbox tb", get = { it.tbKey }, set = { p, v -> p.copy(tbKey = v) }),
            FieldSpec("pm", "debrid", "Premiumize API key", "API key from premiumize.me", secret = true, keywords = "debrid premiumize pm", get = { it.pmKey }, set = { p, v -> p.copy(pmKey = v) }),
            FieldSpec("tmdb", "metadata", "TMDB API key (v3)", "32-character v3 API key", secret = true, keywords = "movie tv metadata", get = { it.tmdbKey }, set = { p, v -> p.copy(tmdbKey = v) }),
            FieldSpec("tmdbToken", "metadata", "TMDB read access token (v4)", "Bearer token (preferred when set)", secret = true, keywords = "movie tv metadata", get = { it.tmdbToken }, set = { p, v -> p.copy(tmdbToken = v) }),
            FieldSpec("fanart", "metadata", "fanart.tv API key", "Personal API key", secret = true, keywords = "logos clearart posters", get = { it.fanartKey }, set = { p, v -> p.copy(fanartKey = v) }),
            FieldSpec("tvdb", "metadata", "TheTVDB API key (v4)", "v4 project API key", secret = true, keywords = "series episodes tv", get = { it.tvdbKey }, set = { p, v -> p.copy(tvdbKey = v) }),
            FieldSpec("traktId", "metadata", "Trakt client ID", "Client ID", keywords = "trakt sync scrobble", get = { it.traktClientId }, set = { p, v -> p.copy(traktClientId = v) }),
            FieldSpec("traktSecret", "metadata", "Trakt client secret", "Client secret", secret = true, keywords = "trakt sync scrobble", get = { it.traktClientSecret }, set = { p, v -> p.copy(traktClientSecret = v) }),
            FieldSpec("traktToken", "metadata", "Trakt access token", "OAuth access token", secret = true, keywords = "trakt sync scrobble", get = { it.traktAccessToken }, set = { p, v -> p.copy(traktAccessToken = v) }),
            FieldSpec("simklId", "metadata", "Simkl client ID", "Client ID from simkl.com/settings/developer", keywords = "simkl anime sync", get = { it.simklClientId }, set = { p, v -> p.copy(simklClientId = v) }),
            FieldSpec("rpdb", "integrations", "RPDB API key", "RatingPosterDB key", secret = true, keywords = "rating posters", get = { it.rpdbKey }, set = { p, v -> p.copy(rpdbKey = v) }),
            FieldSpec("topposters", "integrations", "TOP Posters API key", "TOP Posters key", secret = true, keywords = "posters ratings", get = { it.topPostersKey }, set = { p, v -> p.copy(topPostersKey = v) }),
            FieldSpec("mdblist", "integrations", "MDBList API key", "MDBList API key", secret = true, keywords = "lists ratings", get = { it.mdblistKey }, set = { p, v -> p.copy(mdblistKey = v) }),
            FieldSpec("publicmetadb", "integrations", "PublicMetaDB API key", "PublicMetaDB key", secret = true, keywords = "metadata", get = { it.publicMetaDbKey }, set = { p, v -> p.copy(publicMetaDbKey = v) }),
            FieldSpec("fastcrw", "integrations", "fastCRW API key", "fastCRW key", secret = true, span2 = true, keywords = "streams", get = { it.fastCrwKey }, set = { p, v -> p.copy(fastCrwKey = v) }),
            FieldSpec("gemini", "ai", "Google Gemini API key", "AIza...", secret = true, keywords = "ai google llm", get = { it.geminiKey }, set = { p, v -> p.copy(geminiKey = v) }),
            FieldSpec("openrouter", "ai", "OpenRouter API key", "sk-or-...", secret = true, keywords = "ai openrouter llm", get = { it.openRouterKey }, set = { p, v -> p.copy(openRouterKey = v) }),
            FieldSpec("llmUrl", "ai", "Custom LLM base URL", "https://openrouter.ai/api/v1", url = true, span2 = true, keywords = "openai endpoint llm", get = { it.llmUrl }, set = { p, v -> p.copy(llmUrl = v) }),
            FieldSpec("llmKey", "ai", "Custom LLM API key", "API key", secret = true, keywords = "openai llm", get = { it.llmKey }, set = { p, v -> p.copy(llmKey = v) }),
            FieldSpec("llmModel", "ai", "Custom LLM model", "openai/gpt-4o-mini", keywords = "model gpt claude", get = { it.llmModel }, set = { p, v -> p.copy(llmModel = v) }),
            FieldSpec("scraperUrls", "sources", "Stream source templates", "https://comet.host/{config}/stream/{type}/{id}.json", multiline = true, span2 = true, hint = "One URL template per line; supports {type} and {id}, and runs beside the built-in sources.", keywords = "stremio scraper addon comet torrentio", get = { it.scraperUrls }, set = { p, v -> p.copy(scraperUrls = v) }),
            FieldSpec("prowlarrUrl", "sources", "Prowlarr server URL", "http://prowlarr:9696", url = true, keywords = "indexer prowlarr", get = { it.prowlarrUrl }, set = { p, v -> p.copy(prowlarrUrl = v) }),
            FieldSpec("prowlarrKey", "sources", "Prowlarr API key", "Settings > General in Prowlarr", secret = true, keywords = "indexer prowlarr", get = { it.prowlarrKey }, set = { p, v -> p.copy(prowlarrKey = v) }),
        )

        fun wifiIp(): String {
            return try {
                val candidates = NetworkInterface.getNetworkInterfaces()?.asSequence().orEmpty()
                    .filter { runCatching { it.isUp && !it.isLoopback && !it.isVirtual }.getOrDefault(false) }
                    .flatMap { iface ->
                        iface.inetAddresses.asSequence()
                            .filterIsInstance<Inet4Address>()
                            .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                            .map { iface.name.lowercase() to it }
                    }
                    .toList()
                // Prefer physical Wi-Fi/Ethernet LAN addresses over VPN tunnels (tun/wg/ppp).
                val preferred = candidates.firstOrNull { (name, addr) ->
                    addr.isSiteLocalAddress && (name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("en"))
                } ?: candidates.firstOrNull { (name, addr) ->
                    addr.isSiteLocalAddress && !name.startsWith("tun") && !name.startsWith("wg") && !name.startsWith("ppp")
                } ?: candidates.firstOrNull { (_, addr) -> addr.isSiteLocalAddress }
                    ?: candidates.firstOrNull()
                preferred?.second?.hostAddress ?: "127.0.0.1"
            } catch (_: Throwable) {
                "127.0.0.1"
            }
        }
    }
}
