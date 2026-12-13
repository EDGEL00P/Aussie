package com.aussie.tv.data

import fi.iki.elonen.NanoHTTPD
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Phone form for keys. A blank field keeps the value on the TV, and fields the
 * form does not show (theme, location, EPG URLs, playback) are never touched.
 */
class SetupServer(
    private val current: () -> Prefs,
    private val onUpdate: (Prefs) -> Unit,
    port: Int = 8765,
    val pin: String = RemoteServer.newPin(),
) : NanoHTTPD(port) {

    @Volatile private var failures = 0
    @Volatile private var lockedUntilMs = 0L

    override fun serve(session: IHTTPSession): Response {
        return when (session.method) {
            Method.GET -> newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", page())
            Method.POST -> {
                val now = System.currentTimeMillis()
                if (now < lockedUntilMs) {
                    return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "too many attempts")
                }
                val files = HashMap<String, String>()
                runCatching { session.parseBody(files) }.onFailure {
                    return newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain", "bad request")
                }
                val params = session.parameters
                fun get(key: String): String = params[key]?.firstOrNull().orEmpty().trim()
                if (get("pin") != pin) {
                    if (++failures >= 5) {
                        lockedUntilMs = now + 30_000L
                        failures = 0
                    }
                    return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/html; charset=utf-8", page(badPin = true))
                }
                failures = 0
                val base = current()
                fun keep(key: String, old: String): String = get(key).ifBlank { old }
                // The hidden "aussie" field marks a post from this form, so an
                // absent checkbox means the user turned collections off.
                val collections = if (params.containsKey("aussie")) {
                    get("collections") == "on"
                } else {
                    base.collectionsEnabled
                }
                val next = base.copy(
                    tmdbKey = keep("tmdb", base.tmdbKey),
                    tmdbToken = keep("tmdbToken", base.tmdbToken),
                    fanartKey = keep("fanart", base.fanartKey),
                    tvdbKey = keep("tvdb", base.tvdbKey),
                    traktClientId = keep("traktId", base.traktClientId),
                    traktAccessToken = keep("traktToken", base.traktAccessToken),
                    simklClientId = keep("simklId", base.simklClientId),
                    m3uUrl = keep("m3u", base.m3uUrl),
                    xtreamHost = keep("xthost", base.xtreamHost),
                    xtreamUser = keep("xtuser", base.xtreamUser),
                    xtreamPass = keep("xtpass", base.xtreamPass),
                    rdKey = keep("rd", base.rdKey),
                    tbKey = keep("tb", base.tbKey),
                    pmKey = keep("pm", base.pmKey),
                    geminiKey = keep("gemini", base.geminiKey),
                    openRouterKey = keep("openrouter", base.openRouterKey),
                    fastCrwKey = keep("fastcrw", base.fastCrwKey),
                    rpdbKey = keep("rpdb", base.rpdbKey),
                    topPostersKey = keep("topposters", base.topPostersKey),
                    mdblistKey = keep("mdblist", base.mdblistKey),
                    publicMetaDbKey = keep("publicmetadb", base.publicMetaDbKey),
                    llmUrl = keep("llmUrl", base.llmUrl),
                    llmKey = keep("llmKey", base.llmKey),
                    llmModel = keep("llmModel", base.llmModel),
                    scraperUrls = keep("scraperUrls", base.scraperUrls),
                    prowlarrUrl = keep("prowlarrUrl", base.prowlarrUrl),
                    prowlarrKey = keep("prowlarrKey", base.prowlarrKey),
                    collectionsEnabled = collections,
                )
                runCatching { onUpdate(next) }
                newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", success())
            }
            else -> newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, "text/plain", "method not allowed")
        }
    }

    private fun page(badPin: Boolean = false): String {
        val checkedAttr = if (current().collectionsEnabled) " checked" else ""
        val notice = if (badPin) "<p style=\"color:#ff453a;font-weight:700\">Wrong PIN. Check the PIN shown on your TV.</p>" else ""
        return """
        <!doctype html><html><head><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
        <title>AUSSIE setup</title>
        <style>body{font-family:system-ui,sans-serif;background:#0b0908;color:#f2e4c9;margin:0;padding:20px}
        h1{color:#d99a45;letter-spacing:.05em}label{display:block;margin:12px 0 4px;font-size:12px;letter-spacing:.1em;color:#9a8a72}
        input,textarea{width:100%;padding:10px;border:1px solid #2a221b;background:#171310;color:#f2e4c9;border-radius:6px;font-size:14px}
        button{margin-top:20px;padding:12px 20px;background:#d99a45;color:#0b0908;border:0;border-radius:6px;font-weight:700;cursor:pointer}
        .row{display:grid;grid-template-columns:1fr 1fr;gap:12px}.sec{margin-top:24px;padding-top:12px;border-top:1px solid #2a221b}
        .sec h2{font-size:13px;color:#d99a45;letter-spacing:.15em;margin:0 0 8px}</style></head><body>
        <h1>AUSSIE Setup</h1>
        $notice
        <p>Complete the fields you need and leave the rest blank. Blank fields keep their current values on the TV. Theme, location, EPG, and playback settings are not affected.</p>
        <form method=post>
        <input type=hidden name=aussie value=1>
        <div class=sec><h2>TV PIN (REQUIRED)</h2>
        <label>Enter the 4-digit PIN shown on the TV</label><input name=pin inputmode=numeric maxlength=4 required placeholder="0000"></div>
        <div class=sec><h2>METADATA</h2>
        <label>TMDB API key (v3)</label><input name=tmdb placeholder="API key">
        <label>TMDB read access token (v4)</label><input name=tmdbToken placeholder="Read access token">
        <label>fanart.tv API key</label><input name=fanart placeholder="Personal API key">
        <label>TheTVDB API key (v4)</label><input name=tvdb placeholder="API key">
        <label>Trakt client ID</label><input name=traktId placeholder="Client ID">
        <label>Trakt access token</label><input name=traktToken placeholder="Access token">
        <label>Simkl client ID</label><input name=simklId placeholder="Client ID from simkl.com/settings/developer"></div>
        <div class=sec><h2>LIVE TV</h2>
        <label>M3U playlist URL</label><input name=m3u placeholder="https://...">
        <div class=row><div><label>Xtream server</label><input name=xthost placeholder="http://panel:8080"></div>
        <div><label>Xtream username</label><input name=xtuser></div></div>
        <label>Xtream password</label><input name=xtpass type=password></div>
        <div class=sec><h2>DEBRID</h2>
        <label>Real-Debrid API key</label><input name=rd>
        <label>TorBox API key</label><input name=tb></div>
        <div class=sec><h2>MORE INTEGRATIONS</h2>
        <label>Premiumize API key</label><input name=pm>
        <label>Google Gemini API key</label><input name=gemini>
        <label>OpenRouter API key</label><input name=openrouter>
        <label>fastCRW API key</label><input name=fastcrw>
        <label>RPDB API key (rating posters)</label><input name=rpdb>
        <label>TOP Posters API key</label><input name=topposters>
        <label>MDBList API key</label><input name=mdblist>
        <label>PublicMetaDB API key</label><input name=publicmetadb></div>
        <div class=sec><h2>AI</h2>
        <label>LLM base URL</label><input name=llmUrl placeholder="https://openrouter.ai/api/v1">
        <label>LLM API key</label><input name=llmKey>
        <label>LLM model</label><input name=llmModel placeholder="openai/gpt-4o-mini"></div>
        <div class=sec><h2>STREAM SOURCES</h2>
        <label>Stream source templates (one per line; supports {type} and {id})</label><textarea name=scraperUrls rows=3 placeholder="https://comet.host/{config}/stream/{type}/{id}.json"></textarea>
        <label>Prowlarr URL</label><input name=prowlarrUrl placeholder="http://prowlarr:9696">
        <label>Prowlarr API key</label><input name=prowlarrKey></div>
        <div class=sec><h2>COLLECTIONS</h2>
        <label><input type=checkbox name=collections$checkedAttr style="width:auto"> Enable collections</label></div>
        <button type=submit>Save to TV</button>
        </form></body></html>
    """.trimIndent()
    }

    private fun success(): String = """
        <!doctype html><html><head><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
        <style>body{font-family:system-ui,sans-serif;background:#0b0908;color:#7cc47f;margin:0;padding:40px;text-align:center}
        h1{color:#7cc47f}</style></head><body>
        <h1>Saved</h1><p>Your settings have been saved to the TV. You may now close this page.</p>
        <a href="/" style="color:#d99a45">Edit settings</a></body></html>
    """.trimIndent()

    companion object {
        fun wifiIp(): String {
            return try {
                val candidates = NetworkInterface.getNetworkInterfaces().asSequence()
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
            } catch (t: Throwable) {
                "127.0.0.1"
            }
        }
    }
}
