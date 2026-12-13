package com.aussie.tv.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class Prefs(
    val tmdbKey: String = "",
    /** TMDB v4 read access token. Preferred over [tmdbKey] when both are set. */
    val tmdbToken: String = "",
    val fanartKey: String = "",
    val tvdbKey: String = "",
    val traktClientId: String = "",
    val traktClientSecret: String = "",
    val traktAccessToken: String = "",
    val traktRefreshToken: String = "",
    val simklClientId: String = "",
    val simklAccessToken: String = "",
    val simklRefreshToken: String = "",
    val m3uUrl: String = "",
    /** Extra XMLTV URLs (comma or newline separated) merged into one guide. */
    val epgUrls: String = "",
    /** One saved logo per channel: "channelId<TAB>url" lines. */
    val channelLogos: String = "",
    val xtreamHost: String = "",
    val xtreamUser: String = "",
    val xtreamPass: String = "",
    /** Stalker portal address, and the MAC the provider tied to the box. */
    val stalkerUrl: String = "",
    val stalkerMac: String = "",
    /** Box model the portal is shown; empty reads as MAG250. */
    val stalkerModel: String = "",
    /**
     * Streams the provider allows at once. 0 = read the count the account
     * reports, then fall back to four. One is a single stream, so no Multiview.
     */
    val streamLimit: Int = 0,
    val rdKey: String = "",
    val tbKey: String = "",
    /** Premiumize.me: a third debrid service. */
    val pmKey: String = "",
    /** Gemini and OpenRouter stand in as ready-made language-model endpoints. */
    val geminiKey: String = "",
    val openRouterKey: String = "",
    val fastCrwKey: String = "",
    val rpdbKey: String = "",
    val topPostersKey: String = "",
    val mdblistKey: String = "",
    val publicMetaDbKey: String = "",
    val placeName: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    /** Last automatic fix, so the app opens on the right city and follows a move. */
    val autoPlaceName: String = "",
    val autoRegion: String = "",
    val autoLatitude: Double = 0.0,
    val autoLongitude: Double = 0.0,

    val theme: String = "auto",
    /** Rotates Sofadrop's movie backdrops over the theme photograph while it is installed. */
    val sofaBackdrop: Boolean = true,
    val llmUrl: String = "",
    val llmKey: String = "",
    val llmModel: String = "",
    val scraperUrls: String = "",
    val prowlarrUrl: String = "",
    val prowlarrKey: String = "",
    /** Address of the update file (update.json) the app checks for a newer AUSSIE. */
    val updateUrl: String = "",
    val collectionsEnabled: Boolean = true,
    /** Adds a categories dropdown to Home that opens an On Demand collection. */
    val homeCategories: Boolean = false,
    // Playback
    val scrobbleEnabled: Boolean = false,
    val autoSkipIntro: Boolean = true,
    val autoSkipOutro: Boolean = true,
    val aniskipEnabled: Boolean = true,
    val resumeEnabled: Boolean = true,
    val autoplayNext: Boolean = true,
    /** Live sports scorebug over IPTV games. */
    val scorebug: Boolean = true,
    /** 24-hour clocks; off shows the 12-hour dial with AM and PM. */
    val clock24: Boolean = true,
    val skipButtonSec: Int = 8,
    val seekStepSec: Int = 10,
    val autoplayCountdownSec: Int = 5,
    /** Look up host names over HTTPS instead of the ISP resolver. */
    val secureDns: Boolean = false,
    /**
     * Optional local/external PO token provider endpoint for YouTube playback.
     * Disabled when blank. If set, AUSSIE GETs `{url}?videoId=...` and expects a
     * plain token string or JSON {"poToken":"..."}.
     */
    val tubePoTokenUrl: String = "",
    /**
     * Free-to-air TV with no account: used only while no M3U or Xtream is
     * set, so Live TV, the guide and the sports scan work on a bare install.
     */
    val freeTv: Boolean = true,
    /** Soft click and move sounds on remote actions. */
    val uiClicks: Boolean = true,
    /** Panel material: off / frosted / crystal / oled (see ui.GlassStyle). */
    val glassStyle: String = "frosted",
    /** Optional video (HLS/MP4) played behind the screensaver. Blank = theme photos. */
    val screensaverVideoUrl: String = "",
    /** Publish in-progress titles to Android TV's Watch Next row. */
    val watchNext: Boolean = true,
) {
    /** The viewer entered a playlist or an Xtream login. */
    val hasOwnIptv: Boolean
        get() = m3uUrl.isNotBlank() ||
            (xtreamHost.isNotBlank() && xtreamUser.isNotBlank() && xtreamPass.isNotBlank()) ||
            (stalkerUrl.isNotBlank() && stalkerMac.isNotBlank())
    /** Live TV has a source: the viewer's own, or the keyless free-to-air list. */
    val hasIptv: Boolean get() = hasOwnIptv || freeTv
    val usesFreeTv: Boolean get() = !hasOwnIptv && freeTv
    val hasDebrid: Boolean get() = rdKey.isNotBlank() || tbKey.isNotBlank() || pmKey.isNotBlank()

    /** The language-model endpoint: the viewer's own, else OpenRouter's, else Gemini's OpenAI-compatible one. */
    val llmEndpoint: String
        get() = llmUrl.ifBlank {
            when {
                openRouterKey.isNotBlank() -> "https://openrouter.ai/api/v1"
                geminiKey.isNotBlank() -> "https://generativelanguage.googleapis.com/v1beta/openai"
                else -> ""
            }
        }

    /** Its key, chosen the same way. */
    val llmSecret: String get() = llmKey.ifBlank { openRouterKey.ifBlank { geminiKey } }
    val hasPlace: Boolean get() = latitude != 0.0 || longitude != 0.0
    val hasMetadata: Boolean get() = tmdbKey.isNotBlank() || tmdbToken.isNotBlank()
    val hasTrakt: Boolean get() = traktClientId.isNotBlank() && traktAccessToken.isNotBlank()
    val hasSimkl: Boolean get() = simklClientId.isNotBlank() && simklAccessToken.isNotBlank()
}

