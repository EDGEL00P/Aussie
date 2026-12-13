package com.aussie.tv.data

import android.view.KeyEvent
import fi.iki.elonen.NanoHTTPD

/**
 * Phone remote. Serves one page on the LAN and accepts key presses from it.
 *
 * Every press must carry the PIN shown on the TV, so a phone on the network
 * cannot drive the launcher without reading the screen.
 */
class RemoteServer(
    private val pin: String,
    private val onKey: (Int) -> Unit,
    /** Profiles bundle for another AUSSIE box (GET /profiles?pin=...). */
    private val profiles: (() -> String)? = null,
    port: Int = PORT,
) : NanoHTTPD(port) {

    @Volatile private var failedAttempts = 0
    @Volatile private var lockedUntilMs = 0L

    private fun checkPin(given: String): Response? {
        val now = System.currentTimeMillis()
        if (now < lockedUntilMs) {
            return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "locked")
        }
        if (given != pin) {
            if (++failedAttempts >= 6) {
                lockedUntilMs = now + 30_000L
                failedAttempts = 0
            }
            return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "bad pin")
        }
        failedAttempts = 0
        return null
    }

    override fun serve(session: IHTTPSession): Response = when (session.method) {
        Method.GET -> if (session.uri == "/profiles") {
            val given = session.parameters["pin"]?.firstOrNull().orEmpty()
            val bundle = profiles
            when {
                bundle == null -> newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "no profiles")
                else -> checkPin(given) ?: newFixedLengthResponse(Response.Status.OK, "application/json", bundle())
            }
        } else {
            newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", page())
        }
        Method.POST -> {
            val files = HashMap<String, String>()
            runCatching { session.parseBody(files) }.onFailure {
                return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "bad request")
            }
            val params = session.parameters
            val given = params["pin"]?.firstOrNull().orEmpty()
            val key = params["key"]?.firstOrNull().orEmpty()
            val code = KEYS[key]
            checkPin(given) ?: when {
                code == null -> newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "unknown key")
                else -> {
                    onKey(code)
                    newFixedLengthResponse(Response.Status.OK, "text/plain", "ok")
                }
            }
        }
        else -> newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, "text/plain", "method not allowed")
    }

    private fun page(): String = """
        <!doctype html><html><head><meta charset=utf-8>
        <meta name=viewport content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
        <meta name=theme-color content="#0b0908">
        <title>AUSSIE remote</title>
        <style>
        *{box-sizing:border-box;-webkit-tap-highlight-color:transparent;user-select:none}
        body{margin:0;padding:18px;background:#0b0908;color:#f2e4c9;
          font-family:system-ui,-apple-system,sans-serif;display:flex;flex-direction:column;
          gap:14px;min-height:100vh;justify-content:center}
        h1{margin:0;font-size:15px;letter-spacing:.22em;color:#d99a45;font-weight:600}
        .sub{margin:0;font-size:11px;letter-spacing:.14em;color:#9a8a72}
        .pad{display:grid;grid-template-columns:repeat(3,1fr);grid-template-areas:
          ". up ." "left ok right" ". down .";gap:10px;margin:6px 0}
        button{font:inherit;color:#f2e4c9;background:#171310;border:1px solid #2a221b;
          border-radius:12px;padding:0;height:74px;font-size:22px;font-weight:600}
        button:active{background:#d99a45;color:#0b0908;border-color:#d99a45}
        .up{grid-area:up}.down{grid-area:down}.left{grid-area:left}.right{grid-area:right}
        .ok{grid-area:ok;background:#241b12;border-color:#d99a45;color:#d99a45;font-size:16px;letter-spacing:.12em}
        .row{display:grid;grid-template-columns:1fr 1fr;gap:10px}
        .row.three{grid-template-columns:1fr 1fr 1fr}
        .small{height:58px;font-size:13px;letter-spacing:.1em;color:#d9c9a8}
        .status{font-size:11px;letter-spacing:.14em;color:#7a6a55;min-height:14px}
        .pinbox{position:fixed;inset:0;background:#0b0908ee;display:flex;flex-direction:column;
          align-items:center;justify-content:center;gap:12px;padding:24px}
        .pinbox input{font-size:30px;letter-spacing:.4em;text-align:center;width:220px;padding:12px;
          border-radius:12px;border:1px solid #2a221b;background:#171310;color:#f2e4c9}
        .pinbox button{width:220px;height:56px;font-size:14px;letter-spacing:.14em;background:#d99a45;color:#0b0908}
        .hide{display:none}
        </style></head><body>
        <div><h1>AUSSIE</h1><p class=sub>PHONE REMOTE</p></div>
        <div class=pad>
          <button class=up data-key=up>&#9650;</button>
          <button class=left data-key=left>&#9664;</button>
          <button class=ok data-key=ok>OK</button>
          <button class=right data-key=right>&#9654;</button>
          <button class=down data-key=down>&#9660;</button>
        </div>
        <div class=row>
          <button class=small data-key=back>BACK</button>
          <button class=small data-key=home>HOME</button>
        </div>
        <div class=row three>
          <button class=small data-key=play>PLAY</button>
          <button class=small data-key=volup>VOL +</button>
          <button class=small data-key=voldown>VOL -</button>
        </div>
        <div class=status id=status></div>

        <div class=pinbox id=pinbox>
          <p class=sub>ENTER THE PIN SHOWN ON THE TV</p>
          <input id=pin type=tel inputmode=numeric maxlength=4 placeholder="0000">
          <button id=save>CONNECT</button>
        </div>

        <script>
        var box = document.getElementById('pinbox');
        var status = document.getElementById('status');
        var hold = null;

        function pin() { return sessionStorage.getItem('pin') || ''; }
        function askPin() { box.classList.remove('hide'); document.getElementById('pin').focus(); }

        function send(key) {
          var body = 'pin=' + encodeURIComponent(pin()) + '&key=' + key;
          fetch('/key', {
            method: 'POST',
            headers: {'Content-Type': 'application/x-www-form-urlencoded'},
            body: body
          }).then(function (r) {
            if (r.status === 403) { sessionStorage.removeItem('pin'); askPin(); status.textContent = 'PIN REJECTED'; }
            else if (r.ok) { status.textContent = 'SENT ' + key.toUpperCase(); }
            else { status.textContent = 'FAILED ' + key.toUpperCase(); }
          }).catch(function () { status.textContent = 'CONNECTION LOST'; });
          if (navigator.vibrate) { navigator.vibrate(8); }
        }

        document.querySelectorAll('[data-key]').forEach(function (b) {
          var key = b.getAttribute('data-key');
          var repeat = key === 'up' || key === 'down' || key === 'left' || key === 'right' ||
                       key === 'volup' || key === 'voldown';
          b.addEventListener('pointerdown', function (e) {
            e.preventDefault();
            if (hold) { clearInterval(hold); hold = null; }
            send(key);
            if (repeat) {
              hold = setInterval(function () { send(key); }, 150);
            }
          });
          ['pointerup', 'pointerleave', 'pointercancel'].forEach(function (evt) {
            b.addEventListener(evt, function () {
              if (hold) { clearInterval(hold); hold = null; }
            });
          });
        });

        document.getElementById('save').addEventListener('click', function () {
          var v = document.getElementById('pin').value.trim();
          if (v.length < 4) { return; }
          sessionStorage.setItem('pin', v);
          box.classList.add('hide');
          status.textContent = 'CONNECTED';
        });

        document.addEventListener('contextmenu', function (e) { e.preventDefault(); });
        if (!pin()) { askPin(); }
        </script>
        </body></html>
    """.trimIndent()

    companion object {
        const val PORT = 8766

        val KEYS: Map<String, Int> = mapOf(
            "up" to KeyEvent.KEYCODE_DPAD_UP,
            "down" to KeyEvent.KEYCODE_DPAD_DOWN,
            "left" to KeyEvent.KEYCODE_DPAD_LEFT,
            "right" to KeyEvent.KEYCODE_DPAD_RIGHT,
            "ok" to KeyEvent.KEYCODE_DPAD_CENTER,
            "back" to KeyEvent.KEYCODE_BACK,
            "home" to KeyEvent.KEYCODE_HOME,
            "play" to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            "volup" to KeyEvent.KEYCODE_VOLUME_UP,
            "voldown" to KeyEvent.KEYCODE_VOLUME_DOWN,
        )

        fun newPin(): String = (1000 + java.security.SecureRandom().nextInt(9000)).toString()
    }
}
