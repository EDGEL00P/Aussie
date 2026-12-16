package com.aussie.tv.data

import android.view.KeyEvent
import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.CopyOnWriteArrayList

class WebServersTest {

    private data class HttpRes(val code: Int, val body: String, val contentType: String?, val retryAfter: String?)

    private fun request(
        url: String,
        method: String = "GET",
        form: Map<String, String>? = null,
        headers: Map<String, String> = emptyMap(),
    ): HttpRes {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 5000
            readTimeout = 5000
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (form != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
                val encoded = form.entries.joinToString("&") { (k, v) ->
                    URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8")
                }
                OutputStreamWriter(outputStream, Charsets.UTF_8).use { it.write(encoded) }
            }
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..399) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return HttpRes(code, body, conn.contentType, conn.getHeaderField("Retry-After"))
        } finally {
            conn.disconnect()
        }
    }

    /** Raw socket POST: the JDK client refuses to send a restricted `Origin` header. */
    private fun rawPost(port: Int, body: String, headers: String = ""): String =
        Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 5000
            val head = "POST / HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n$headers" +
                "Content-Type: application/x-www-form-urlencoded\r\n" +
                "Content-Length: ${body.toByteArray(Charsets.UTF_8).size}\r\nConnection: close\r\n\r\n"
            sock.getOutputStream().write((head + body).toByteArray(Charsets.UTF_8))
            sock.getOutputStream().flush()
            sock.getInputStream().bufferedReader(Charsets.UTF_8).readText()
        }

    /** Raw socket POST with a chunked body: no Content-Length for the size cap to vet. */
    private fun rawPostChunked(port: Int, body: String): String =
        Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 5000
            val head = "POST / HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n" +
                "Content-Type: application/x-www-form-urlencoded\r\n" +
                "Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n" +
                body.toByteArray(Charsets.UTF_8).size.toString(16) + "\r\n" + body + "\r\n0\r\n\r\n"
            sock.getOutputStream().write(head.toByteArray(Charsets.UTF_8))
            sock.getOutputStream().flush()
            sock.getInputStream().bufferedReader(Charsets.UTF_8).readText()
        }

    @Test
    fun remoteServerRefusesCrossOriginPostsWithoutSpendingPinAttemptsAndRejectsChunkedBodies() {
        val keys = CopyOnWriteArrayList<Int>()
        val server = RemoteServer(
            pin = "4829",
            onKey = { keys.add(it) },
            profiles = { """{"profiles":[]}""" },
            port = 0,
        )
        server.start()
        try {
            val port = server.listeningPort
            // A webpage on the phone must not be able to spend the viewer's PIN attempts:
            // the cross-origin refusal runs before the failure counter.
            val cross = rawPost(port, "pin=0000", "Origin: http://evil.example\r\n")
            assertTrue("Expected 403 on cross-origin POST, got: $cross", cross.startsWith("HTTP/1.1 403"))
            val good = request("http://127.0.0.1:$port/auth", form = mapOf("pin" to "4829"))
            assertEquals(200, good.code)
            // A chunked body has no Content-Length for the size cap to vet: refused before
            // parsing, so the valid key press inside it must never reach the handler.
            val chunked = rawPostChunked(port, "pin=4829&key=up")
            assertTrue("Expected 400 on chunked POST, got: $chunked", chunked.startsWith("HTTP/1.1 400"))
            assertEquals(0, keys.size)
        } finally {
            server.stop()
        }
    }

    @Test
    fun remoteServerServesValidHtmlCssAndHandlesAuthKeysAndLockout() {
        val keys = CopyOnWriteArrayList<Int>()
        val server = RemoteServer(
            pin = "4829",
            onKey = { keys.add(it) },
            profiles = { """{"profiles":[]}""" },
            port = 0,
        )
        server.start()
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"

            val get = request("$base/")
            assertEquals(200, get.code)
            assertTrue("Expected quoted row three class", """class="row three"""" in get.body)
            assertFalse("Unquoted broken class=row three must be gone", "class=row three" in get.body)
            assertTrue("PIN overlay must start hidden until JS checks session", """class="pinbox hide"""" in get.body)
            assertTrue("Touchpad mode should be present", """id="touch-view"""" in get.body)
            assertTrue("Mute button should be present", """data-key="mute"""" in get.body)
            assertTrue("Guide button should be present", """data-key="guide"""" in get.body)
            assertTrue("Menu button should be present", """data-key="menu"""" in get.body)
            assertTrue("100dvh viewport handling should be present", "100dvh" in get.body)

            // Auth endpoint validates PIN without dispatching a key
            assertEquals(403, request("$base/auth", "POST", mapOf("pin" to "0000")).code)
            assertEquals(200, request("$base/auth", "POST", mapOf("pin" to "4829")).code)
            assertTrue(keys.isEmpty())

            // Valid keys dispatch expected Android keycodes
            for ((name, expected) in listOf(
                "ok" to KeyEvent.KEYCODE_DPAD_CENTER,
                "menu" to KeyEvent.KEYCODE_MENU,
                "guide" to KeyEvent.KEYCODE_GUIDE,
                "last" to KeyEvent.KEYCODE_LAST_CHANNEL,
                "rw" to KeyEvent.KEYCODE_MEDIA_REWIND,
                "ff" to KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
                "mute" to KeyEvent.KEYCODE_VOLUME_MUTE,
            )) {
                val res = request("$base/key", "POST", mapOf("pin" to "4829", "key" to name))
                assertEquals("Key $name should succeed", 200, res.code)
                assertEquals(expected, keys.last())
            }

            // Unknown key rejected
            assertEquals(400, request("$base/key", "POST", mapOf("pin" to "4829", "key" to "nope")).code)

            // Profiles endpoint still works with PIN (POST body, not URL query)
            assertEquals(403, request("$base/profiles", "POST", mapOf("pin" to "1111")).code)
            val prof = request("$base/profiles", "POST", mapOf("pin" to "4829"))
            assertEquals(200, prof.code)
            assertTrue("profiles" in prof.body)

            // 6 wrong attempts trigger lockout with Retry-After header
            var lastRes: HttpRes? = null
            repeat(6) {
                lastRes = request("$base/auth", "POST", mapOf("pin" to "9999"))
            }
            val locked = requireNotNull(lastRes)
            assertEquals(403, locked.code)
            assertEquals("locked", locked.body)
            assertTrue((locked.retryAfter?.toIntOrNull() ?: 0) > 0)
        } finally {
            server.stop()
        }
    }

    @Test
    fun setupServerFixesCssExposesStalkerSupportsAjaxAndClearsWithoutLeakingSecrets() {
        var prefs = Prefs(
            tmdbKey = "SECRET_TMDB_VALUE_12345",
            rdKey = "SECRET_RD_VALUE_67890",
            epgUrls = "https://keep-me.example/epg.xml",
            collectionsEnabled = true,
        )
        val server = SetupServer(
            current = { prefs },
            onTransform = { fn -> prefs = fn(prefs) },
            port = 0,
            pin = "7315",
        )
        server.start()
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"

            // GET page must fix CSS box-sizing, expose Stalker + Trakt Secret, and NEVER leak secret values
            val get = request("$base/")
            assertEquals(200, get.code)
            assertTrue("box-sizing:border-box must be set", "box-sizing:border-box" in get.body)
            assertTrue("Stalker URL field must exist", """name="stalkerUrl"""" in get.body)
            assertTrue("Stalker MAC field must exist", """name="stalkerMac"""" in get.body)
            assertTrue("Stalker model field must exist", """name="stalkerModel"""" in get.body)
            assertTrue("Trakt secret field must exist", """name="traktSecret"""" in get.body)
            assertFalse("Raw TMDB secret must never appear in HTML", "SECRET_TMDB_VALUE_12345" in get.body)
            assertFalse("Raw RD secret must never appear in HTML", "SECRET_RD_VALUE_67890" in get.body)
            assertFalse(
                "Configured state must not be revealed before the PIN is checked",
                """data-configured="1"""" in get.body || """>Configured</span>""" in get.body,
            )

            // AJAX wrong PIN returns JSON 403 without mutating prefs
            val badAjax = request(
                "$base/",
                "POST",
                mapOf("aussie" to "1", "pin" to "0000", "tmdb" to "HACKED"),
                headers = mapOf("X-Requested-With" to "fetch", "Accept" to "application/json"),
            )
            assertEquals(403, badAjax.code)
            val badJson = JSONObject(badAjax.body)
            assertFalse(badJson.getBoolean("ok"))
            assertEquals("bad_pin", badJson.getString("error"))
            assertEquals("SECRET_TMDB_VALUE_12345", prefs.tmdbKey)

            // AJAX valid save updates filled fields, keeps blank fields, clears explicit clear_* fields,
            // and leaves untouched preferences (epgUrls) alone
            val goodAjax = request(
                "$base/",
                "POST",
                mapOf(
                    "aussie" to "1",
                    "pin" to "7315",
                    "tmdb" to "",
                    "rd" to "",
                    "clear_rd" to "1",
                    "stalkerUrl" to "http://portal.example/c/",
                    "stalkerMac" to "00:1A:79:AA:BB:CC",
                    "traktSecret" to "new-trakt-secret",
                ),
                headers = mapOf("X-Requested-With" to "fetch", "Accept" to "application/json"),
            )
            assertEquals(200, goodAjax.code)
            val okJson = JSONObject(goodAjax.body)
            assertTrue(okJson.getBoolean("ok"))
            assertEquals(5, okJson.getInt("updated")) // clear_rd + stalkerUrl + stalkerMac + traktSecret + collections(off)
            assertFalse(okJson.getBoolean("collections"))
            assertTrue(okJson.getJSONObject("configured").getBoolean("tmdb"))
            assertFalse(okJson.getJSONObject("configured").getBoolean("rd"))
            assertTrue(okJson.getJSONObject("configured").getBoolean("stalkerUrl"))

            assertEquals("SECRET_TMDB_VALUE_12345", prefs.tmdbKey) // blank kept old value
            assertEquals("", prefs.rdKey) // clear_rd cleared it
            assertEquals("http://portal.example/c/", prefs.stalkerUrl)
            assertEquals("00:1A:79:AA:BB:CC", prefs.stalkerMac)
            assertEquals("new-trakt-secret", prefs.traktClientSecret)
            assertFalse(prefs.collectionsEnabled)
            assertEquals("https://keep-me.example/epg.xml", prefs.epgUrls)

            // Plain HTML POST fallback still works and returns styled HTML success page
            val htmlPost = request(
                "$base/",
                "POST",
                mapOf("aussie" to "1", "pin" to "7315", "collections" to "on", "tb" to "tb-key-1"),
            )
            assertEquals(200, htmlPost.code)
            assertTrue("Saved to TV" in htmlPost.body)
            assertFalse("id=\"tsheet\"" in htmlPost.body)
            assertEquals("tb-key-1", prefs.tbKey)
            assertTrue(prefs.collectionsEnabled)
        } finally {
            server.stop()
        }
    }

    @Test
    fun setupServerLocksOutAfterFiveWrongPinsAndBlocksCrossOriginPost() {
        var prefs = Prefs(tmdbKey = "KEEP_ME")
        val server = SetupServer(
            current = { prefs },
            onTransform = { fn -> prefs = fn(prefs) },
            port = 0,
            pin = "4921",
        )
        server.start()
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"

            // Cross-origin POST is rejected without mutating prefs or triggering lockout.
            val crossRaw = rawPost(
                server.listeningPort,
                "aussie=1&pin=0000&tmdb=EVIL",
                "Origin: http://evil.example\r\nX-Requested-With: fetch\r\nAccept: application/json\r\n",
            )
            assertTrue("Expected 403 on cross-origin POST, got: $crossRaw", crossRaw.startsWith("HTTP/1.1 403"))
            val crossJson = JSONObject(crossRaw.substringAfter("\r\n\r\n"))
            assertEquals("cross_origin", crossJson.getString("error"))
            assertEquals("KEEP_ME", prefs.tmdbKey)

            // 5 wrong PINs trigger lockout with Retry-After.
            var last: HttpRes? = null
            repeat(5) {
                last = request(
                    "$base/",
                    "POST",
                    mapOf("aussie" to "1", "pin" to "0000"),
                    headers = mapOf("X-Requested-With" to "fetch", "Accept" to "application/json"),
                )
            }
            val locked = requireNotNull(last)
            assertEquals(403, locked.code)
            assertEquals("locked", JSONObject(locked.body).getString("error"))
            assertTrue((locked.retryAfter?.toIntOrNull() ?: 0) > 0)

            // Even the valid PIN is rejected while locked out.
            val duringLock = request(
                "$base/",
                "POST",
                mapOf("aussie" to "1", "pin" to "4921", "tmdb" to "NEW_VALUE"),
                headers = mapOf("X-Requested-With" to "fetch", "Accept" to "application/json"),
            )
            assertEquals(403, duringLock.code)
            assertEquals("locked", JSONObject(duringLock.body).getString("error"))
            assertEquals("KEEP_ME", prefs.tmdbKey)
        } finally {
            server.stop()
        }
    }

    @Test
    fun setupServerRefusesNullOriginAndAnotherPortButAcceptsSameOriginAndNonBrowserClients() {
        var prefs = Prefs()
        val server = SetupServer(
            current = { prefs },
            onTransform = { fn -> prefs = fn(prefs) },
            port = 0,
            pin = "5510",
        )
        server.start()
        try {
            val port = server.listeningPort
            val body = "aussie=1&pin=5510&tmdb=NEW"
            fun post(origin: String?): String = rawPost(port, body, origin?.let { "Origin: $it\r\n" }.orEmpty())

            assertTrue("A sandboxed null origin is never this page", post("null").startsWith("HTTP/1.1 403"))
            assertTrue("Another port on the same host is still cross-origin", post("http://127.0.0.1:${port + 1}").startsWith("HTTP/1.1 403"))
            assertEquals("Refused requests must not save", "", prefs.tmdbKey)

            assertTrue(post("http://127.0.0.1:$port").startsWith("HTTP/1.1 200"))
            assertEquals("NEW", prefs.tmdbKey)

            prefs = Prefs()
            assertTrue("A client that sends no Origin (curl) is accepted", post(null).startsWith("HTTP/1.1 200"))
            assertEquals("NEW", prefs.tmdbKey)
        } finally {
            server.stop()
        }
    }

    @Test
    fun setupServerParsesLargePostInMemoryIgnoresQueryShadowingAndRejectsUnknownRoutes() {
        var prefs = Prefs()
        val server = SetupServer(
            current = { prefs },
            onTransform = { fn -> prefs = fn(prefs) },
            port = 0,
            pin = "6183",
        )
        server.start()
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"

            // Unknown paths (e.g. /favicon.ico) return 404 instead of rendering the full page.
            assertEquals(404, request("$base/favicon.ico").code)

            // Body well past NanoHTTPD's 8 KB read buffer and its 1 KB temp-file threshold,
            // with a conflicting PIN in the query string.
            val longScrapers = (1..400).joinToString("\n") { "https://addon$it.example/stream/{type}/{id}.json" }
            assertTrue("Body must exceed NanoHTTPD's 8 KB header buffer", longScrapers.length > 16_384)
            val res = request(
                "$base/?pin=0000",
                "POST",
                mapOf("aussie" to "1", "pin" to "6183", "scraperUrls" to longScrapers),
                headers = mapOf("X-Requested-With" to "fetch", "Accept" to "application/json"),
            )
            assertEquals(200, res.code)
            assertEquals(longScrapers, prefs.scraperUrls)
        } finally {
            server.stop()
        }
    }

    @Test
    fun setupServerMasksStalkerMacShowsSavedPlaceholderAndClearsStaleOAuthTokens() {
        var prefs = Prefs(
            stalkerMac = "00:1A:79:12:34:56",
            simklClientId = "old-simkl",
            simklAccessToken = "simkl-tok",
            simklRefreshToken = "simkl-ref",
            traktClientId = "old-trakt",
            traktAccessToken = "trakt-tok",
            traktRefreshToken = "trakt-ref",
        )
        val server = SetupServer(
            current = { prefs },
            onTransform = { fn -> prefs = fn(prefs) },
            port = 0,
            pin = "3399",
        )
        server.start()
        try {
            val base = "http://127.0.0.1:${server.listeningPort}"
            val html = request("$base/").body
            assertTrue(
                "stalkerMac input must be masked as password",
                """id="f_stalkerMac" name="stalkerMac" type="password"""" in html,
            )
            assertFalse("00:1A:79:12:34:56" in html)
            assertFalse(
                "Saved placeholder must not be rendered into an input before a PIN-backed save",
                """placeholder="Saved on TV""" in html,
            )

            val update = request(
                "$base/",
                "POST",
                mapOf("aussie" to "1", "pin" to "3399", "simklId" to "new-simkl", "traktId" to "new-trakt"),
                headers = mapOf("X-Requested-With" to "fetch", "Accept" to "application/json"),
            )
            assertEquals(200, update.code)
            // Two client IDs, the four tokens they invalidated, and the unchecked collections box.
            assertEquals(7, JSONObject(update.body).getInt("updated"))
            assertEquals("new-simkl", prefs.simklClientId)
            assertEquals("", prefs.simklAccessToken)
            assertEquals("", prefs.simklRefreshToken)
            assertEquals("new-trakt", prefs.traktClientId)
            assertEquals("", prefs.traktAccessToken)
            assertEquals("", prefs.traktRefreshToken)
        } finally {
            server.stop()
        }
    }

    @Test
    fun webUiServesFixedPaletteAndNoAppearanceControls() {
        val css = WebUi.baseCss()
        assertTrue("Fixed palette background must be present", "--bg:#000000" in css)
        assertTrue("Fixed palette accent must be present", "--accent:#F5F5F7" in css)

        // RemoteServer uses the fixed design; no picker markup anywhere.
        val remote = RemoteServer(
            pin = "1111",
            onKey = {},
            port = 0,
        )
        val remoteHtml = remote.page()
        assertTrue("""content="#000000"""" in remoteHtml)
        assertFalse("""id="tsheet"""" in remoteHtml)
        assertFalse("data-theme=" in remoteHtml)

        // SetupServer uses the fixed design; no theme picker markup.
        val setup = SetupServer(
            current = { Prefs() },
            onTransform = {},
            port = 0,
            pin = "2222",
        )
        val setupHtml = setup.page()
        assertFalse("""id="tsheet"""" in setupHtml)
    }

    @Test
    fun rejectedPostKeepsTheKeepAliveConnectionFramedForTheNextRequest() {
        val server = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response = when (session.method) {
                Method.POST -> when (val body = WebUi.readPostBody(session, maxBytes = 64)) {
                    is WebUi.PostBody.Reject ->
                        NanoHTTPD.newFixedLengthResponse(body.status, "text/plain", body.code)
                    is WebUi.PostBody.Form ->
                        NanoHTTPD.newFixedLengthResponse(Response.Status.OK, "text/plain", "form:${body.fields.size}")
                }
                else -> NanoHTTPD.newFixedLengthResponse(Response.Status.OK, "text/plain", "get")
            }
        }
        server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
        try {
            Socket("127.0.0.1", server.listeningPort).use { sock ->
                sock.soTimeout = 5000
                val reader = sock.getInputStream().bufferedReader(Charsets.UTF_8)
                fun readResponse(): Pair<String, String> {
                    val status = reader.readLine() ?: error("connection closed with no response")
                    var len = 0
                    while (true) {
                        val line = reader.readLine() ?: error("connection closed mid-headers")
                        if (line.isEmpty()) break
                        if (line.startsWith("Content-Length:", true)) len = line.substringAfter(':').trim().toInt()
                    }
                    val buf = CharArray(len)
                    var off = 0
                    while (off < len) {
                        val n = reader.read(buf, off, len - off)
                        if (n < 0) error("connection closed mid-body")
                        off += n
                    }
                    return status to String(buf)
                }
                val out = sock.getOutputStream()
                // A retry during lockout: the browser sends the whole body before it
                // reads the response, so the server can skip it and stay framed.
                out.write(
                    "POST / HTTP/1.1\r\nHost: x\r\nContent-Type: application/x-www-form-urlencoded\r\nContent-Length: 1000\r\n\r\n".toByteArray(),
                )
                out.write(ByteArray(1000) { 'x'.code.toByte() })
                out.flush()
                val (status, body) = readResponse()
                assertTrue("expected the 413 rejection, got: $status", status.contains("413"))
                assertEquals("payload_too_large", body)
                // The same socket must serve a clean follow-up request, not parse
                // the unread body bytes as garbage.
                out.write("GET / HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray())
                out.flush()
                val (status2, body2) = readResponse()
                assertTrue("follow-up request failed: $status2", status2.contains("200"))
                assertEquals("get", body2)
            }
        } finally {
            server.stop()
        }
    }
}