class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences("aussie", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load().also { Http.secureDns = it.secureDns })
    val state: StateFlow<Prefs> = _state
    val current: Prefs get() = _state.value

    private fun load(): Prefs = Prefs(
        tmdbKey = prefs.getString("tmdb", "").orEmpty(),
        tmdbToken = prefs.getString("tmdbToken", "").orEmpty(),
        fanartKey = prefs.getString("fanart", "").orEmpty(),
        tvdbKey = prefs.getString("tvdb", "").orEmpty(),
        traktClientId = prefs.getString("traktId", "").orEmpty(),
        traktClientSecret = prefs.getString("traktSecret", "").orEmpty(),
        traktAccessToken = prefs.getString("traktToken", "").orEmpty(),
        traktRefreshToken = prefs.getString("traktRefresh", "").orEmpty(),
        simklClientId = prefs.getString("simklId", "").orEmpty(),
        simklAccessToken = prefs.getString("simklToken", "").orEmpty(),
        simklRefreshToken = prefs.getString("simklRefresh", "").orEmpty(),
        m3uUrl = prefs.getString("m3u", "").orEmpty(),
        epgUrls = prefs.getString("epgUrls", "").orEmpty(),
        channelLogos = prefs.getString("channelLogos", "").orEmpty(),
        xtreamHost = prefs.getString("xthost", "").orEmpty(),
        xtreamUser = prefs.getString("xtuser", "").orEmpty(),
        xtreamPass = prefs.getString("xtpass", "").orEmpty(),
        stalkerUrl = prefs.getString("stalkerUrl", "").orEmpty(),
        stalkerMac = prefs.getString("stalkerMac", "").orEmpty(),
        stalkerModel = prefs.getString("stalkerModel", "").orEmpty(),
        streamLimit = prefs.getInt("streamLimit", 0),
        rdKey = prefs.getString("rd", "").orEmpty(),
        tbKey = prefs.getString("tb", "").orEmpty(),
        pmKey = prefs.getString("pm", "").orEmpty(),
        geminiKey = prefs.getString("gemini", "").orEmpty(),
        openRouterKey = prefs.getString("openrouter", "").orEmpty(),
        fastCrwKey = prefs.getString("fastcrw", "").orEmpty(),
        rpdbKey = prefs.getString("rpdb", "").orEmpty(),
        topPostersKey = prefs.getString("topposters", "").orEmpty(),
        mdblistKey = prefs.getString("mdblist", "").orEmpty(),
        publicMetaDbKey = prefs.getString("publicmetadb", "").orEmpty(),
        placeName = prefs.getString("place", "").orEmpty(),
        latitude = prefs.getFloat("lat", 0f).toDouble(),
        longitude = prefs.getFloat("lon", 0f).toDouble(),
        autoPlaceName = prefs.getString("autoPlace", "").orEmpty(),
        autoRegion = prefs.getString("autoRegion", "").orEmpty(),
        autoLatitude = prefs.getFloat("autoLat", 0f).toDouble(),
        autoLongitude = prefs.getFloat("autoLon", 0f).toDouble(),
        theme = prefs.getString("theme", "auto") ?: "auto",
        sofaBackdrop = prefs.getBoolean("sofaBackdrop", true),
        llmUrl = prefs.getString("llmUrl", "").orEmpty(),
        llmKey = prefs.getString("llmKey", "").orEmpty(),
        llmModel = prefs.getString("llmModel", "").orEmpty(),
        scraperUrls = prefs.getString("scraperUrls", "").orEmpty(),
        prowlarrUrl = prefs.getString("prowlarrUrl", "").orEmpty(),
        prowlarrKey = prefs.getString("prowlarrKey", "").orEmpty(),
        updateUrl = prefs.getString("updateUrl", "").orEmpty(),
        collectionsEnabled = prefs.getBoolean("collections", true),
        homeCategories = prefs.getBoolean("homeCategories", false),
        scrobbleEnabled = prefs.getBoolean("scrobble", false),
        autoSkipIntro = prefs.getBoolean("autoSkipIntro", true),
        autoSkipOutro = prefs.getBoolean("autoSkipOutro", true),
        aniskipEnabled = prefs.getBoolean("aniskip", true),
        resumeEnabled = prefs.getBoolean("resume", true),
        autoplayNext = prefs.getBoolean("autoplayNext", true),
        scorebug = prefs.getBoolean("scorebug", true),
        clock24 = prefs.getBoolean("clock24", true),
        skipButtonSec = prefs.getInt("skipButtonSec", 8),
        seekStepSec = prefs.getInt("seekStepSec", 10),
        autoplayCountdownSec = prefs.getInt("autoplaySec", 5),
        secureDns = prefs.getBoolean("secureDns", false),
        tubePoTokenUrl = prefs.getString("tubePoTokenUrl", "").orEmpty(),
        freeTv = prefs.getBoolean("freeTv", true),
        uiClicks = prefs.getBoolean("uiClicks", true),
        glassStyle = prefs.getString("glassStyle", "frosted") ?: "frosted",
        screensaverVideoUrl = prefs.getString("screensaverVideoUrl", "").orEmpty(),
        watchNext = prefs.getBoolean("watchNext", true),
    )

    @Synchronized
    fun update(transform: (Prefs) -> Prefs) {
        val raw = transform(_state.value)
        val next = raw.copy(tubePoTokenUrl = raw.tubePoTokenUrl.trim())
        prefs.edit()
            .putString("tmdb", next.tmdbKey)
            .putString("tmdbToken", next.tmdbToken)
            .putString("fanart", next.fanartKey)
            .putString("tvdb", next.tvdbKey)
            .putString("traktId", next.traktClientId)
            .putString("traktSecret", next.traktClientSecret)
            .putString("traktToken", next.traktAccessToken)
            .putString("traktRefresh", next.traktRefreshToken)
            .putString("simklId", next.simklClientId)
            .putString("simklToken", next.simklAccessToken)
            .putString("simklRefresh", next.simklRefreshToken)
            .putString("m3u", next.m3uUrl)
            .putString("epgUrls", next.epgUrls)
            .putString("channelLogos", next.channelLogos)
            .putString("xthost", next.xtreamHost)
            .putString("xtuser", next.xtreamUser)
            .putString("xtpass", next.xtreamPass)
            .putString("stalkerUrl", next.stalkerUrl)
            .putString("stalkerMac", next.stalkerMac)
            .putString("stalkerModel", next.stalkerModel)
            .putInt("streamLimit", next.streamLimit)
            .putString("rd", next.rdKey)
            .putString("tb", next.tbKey)
            .putString("pm", next.pmKey)
            .putString("gemini", next.geminiKey)
            .putString("openrouter", next.openRouterKey)
            .putString("fastcrw", next.fastCrwKey)
            .putString("rpdb", next.rpdbKey)
            .putString("topposters", next.topPostersKey)
            .putString("mdblist", next.mdblistKey)
            .putString("publicmetadb", next.publicMetaDbKey)
            .putString("place", next.placeName)
            .putFloat("lat", next.latitude.toFloat())
            .putFloat("lon", next.longitude.toFloat())
            .putString("autoPlace", next.autoPlaceName)
            .putString("autoRegion", next.autoRegion)
            .putFloat("autoLat", next.autoLatitude.toFloat())
            .putFloat("autoLon", next.autoLongitude.toFloat())
            .putString("theme", next.theme)
            .putBoolean("sofaBackdrop", next.sofaBackdrop)
            .putString("llmUrl", next.llmUrl)
            .putString("llmKey", next.llmKey)
            .putString("llmModel", next.llmModel)
            .putString("scraperUrls", next.scraperUrls)
            .putString("prowlarrUrl", next.prowlarrUrl)
            .putString("prowlarrKey", next.prowlarrKey)
            .putString("updateUrl", next.updateUrl)
            .putBoolean("collections", next.collectionsEnabled)
            .putBoolean("homeCategories", next.homeCategories)
            .putBoolean("scrobble", next.scrobbleEnabled)
            .putBoolean("autoSkipIntro", next.autoSkipIntro)
            .putBoolean("autoSkipOutro", next.autoSkipOutro)
            .putBoolean("aniskip", next.aniskipEnabled)
            .putBoolean("resume", next.resumeEnabled)
            .putBoolean("autoplayNext", next.autoplayNext)
            .putBoolean("scorebug", next.scorebug)
            .putBoolean("clock24", next.clock24)
            .putInt("skipButtonSec", next.skipButtonSec)
            .putInt("seekStepSec", next.seekStepSec)
            .putInt("autoplaySec", next.autoplayCountdownSec)
            .putBoolean("secureDns", next.secureDns)
            .putString("tubePoTokenUrl", next.tubePoTokenUrl)
            .putBoolean("freeTv", next.freeTv)
            .putBoolean("uiClicks", next.uiClicks)
            .putString("glassStyle", next.glassStyle)
            .putString("screensaverVideoUrl", next.screensaverVideoUrl)
            .putBoolean("watchNext", next.watchNext)
            .apply()
        Http.secureDns = next.secureDns
        _state.value = next
    }
}
