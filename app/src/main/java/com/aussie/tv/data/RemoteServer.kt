package com.aussie.tv.data

import android.view.KeyEvent
import fi.iki.elonen.NanoHTTPD
import kotlin.math.ceil

/**
 * Phone remote. Serves one page on the LAN and accepts key presses from it.
 *
 * Every press must carry the PIN shown on the TV, so a phone on the network
 * cannot drive the launcher without reading the screen.
 */
class RemoteServer(
    private val pin: String,
    private val onKey: (Int) -> Unit,
    /** Profiles bundle for another AUSSIE box (POST /profiles, pin in body). */
    private val profiles: (() -> String)? = null,
    port: Int = PORT,
) : NanoHTTPD(port) {

    private val failedAttempts = java.util.concurrent.atomic.AtomicInteger(0)
    // Monotonic clock: a wall-clock step (NTP sync, no RTC battery) must not
    // shorten or void the brute-force lockout.
    @Volatile private var lockedUntilNs = 0L

    private fun respond(status: Response.IStatus, mime: String, body: String): Response =
        WebUi.respond(status, mime, body)

    private fun lockedResponse(nowNs: Long): Response {
        val remainSec = ceil((lockedUntilNs - nowNs).coerceAtLeast(1_000_000L) / 1_000_000.0).toInt()
        return respond(Response.Status.FORBIDDEN, "text/plain", "locked").apply {
            addHeader("Retry-After", remainSec.toString())
        }
    }

    @Synchronized
    private fun checkPin(given: String): Response? {
        val nowNs = System.nanoTime()
        if (nowNs < lockedUntilNs) {
            return lockedResponse(nowNs)
        }
        if (!java.security.MessageDigest.isEqual(
                given.toByteArray(Charsets.UTF_8),
                pin.toByteArray(Charsets.UTF_8),
            )
        ) {
            if (failedAttempts.incrementAndGet() >= 6) {
                lockedUntilNs = nowNs + 30_000_000_000L
                failedAttempts.set(0)
                return lockedResponse(nowNs)
            }
            return respond(Response.Status.FORBIDDEN, "text/plain", "bad pin")
        }
        failedAttempts.set(0)
        return null
    }

    override fun serve(session: IHTTPSession): Response = when (session.method) {
        Method.GET -> respond(Response.Status.OK, "text/html; charset=utf-8", page())
        Method.POST -> {
            if (WebUi.isCrossOrigin(session)) {
                WebUi.drainPostBody(session)
                return respond(Response.Status.FORBIDDEN, "text/plain", "forbidden")
            }
            val nowNs = System.nanoTime()
            if (nowNs < lockedUntilNs) {
                WebUi.drainPostBody(session)
                return lockedResponse(nowNs)
            }
            val form = when (val body = WebUi.readPostBody(session, MAX_POST_BYTES)) {
                is WebUi.PostBody.Form -> body.fields
                is WebUi.PostBody.Reject ->
                    return respond(body.status, "text/plain", body.code.replace('_', ' '))
            }
            val given = form["pin"].orEmpty().trim()
            if (session.uri == "/profiles") {
                val bundle = profiles
                when {
                    bundle == null -> respond(Response.Status.NOT_FOUND, "text/plain", "no profiles")
                    else -> checkPin(given) ?: respond(Response.Status.OK, "application/json", bundle())
                }
            } else if (session.uri == "/auth") {
                checkPin(given) ?: respond(Response.Status.OK, "text/plain", "ok")
            } else {
                val key = form["key"].orEmpty().trim()
                val code = KEYS[key]
                checkPin(given) ?: when {
                    code == null -> respond(Response.Status.BAD_REQUEST, "text/plain", "unknown key")
                    else -> {
                        onKey(code)
                        respond(Response.Status.OK, "text/plain", "ok")
                    }
                }
            }
        }
        else -> respond(Response.Status.METHOD_NOT_ALLOWED, "text/plain", "method not allowed")
    }

    internal fun page(): String {
        val metaColor = WebUi.metaColor()
        val themeCss = WebUi.baseCss()
        return """
        <!doctype html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
        <meta name="theme-color" content="$metaColor">
        <title>AUSSIE Remote</title>
        <style>
        $themeCss
        :root{
          --radius-lg:22px;
          --radius-md:15px;
          --radius-sm:11px;
        }
        *,*::before,*::after{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
        html{min-height:100%}
        body{
          margin:0;
          min-height:100vh;
          min-height:100dvh;
          padding:max(12px,env(safe-area-inset-top)) max(14px,env(safe-area-inset-right)) max(14px,env(safe-area-inset-bottom)) max(14px,env(safe-area-inset-left));
          background:
            radial-gradient(circle at 18% -6%,rgba(var(--accent-rgb),var(--glow-a)),transparent 46%) no-repeat,
            radial-gradient(circle at 88% 8%,rgba(var(--glow2-rgb),calc(var(--glow-a) * .82)),transparent 42%) no-repeat,
            var(--bg);
          color:var(--ink);
          font-family:${WebUi.FONT_SANS};
          display:flex;
          flex-direction:column;
          align-items:center;
          user-select:none;
          -webkit-user-select:none;
          overscroll-behavior:none;
          transition:background-color .22s ease,color .22s ease;
        }
        .shell{
          width:100%;
          max-width:420px;
          display:flex;
          flex-direction:column;
          gap:10px;
          margin:auto 0;
        }
        .topbar{
          display:flex;
          align-items:center;
          justify-content:space-between;
          gap:10px;
          padding:2px 2px 4px;
        }
        .brand{display:flex;align-items:center;gap:10px;min-width:0}
        .logo{
          width:36px;height:36px;border-radius:11px;flex-shrink:0;
          display:grid;place-items:center;
          background:linear-gradient(135deg,rgba(var(--accent-rgb),.26),rgba(var(--panel-hi-rgb),.9));
          border:1px solid rgba(var(--accent-rgb),.44);
          color:var(--accent);
          box-shadow:0 6px 18px rgba(0,0,0,.32),inset 0 1px 0 rgba(255,255,255,.15);
        }
        .brand h1{margin:0;font-size:15px;letter-spacing:.2em;color:var(--cream);font-weight:700;line-height:1.1}
        .brand .sub{margin:2px 0 0;font-size:10px;letter-spacing:.16em;color:var(--muted);font-weight:600}
        .top-actions{display:flex;align-items:center;gap:7px;flex-shrink:0}
        .pill{
          display:inline-flex;align-items:center;gap:6px;
          padding:6px 10px;border-radius:999px;
          background:var(--panel);border:1px solid var(--border);
          font-size:11px;font-weight:600;letter-spacing:.06em;color:var(--ink-2);
          white-space:nowrap;
        }
        .dot{width:7px;height:7px;border-radius:50%;background:var(--muted);flex-shrink:0;transition:background .2s,box-shadow .2s}
        .pill.ok{border-color:rgba(var(--ok-rgb),.36);background:var(--ok-soft);color:var(--ok-ink)}
        .pill.ok .dot{background:var(--ok);box-shadow:0 0 8px rgba(var(--ok-rgb),.75)}
        .pill.err{border-color:rgba(var(--danger-rgb),.38);background:var(--danger-soft);color:var(--danger-ink)}
        .pill.err .dot{background:var(--danger);box-shadow:0 0 8px rgba(var(--danger-rgb),.7)}
        .pill.warn{border-color:rgba(var(--accent-rgb),.42);background:var(--accent-soft);color:var(--accent)}
        .pill.warn .dot{background:var(--accent)}
        .icon-btn{
          width:34px;height:34px;border-radius:10px;padding:0;
          display:grid;place-items:center;
          background:var(--panel);border:1px solid var(--border);color:var(--muted);
          cursor:pointer;touch-action:manipulation;
          transition:background .14s,border-color .14s,color .14s,transform .1s;
        }
        .icon-btn:hover{background:var(--panel-hi);color:var(--ink);border-color:var(--border-strong)}
        .icon-btn.on{color:var(--accent);border-color:rgba(var(--accent-rgb),.44);background:var(--accent-soft)}
        .icon-btn:active{transform:scale(.94)}
        .card{
          background:
            linear-gradient(135deg,rgba(255,255,255,var(--spec-a)),transparent 46%),
            var(--panel);
          border:1px solid var(--border);
          border-radius:var(--radius-lg);
          padding:12px;
          box-shadow:0 14px 36px rgba(0,0,0,.36),inset 0 1px 0 rgba(255,255,255,var(--spec-a));
        }
        @supports (backdrop-filter:blur(1px)){
          .card,.pill,.icon-btn,.pinbox-card{
            backdrop-filter:blur(var(--blur)) saturate(var(--sat));
            -webkit-backdrop-filter:blur(var(--blur)) saturate(var(--sat));
          }
        }
        .seg{
          display:grid;grid-template-columns:1fr 1fr;gap:4px;
          padding:4px;border-radius:13px;
          background:rgba(var(--bg-rgb),.56);border:1px solid var(--border);
          margin-bottom:10px;
        }
        .seg button{
          height:32px;border:0;border-radius:9px;background:transparent;
          color:var(--muted);font:inherit;font-size:12px;font-weight:600;letter-spacing:.08em;
          cursor:pointer;touch-action:manipulation;
          display:inline-flex;align-items:center;justify-content:center;gap:6px;
          transition:background .16s,color .16s,box-shadow .16s;
        }
        .seg button[aria-selected="true"]{
          background:var(--panel-hi);color:var(--cream);
          box-shadow:0 4px 12px rgba(0,0,0,.28),inset 0 1px 0 rgba(255,255,255,.12);
        }
        .dpad-wrap{
          position:relative;
          display:grid;
          place-items:center;
          padding:2px 0;
        }
        .dpad-ring{
          width:100%;
          max-width:244px;
          aspect-ratio:1/1;
          border-radius:50%;
          padding:12px;
          background:radial-gradient(circle at 50% 30%,rgba(var(--panel-hi-rgb),.52),rgba(var(--bg-rgb),.76));
          border:1px solid var(--border);
          box-shadow:inset 0 2px 18px rgba(0,0,0,.45),0 8px 24px rgba(0,0,0,.25);
          display:grid;
          grid-template-columns:repeat(3,1fr);
          grid-template-rows:repeat(3,1fr);
          grid-template-areas:". up ." "left ok right" ". down .";
          gap:9px;
        }
        button.key{
          font:inherit;
          color:var(--ink);
          background:var(--btn);
          border:1px solid var(--border);
          border-radius:var(--radius-md);
          padding:0 10px;
          display:inline-flex;
          align-items:center;
          justify-content:center;
          gap:7px;
          cursor:pointer;
          touch-action:manipulation;
          position:relative;
          box-shadow:0 4px 12px rgba(0,0,0,.24),inset 0 1px 0 rgba(255,255,255,var(--spec-a));
          transition:background .11s ease,border-color .11s ease,color .11s ease,transform .09s ease,box-shadow .11s ease;
        }
        button.key:hover{background:var(--btn-hover);border-color:var(--border-strong)}
        button.key:active,button.key.pressed{
          background:var(--accent);
          color:var(--accent-ink);
          border-color:var(--accent);
          transform:scale(.95);
          box-shadow:0 0 0 3px rgba(var(--accent-rgb),.26),0 2px 8px rgba(0,0,0,.35);
        }
        button.key:focus-visible,.icon-btn:focus-visible,.seg button:focus-visible,.pinbox button:focus-visible{
          outline:2px solid var(--accent);outline-offset:2px;
        }
        .dpad-ring button.key{border-radius:18px;width:100%;height:100%;padding:0}
        .up{grid-area:up}.down{grid-area:down}.left{grid-area:left}.right{grid-area:right}
        .dpad-ring button.key.ok{
          grid-area:ok;
          border-radius:50%;
          background:linear-gradient(145deg,rgba(var(--accent-rgb),.26),rgba(var(--panel-hi-rgb),.95));
          border:1.5px solid rgba(var(--accent-rgb),.65);
          color:var(--cream);
          font-size:15px;font-weight:700;letter-spacing:.14em;
          box-shadow:0 6px 18px rgba(0,0,0,.36),inset 0 1px 0 rgba(255,255,255,.16);
        }
        .dpad-ring button.key.ok:active,.dpad-ring button.key.ok.pressed{
          background:var(--accent);
          color:var(--accent-ink);
          border-color:var(--accent);
        }
        .touchpad{
          position:relative;
          width:100%;
          height:218px;
          border-radius:18px;
          background:
            radial-gradient(circle at 50% 50%,rgba(var(--accent-rgb),.08),transparent 68%),
            radial-gradient(rgba(255,255,255,.09) 1px,transparent 1px),
            rgba(var(--bg-rgb),.74);
          background-size:100% 100%,18px 18px,100% 100%;
          border:1px solid var(--border);
          box-shadow:inset 0 2px 18px rgba(0,0,0,.46);
          touch-action:none;
          overflow:hidden;
          display:flex;
          flex-direction:column;
          align-items:center;
          justify-content:center;
          gap:6px;
          cursor:grab;
        }
        .touchpad.active{border-color:rgba(var(--accent-rgb),.54);cursor:grabbing}
        .touch-hint{
          font-size:12px;letter-spacing:.08em;color:var(--muted);font-weight:600;
          pointer-events:none;transition:opacity .18s;text-align:center;padding:0 16px;
        }
        .touch-sub{font-size:11px;color:rgba(var(--muted-rgb),.7);pointer-events:none}
        .touchpad.active .touch-hint,.touchpad.active .touch-sub{opacity:.32}
        .touch-dot{
          position:absolute;width:44px;height:44px;border-radius:50%;
          background:radial-gradient(circle,rgba(var(--accent-rgb),.44),rgba(var(--accent-rgb),0) 70%);
          border:1px solid rgba(var(--accent-rgb),.58);
          transform:translate(-50%,-50%) scale(.5);
          opacity:0;pointer-events:none;
          transition:opacity .14s,transform .14s;
        }
        .touch-dot.show{opacity:1;transform:translate(-50%,-50%) scale(1)}
        .touch-dir{
          position:absolute;top:12px;right:12px;
          padding:4px 9px;border-radius:999px;
          background:rgba(var(--accent-rgb),.2);border:1px solid rgba(var(--accent-rgb),.45);
          color:var(--accent);font-size:10px;font-weight:700;letter-spacing:.12em;
          opacity:0;pointer-events:none;transition:opacity .15s;
        }
        .touch-dir.show{opacity:1}
        .row{display:grid;grid-template-columns:1fr 1fr;gap:9px}
        .row.three{grid-template-columns:repeat(3,minmax(0,1fr))}
        .small{
          height:46px;font-size:12px;font-weight:600;letter-spacing:.09em;color:var(--ink-2);
          min-width:0;
        }
        .small span{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
        .play-btn{
          background:linear-gradient(135deg,rgba(var(--accent-rgb),.24),rgba(var(--panel-hi-rgb),.9));
          border-color:rgba(var(--accent-rgb),.46);
          color:var(--cream);
        }
        .deck{display:flex;flex-direction:column;gap:10px}
        .sec-head{
          display:flex;align-items:center;justify-content:space-between;
          font-size:10px;letter-spacing:.18em;color:var(--muted);font-weight:700;
          padding:0 2px;
        }
        .footer{
          display:flex;align-items:center;justify-content:space-between;gap:10px;
          padding:2px 4px;
        }
        .status{
          font-size:11px;letter-spacing:.1em;color:var(--muted);min-height:16px;
          font-variant-numeric:tabular-nums;
          overflow:hidden;text-overflow:ellipsis;white-space:nowrap;
        }
        .status.err{color:var(--danger-ink)}
        .status.ok{color:var(--ok-ink)}
        .kbd-hint{
          display:none;
          font-size:10px;letter-spacing:.05em;color:rgba(var(--muted-rgb),.7);
          white-space:nowrap;
        }
        @media (hover:hover){.kbd-hint{display:inline}}
        svg{width:18px;height:18px;flex-shrink:0;stroke:currentColor;fill:none;stroke-width:2.1;stroke-linecap:round;stroke-linejoin:round}
        .dpad-ring svg{width:24px;height:24px;stroke-width:2.4}
        .logo svg{width:19px;height:19px}
        .icon-btn svg{width:16px;height:16px}
        .pinbox{
          position:fixed;inset:0;z-index:50;
          background:rgba(var(--bg-rgb),.86);
          display:flex;align-items:center;justify-content:center;
          padding:20px;
        }
        .pinbox-card{
          width:100%;max-width:340px;
          background:rgba(var(--panel-rgb),.94);
          border:1px solid var(--border-strong);
          border-radius:24px;
          padding:24px 22px;
          display:flex;flex-direction:column;align-items:center;gap:14px;
          box-shadow:0 24px 60px rgba(0,0,0,.6),inset 0 1px 0 rgba(255,255,255,.1);
          text-align:center;
        }
        .pinbox-card.shake{animation:shake .34s ease}
        @keyframes shake{
          0%,100%{transform:translateX(0)}
          20%{transform:translateX(-8px)}
          45%{transform:translateX(8px)}
          70%{transform:translateX(-5px)}
          90%{transform:translateX(4px)}
        }
        .pin-title{margin:0;font-size:18px;font-weight:700;color:var(--cream);letter-spacing:.04em}
        .pin-desc{margin:0;font-size:13px;line-height:1.45;color:var(--muted)}
        .pinbox input{
          width:100%;
          font-family:inherit;
          font-size:32px;
          font-weight:700;
          font-variant-numeric:tabular-nums;
          letter-spacing:.45em;
          text-indent:.45em;
          text-align:center;
          padding:14px 12px;
          border-radius:14px;
          border:1.5px solid var(--border-strong);
          background:var(--input);
          color:var(--cream);
          outline:none;
          transition:border-color .15s,box-shadow .15s;
        }
        .pinbox input:focus{border-color:var(--accent);box-shadow:0 0 0 3px rgba(var(--accent-rgb),.24)}
        .pinbox input::placeholder{color:rgba(var(--muted-rgb),.34)}
        .pin-err{
          min-height:18px;margin:0;font-size:12px;font-weight:600;color:var(--danger-ink);
        }
        .pinbox button{
          width:100%;height:50px;border:0;border-radius:13px;
          font:inherit;font-size:14px;font-weight:700;letter-spacing:.12em;
          background:var(--accent);color:var(--accent-ink);
          cursor:pointer;touch-action:manipulation;
          transition:filter .15s,transform .1s,opacity .15s;
        }
        .pinbox button:hover{filter:brightness(1.06)}
        .pinbox button:active{transform:scale(.98)}
        .pinbox button:disabled{opacity:.55;cursor:not-allowed}
        .hide{display:none !important}
        @media (max-width:360px){
          .dpad-ring{max-width:224px;padding:10px;gap:8px}
          .small{height:44px;font-size:11px;gap:5px;padding:0 6px}
          .touchpad{height:200px}
        }
        @media (max-height:680px) and (orientation:landscape){
          .shell{gap:8px}
          .card{padding:10px}
          .dpad-ring{max-width:214px;padding:9px;gap:7px}
          .touchpad{height:186px}
          .small{height:42px}
        }
        @media (prefers-reduced-motion:reduce){
          *{transition:none !important;animation:none !important}
        }
        </style>
        </head>
        <body>
        <main class="shell">
          <header class="topbar">
            <div class="brand">
              <div class="logo" aria-hidden="true">
                <svg viewBox="0 0 24 24"><rect x="3" y="5" width="18" height="12" rx="2.5"></rect><path d="M8 21h8M12 17v4"></path></svg>
              </div>
              <div>
                <h1>AUSSIE</h1>
                <p class="sub">${WebUi.REMOTE_SUBTITLE}</p>
              </div>
            </div>
            <div class="top-actions">
              <span class="pill warn" id="conn-pill"><span class="dot"></span><span id="conn-txt">${WebUi.REMOTE_LOCKED}</span></span>
              <button type="button" class="icon-btn on" id="haptic-btn" aria-label="${WebUi.REMOTE_HAPTIC_LABEL}" title="${WebUi.REMOTE_HAPTIC_TITLE}">
                <svg viewBox="0 0 24 24"><rect x="8" y="4" width="8" height="16" rx="2"></rect><path d="M4 8v8M20 8v8"></path></svg>
              </button>
              <button type="button" class="icon-btn" id="lock-btn" aria-label="${WebUi.REMOTE_PIN_LABEL}" title="${WebUi.REMOTE_PIN_TITLE}">
                <svg viewBox="0 0 24 24"><rect x="5" y="11" width="14" height="10" rx="2"></rect><path d="M8 11V7a4 4 0 0 1 8 0v4"></path></svg>
              </button>
            </div>
          </header>

          <section class="card">
            <div class="seg" role="tablist" aria-label="${WebUi.REMOTE_NAV_MODE_LABEL}">
              <button type="button" role="tab" id="tab-dpad" aria-selected="true">
                <svg viewBox="0 0 24 24"><path d="M12 3v18M3 12h18"></path></svg>
                <span>${WebUi.REMOTE_TAB_DPAD}</span>
              </button>
              <button type="button" role="tab" id="tab-touch" aria-selected="false">
                <svg viewBox="0 0 24 24"><rect x="4" y="4" width="16" height="16" rx="3"></rect><circle cx="12" cy="12" r="2"></circle></svg>
                <span>${WebUi.REMOTE_TAB_TOUCHPAD}</span>
              </button>
            </div>

            <div class="dpad-wrap" id="dpad-view">
              <div class="dpad-ring">
                <button type="button" class="key up" data-key="up" aria-label="${WebUi.REMOTE_UP}">
                  <svg viewBox="0 0 24 24"><path d="M6 15l6-6 6 6"></path></svg>
                </button>
                <button type="button" class="key left" data-key="left" aria-label="${WebUi.REMOTE_LEFT}">
                  <svg viewBox="0 0 24 24"><path d="M15 6l-6 6 6 6"></path></svg>
                </button>
                <button type="button" class="key ok" data-key="ok" aria-label="${WebUi.REMOTE_SELECT_OK}">${WebUi.REMOTE_OK}</button>
                <button type="button" class="key right" data-key="right" aria-label="${WebUi.REMOTE_RIGHT}">
                  <svg viewBox="0 0 24 24"><path d="M9 6l6 6-6 6"></path></svg>
                </button>
                <button type="button" class="key down" data-key="down" aria-label="${WebUi.REMOTE_DOWN}">
                  <svg viewBox="0 0 24 24"><path d="M6 9l6 6 6-6"></path></svg>
                </button>
              </div>
            </div>

            <div class="touchpad hide" id="touch-view" role="application" aria-label="${WebUi.REMOTE_TOUCHPAD_LABEL}">
              <div class="touch-dot" id="touch-dot"></div>
              <div class="touch-dir" id="touch-dir">${WebUi.REMOTE_OK}</div>
              <div class="touch-hint">SWIPE TO NAVIGATE</div>
              <div class="touch-sub">Tap for OK · Drag continuously to scroll</div>
            </div>
          </section>

          <section class="row three" aria-label="${WebUi.REMOTE_SYSTEM_NAV_LABEL}">
            <button type="button" class="key small" data-key="back">
              <svg viewBox="0 0 24 24"><path d="M19 12H5M11 6l-6 6 6 6"></path></svg>
              <span>${WebUi.REMOTE_BACK}</span>
            </button>
            <button type="button" class="key small" data-key="home">
              <svg viewBox="0 0 24 24"><path d="M3 10.5L12 3l9 7.5"></path><path d="M5.5 9.5V20h13V9.5"></path></svg>
              <span>${WebUi.REMOTE_HOME}</span>
            </button>
            <button type="button" class="key small" data-key="menu">
              <svg viewBox="0 0 24 24"><path d="M4 7h16M4 12h16M4 17h16"></path></svg>
              <span>${WebUi.REMOTE_MENU}</span>
            </button>
          </section>

          <section class="row" aria-label="${WebUi.REMOTE_LIVE_TV_LABEL}">
            <button type="button" class="key small" data-key="guide">
              <svg viewBox="0 0 24 24"><rect x="3" y="4" width="18" height="16" rx="2"></rect><path d="M3 10h18M9 10v10"></path></svg>
              <span>${WebUi.REMOTE_TV_GUIDE}</span>
            </button>
            <button type="button" class="key small" data-key="last">
              <svg viewBox="0 0 24 24"><path d="M3 12a9 9 0 1 0 3-6.7L3 8"></path><path d="M3 3v5h5"></path></svg>
              <span>${WebUi.REMOTE_LAST_CH}</span>
            </button>
          </section>

          <section class="card deck" aria-label="${WebUi.REMOTE_PLAYBACK_AUDIO_LABEL}">
            <div class="sec-head">
              <span>${WebUi.REMOTE_PLAYBACK_AUDIO_TITLE}</span>
              <span class="kbd-hint">${WebUi.REMOTE_KBD_HINT}</span>
            </div>
            <div class="row three">
              <button type="button" class="key small" data-key="rw" aria-label="${WebUi.REMOTE_REWIND}">
                <svg viewBox="0 0 24 24"><polygon points="11 19 2 12 11 5 11 19"></polygon><polygon points="22 19 13 12 22 5 22 19"></polygon></svg>
                <span>${WebUi.REMOTE_RW}</span>
              </button>
              <button type="button" class="key small play-btn" data-key="play" aria-label="${WebUi.REMOTE_PLAY_PAUSE}">
                <svg viewBox="0 0 24 24"><polygon points="6 4 15 12 6 20 6 4"></polygon><path d="M18 5v14"></path></svg>
                <span>${WebUi.REMOTE_PLAY}</span>
              </button>
              <button type="button" class="key small" data-key="ff" aria-label="${WebUi.REMOTE_FAST_FORWARD}">
                <svg viewBox="0 0 24 24"><polygon points="13 19 22 12 13 5 13 19"></polygon><polygon points="2 19 11 12 2 5 2 19"></polygon></svg>
                <span>${WebUi.REMOTE_FF}</span>
              </button>
            </div>
            <div class="row three">
              <button type="button" class="key small" data-key="voldown" aria-label="${WebUi.REMOTE_VOLUME_DOWN}">
                <svg viewBox="0 0 24 24"><polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5"></polygon><path d="M15.5 9.5a4 4 0 0 1 0 5"></path></svg>
                <span>${WebUi.REMOTE_VOL_DOWN}</span>
              </button>
              <button type="button" class="key small" data-key="mute" aria-label="${WebUi.REMOTE_MUTE}">
                <svg viewBox="0 0 24 24"><polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5"></polygon><path d="M22 9l-6 6M16 9l6 6"></path></svg>
                <span>${WebUi.REMOTE_MUTE_LABEL}</span>
              </button>
              <button type="button" class="key small" data-key="volup" aria-label="${WebUi.REMOTE_VOLUME_UP}">
                <svg viewBox="0 0 24 24"><polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5"></polygon><path d="M15.5 8.5a5 5 0 0 1 0 7M19 6a9 9 0 0 1 0 12"></path></svg>
                <span>${WebUi.REMOTE_VOL_UP}</span>
              </button>
            </div>
          </section>

          <footer class="footer">
            <div class="status" id="status" role="status" aria-live="polite">${WebUi.REMOTE_STATUS_READY}</div>
            <span class="kbd-hint">${WebUi.REMOTE_FOOTER_HINT}</span>
          </footer>
        </main>

        <div class="pinbox hide" id="pinbox" role="dialog" aria-modal="true" aria-labelledby="pin-title">
          <form class="pinbox-card" id="pin-form" novalidate>
            <div class="logo" aria-hidden="true">
              <svg viewBox="0 0 24 24"><rect x="5" y="11" width="14" height="10" rx="2"></rect><path d="M8 11V7a4 4 0 0 1 8 0v4"></path></svg>
            </div>
            <h2 class="pin-title" id="pin-title">${WebUi.REMOTE_PIN_TITLE_TEXT}</h2>
            <p class="pin-desc">${WebUi.REMOTE_PIN_DESC}</p>
            <input id="pin" type="tel" inputmode="numeric" pattern="[0-9]*" maxlength="4" autocomplete="one-time-code" placeholder="${WebUi.SETUP_PIN_PLACEHOLDER}" aria-label="${WebUi.SETUP_PIN_LABEL}">
            <p class="pin-err" id="pin-err" role="alert"></p>
            <button type="submit" id="save">${WebUi.REMOTE_PIN_CONNECT}</button>
          </form>
        </div>

        <script>
        (function () {
          var box = document.getElementById('pinbox');
          var pinCard = document.getElementById('pin-form');
          var pinInput = document.getElementById('pin');
          var pinErr = document.getElementById('pin-err');
          var saveBtn = document.getElementById('save');
          var statusEl = document.getElementById('status');
          var connPill = document.getElementById('conn-pill');
          var connTxt = document.getElementById('conn-txt');
          var hapticBtn = document.getElementById('haptic-btn');
          var lockBtn = document.getElementById('lock-btn');
          var tabDpad = document.getElementById('tab-dpad');
          var tabTouch = document.getElementById('tab-touch');
          var dpadView = document.getElementById('dpad-view');
          var touchView = document.getElementById('touch-view');
          var touchDot = document.getElementById('touch-dot');
          var touchDir = document.getElementById('touch-dir');

          var holdDelay = null;
          var holdRepeat = null;
          var activeBtn = null;
          var verifying = false;
          var lockTimer = null;
          var dirTimer = null;
          var haptics = localStorage.getItem('aussie_haptics') !== '0';

          function syncHapticBtn() {
            hapticBtn.classList.toggle('on', haptics);
            hapticBtn.setAttribute('aria-pressed', haptics ? 'true' : 'false');
          }
          syncHapticBtn();

          function buzz(ms) {
            if (haptics && navigator.vibrate) {
              try { navigator.vibrate(ms || 8); } catch (_) {}
            }
          }

          function getPin() { return sessionStorage.getItem('pin') || ''; }

          function setConn(state, text) {
            connPill.className = 'pill ' + state;
            connTxt.textContent = text;
          }

          function setStatus(text, kind) {
            statusEl.textContent = text;
            statusEl.className = 'status' + (kind ? ' ' + kind : '');
          }

          function stopHold() {
            if (holdDelay) { clearTimeout(holdDelay); holdDelay = null; }
            if (holdRepeat) { clearInterval(holdRepeat); holdRepeat = null; }
            if (activeBtn) { activeBtn.classList.remove('pressed'); activeBtn = null; }
          }

          function shakePin() {
            pinCard.classList.remove('shake');
            void pinCard.offsetWidth;
            pinCard.classList.add('shake');
          }

          function startLockCountdown(sec) {
            if (lockTimer) { clearInterval(lockTimer); lockTimer = null; }
            var left = Math.max(1, parseInt(sec, 10) || 30);
            function render() {
              if (left <= 0) {
                clearInterval(lockTimer);
                lockTimer = null;
                pinErr.textContent = '';
                saveBtn.disabled = false;
                saveBtn.textContent = '${WebUi.REMOTE_PIN_CONNECT}';
                setConn('warn', '${WebUi.REMOTE_STATUS_LOCKED}');
                return;
              }
              pinErr.textContent = '${WebUi.REMOTE_PIN_TOO_MANY}' + left + 's.';
              saveBtn.disabled = true;
              saveBtn.textContent = '${WebUi.REMOTE_WAIT_PREFIX}' + left + '${WebUi.REMOTE_WAIT_SUFFIX}';
              setConn('err', '${WebUi.REMOTE_WAIT_CONN_PREFIX}' + left + '${WebUi.REMOTE_WAIT_CONN_SUFFIX}');
              left -= 1;
            }
            render();
            lockTimer = setInterval(render, 1000);
          }

          function askPin(message) {
            stopHold();
            box.classList.remove('hide');
            setConn('warn', '${WebUi.REMOTE_STATUS_LOCKED}');
            if (message) { pinErr.textContent = message; }
            setTimeout(function () {
              pinInput.focus();
              pinInput.select();
            }, 30);
          }

          function verifyPin(candidate, silent) {
            if (verifying) { return; }
            var clean = (candidate || '').replace(/\D/g, '').slice(0, 4);
            if (clean.length < 4) {
              if (!silent) {
                pinErr.textContent = 'Enter all 4 digits from your TV.';
                shakePin();
              }
              return;
            }
            verifying = true;
            if (!silent) {
              saveBtn.disabled = true;
              saveBtn.textContent = '${WebUi.REMOTE_CHECKING}';
              pinErr.textContent = '';
            }
            setConn('warn', '${WebUi.REMOTE_CONNECTING}');
            fetch('/auth', {
              method: 'POST',
              headers: {'Content-Type': 'application/x-www-form-urlencoded'},
              body: 'pin=' + encodeURIComponent(clean)
            }).then(function (r) {
              return r.text().then(function (txt) {
                return { status: r.status, ok: r.ok, text: txt, retry: r.headers.get('Retry-After') };
              });
            }).then(function (res) {
              verifying = false;
              if (res.ok) {
                if (lockTimer) { clearInterval(lockTimer); lockTimer = null; }
                sessionStorage.setItem('pin', clean);
                pinInput.value = '';
                pinErr.textContent = '';
                saveBtn.disabled = false;
                saveBtn.textContent = '${WebUi.REMOTE_PIN_CONNECT}';
                box.classList.add('hide');
                setConn('ok', '${WebUi.REMOTE_STATUS_CONNECTED_SHORT}');
                setStatus('${WebUi.REMOTE_STATUS_CONNECTED}', 'ok');
                if (!silent) { buzz(12); }
              } else if (res.status === 403 && res.text === 'locked') {
                sessionStorage.removeItem('pin');
                askPin('');
                startLockCountdown(res.retry || 30);
                shakePin();
              } else {
                sessionStorage.removeItem('pin');
                saveBtn.disabled = false;
                saveBtn.textContent = '${WebUi.REMOTE_PIN_CONNECT}';
                askPin(silent ? '' : '${WebUi.REMOTE_PIN_INCORRECT}');
                if (!silent) {
                  pinInput.value = '';
                  shakePin();
                }
              }
            }).catch(function () {
              verifying = false;
              saveBtn.disabled = false;
              saveBtn.textContent = '${WebUi.REMOTE_PIN_CONNECT}';
              setConn('err', '${WebUi.REMOTE_STATUS_OFFLINE}');
              if (!silent) {
                pinErr.textContent = '${WebUi.REMOTE_PIN_OFFLINE}';
              } else {
                askPin('${WebUi.REMOTE_PIN_OFFLINE}');
              }
            });
          }

          var LABELS = {
            up: '${WebUi.REMOTE_UP}', down: '${WebUi.REMOTE_DOWN}', left: '${WebUi.REMOTE_LEFT}', right: '${WebUi.REMOTE_RIGHT}', ok: '${WebUi.REMOTE_OK}',
            back: '${WebUi.REMOTE_BACK}', home: '${WebUi.REMOTE_HOME}', menu: '${WebUi.REMOTE_MENU}', guide: '${WebUi.REMOTE_TV_GUIDE}',
            last: '${WebUi.REMOTE_LAST_CH}', play: '${WebUi.REMOTE_PLAY} / ${WebUi.REMOTE_PAUSE_LABEL}', rw: '${WebUi.REMOTE_REWIND}', ff: '${WebUi.REMOTE_FAST_FORWARD}',
            volup: '${WebUi.REMOTE_VOL_UP}', voldown: '${WebUi.REMOTE_VOL_DOWN}', mute: '${WebUi.REMOTE_MUTE_LABEL}'
          };

          function send(key) {
            var p = getPin();
            if (!p) { askPin(); return; }
            buzz(8);
            fetch('/key', {
              method: 'POST',
              headers: {'Content-Type': 'application/x-www-form-urlencoded'},
              body: 'pin=' + encodeURIComponent(p) + '&key=' + encodeURIComponent(key)
            }).then(function (r) {
              return r.text().then(function (txt) {
                return { status: r.status, ok: r.ok, text: txt, retry: r.headers.get('Retry-After') };
              });
            }).then(function (res) {
              if (res.status === 403) {
                sessionStorage.removeItem('pin');
                if (res.text === 'locked') {
                  askPin('');
                  startLockCountdown(res.retry || 30);
                } else {
                  askPin('${WebUi.REMOTE_PIN_EXPIRED}');
                }
                setStatus('${WebUi.REMOTE_PIN_REJECTED}', 'err');
              } else if (res.ok) {
                setConn('ok', '${WebUi.REMOTE_STATUS_CONNECTED_SHORT}');
                setStatus('${WebUi.REMOTE_SENT_PREFIX}' + (LABELS[key] || key.toUpperCase()), '');
              } else {
                setStatus('${WebUi.REMOTE_COMMAND_FAILED}', 'err');
              }
            }).catch(function () {
              setConn('err', '${WebUi.REMOTE_STATUS_OFFLINE}');
              setStatus('${WebUi.REMOTE_CONNECTION_LOST}', 'err');
            });
          }

          var REPEAT_KEYS = { up: 1, down: 1, left: 1, right: 1, volup: 1, voldown: 1, rw: 1, ff: 1 };

          document.querySelectorAll('[data-key]').forEach(function (btn) {
            var key = btn.getAttribute('data-key');
            var canRepeat = REPEAT_KEYS[key];
            btn.addEventListener('pointerdown', function (e) {
              if (e.button && e.button !== 0) { return; }
              e.preventDefault();
              stopHold();
              activeBtn = btn;
              btn.classList.add('pressed');
              if (btn.setPointerCapture) {
                try { btn.setPointerCapture(e.pointerId); } catch (_) {}
              }
              send(key);
              if (canRepeat) {
                holdDelay = setTimeout(function () {
                  holdRepeat = setInterval(function () { send(key); }, 120);
                }, 360);
              }
            });
            ['pointerup', 'pointercancel', 'lostpointercapture'].forEach(function (evt) {
              btn.addEventListener(evt, stopHold);
            });
          });

          window.addEventListener('blur', stopHold);
          window.addEventListener('pointerup', stopHold);

          function setMode(mode) {
            var isTouch = mode === 'touch';
            tabDpad.setAttribute('aria-selected', isTouch ? 'false' : 'true');
            tabTouch.setAttribute('aria-selected', isTouch ? 'true' : 'false');
            dpadView.classList.toggle('hide', isTouch);
            touchView.classList.toggle('hide', !isTouch);
            localStorage.setItem('aussie_remote_mode', isTouch ? 'touch' : 'dpad');
          }
          tabDpad.addEventListener('click', function () { setMode('dpad'); });
          tabTouch.addEventListener('click', function () { setMode('touch'); });
          if (localStorage.getItem('aussie_remote_mode') === 'touch') { setMode('touch'); }

          var tp = { id: null, x: 0, y: 0, moved: false };
          function showTouchFeedback(label, clientX, clientY) {
            var rect = touchView.getBoundingClientRect();
            touchDot.style.left = (clientX - rect.left) + 'px';
            touchDot.style.top = (clientY - rect.top) + 'px';
            touchDot.classList.add('show');
            if (label) {
              touchDir.textContent = label;
              touchDir.classList.add('show');
              if (dirTimer) { clearTimeout(dirTimer); }
              dirTimer = setTimeout(function () { touchDir.classList.remove('show'); }, 450);
            }
          }
          touchView.addEventListener('pointerdown', function (e) {
            e.preventDefault();
            tp.id = e.pointerId;
            tp.x = e.clientX;
            tp.y = e.clientY;
            tp.moved = false;
            touchView.classList.add('active');
            if (touchView.setPointerCapture) {
              try { touchView.setPointerCapture(e.pointerId); } catch (_) {}
            }
            showTouchFeedback('', e.clientX, e.clientY);
          });
          touchView.addEventListener('pointermove', function (e) {
            if (tp.id !== e.pointerId) { return; }
            var dx = e.clientX - tp.x;
            var dy = e.clientY - tp.y;
            var step = 38;
            showTouchFeedback('', e.clientX, e.clientY);
            if (Math.abs(dx) >= step || Math.abs(dy) >= step) {
              var key;
              if (Math.abs(dx) > Math.abs(dy)) {
                key = dx > 0 ? 'right' : 'left';
              } else {
                key = dy > 0 ? 'down' : 'up';
              }
              tp.moved = true;
              tp.x = e.clientX;
              tp.y = e.clientY;
              showTouchFeedback(LABELS[key], e.clientX, e.clientY);
              send(key);
            }
          });
          function endTouch(e, cancelled) {
            if (tp.id !== e.pointerId) { return; }
            if (!cancelled && !tp.moved) {
              showTouchFeedback('OK', e.clientX, e.clientY);
              send('ok');
            }
            tp.id = null;
            touchView.classList.remove('active');
            setTimeout(function () { touchDot.classList.remove('show'); }, 140);
          }
          touchView.addEventListener('pointerup', function (e) { endTouch(e, false); });
          touchView.addEventListener('pointercancel', function (e) { endTouch(e, true); });

          var KEYMAP = {
            ArrowUp: 'up', ArrowDown: 'down', ArrowLeft: 'left', ArrowRight: 'right',
            Enter: 'ok', Escape: 'back', Backspace: 'back',
            ' ': 'play', k: 'play', K: 'play',
            h: 'home', H: 'home', m: 'menu', M: 'menu',
            g: 'guide', G: 'guide', l: 'last', L: 'last',
            j: 'rw', J: 'rw', f: 'ff', F: 'ff', '[': 'rw', ']': 'ff',
            '+': 'volup', '=': 'volup', '-': 'voldown', '_': 'voldown', '0': 'mute'
          };
          document.addEventListener('keydown', function (e) {
            if (!box.classList.contains('hide')) { return; }
            if (e.metaKey || e.ctrlKey || e.altKey) { return; }
            var mapped = KEYMAP[e.key];
            if (!mapped) { return; }
            e.preventDefault();
            var btn = document.querySelector('[data-key="' + mapped + '"]');
            if (btn) {
              btn.classList.add('pressed');
              setTimeout(function () { btn.classList.remove('pressed'); }, 140);
            }
            send(mapped);
          });

          hapticBtn.addEventListener('click', function () {
            haptics = !haptics;
            localStorage.setItem('aussie_haptics', haptics ? '1' : '0');
            syncHapticBtn();
            if (haptics) { buzz(12); }
            setStatus(haptics ? '${WebUi.REMOTE_HAPTICS_ENABLED}' : '${WebUi.REMOTE_HAPTICS_MUTED}', '');
          });

          lockBtn.addEventListener('click', function () {
            sessionStorage.removeItem('pin');
            pinInput.value = '';
            askPin('');
          });

          pinInput.addEventListener('input', function () {
            var cleaned = pinInput.value.replace(/\D/g, '').slice(0, 4);
            if (pinInput.value !== cleaned) { pinInput.value = cleaned; }
            pinErr.textContent = '';
            if (cleaned.length === 4 && !saveBtn.disabled) {
              verifyPin(cleaned, false);
            }
          });

          pinCard.addEventListener('submit', function (e) {
            e.preventDefault();
            verifyPin(pinInput.value, false);
          });

          document.addEventListener('contextmenu', function (e) {
            if (e.target && e.target.closest && e.target.closest('button,.touchpad')) {
              e.preventDefault();
            }
          });

          var existing = getPin();
          if (existing.length === 4) {
            verifyPin(existing, true);
          } else {
            askPin('');
          }
        })();
        </script>
        </body>
        </html>
        """.trimIndent()
    }

    companion object {
        const val PORT = 8766
        private const val MAX_POST_BYTES = 4 * 1024L

        val KEYS: Map<String, Int> = mapOf(
            "up" to KeyEvent.KEYCODE_DPAD_UP,
            "down" to KeyEvent.KEYCODE_DPAD_DOWN,
            "left" to KeyEvent.KEYCODE_DPAD_LEFT,
            "right" to KeyEvent.KEYCODE_DPAD_RIGHT,
            "ok" to KeyEvent.KEYCODE_DPAD_CENTER,
            "back" to KeyEvent.KEYCODE_BACK,
            "home" to KeyEvent.KEYCODE_HOME,
            "menu" to KeyEvent.KEYCODE_MENU,
            "guide" to KeyEvent.KEYCODE_GUIDE,
            "last" to KeyEvent.KEYCODE_LAST_CHANNEL,
            "play" to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            "rw" to KeyEvent.KEYCODE_MEDIA_REWIND,
            "ff" to KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            "volup" to KeyEvent.KEYCODE_VOLUME_UP,
            "voldown" to KeyEvent.KEYCODE_VOLUME_DOWN,
            "mute" to KeyEvent.KEYCODE_VOLUME_MUTE,
        )

        fun newPin(): String = (1000 + java.security.SecureRandom().nextInt(9000)).toString()
    }
}
