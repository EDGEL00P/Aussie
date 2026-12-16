package com.aussie.tv.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Canonical numeric bounds shared by [SettingsStore], [ConfigImport], and TV Settings steppers. */
object PrefBounds {
    val SKIP_SEC = 2..30
    val SEEK_SEC = 5..60
    val AUTOPLAY_SEC = 3..20
    val STREAM_LIMIT = 0..4
}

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
    /** One manual guide link per channel: "channelId<TAB>epgId" lines. */
    val epgOverrides: String = "",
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
    /**
     * Real-Debrid device-flow sign-in (RdAuth): the OAuth client bound to the
     * account, the refresh token behind it, and the access token's age and
     * lifetime. A hand-pasted private API token leaves all four blank.
     */
    val rdClientId: String = "",
    val rdClientSecret: String = "",
    val rdRefreshToken: String = "",
    val rdTokenAt: Long = 0L,
    val rdTokenIn: Long = 0L,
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
    /** Spoiler mode: every score shows a dash instead of the number, until the viewer watches. */
    val spoilerFree: Boolean = false,
    /** Keep subtitles off by default unless the user opts in or turns them on in the player. */
    val subtitlesByDefault: Boolean = false,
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
    /** Optional video (HLS/MP4) played behind the screensaver. Blank = theme photos. */
    val screensaverVideoUrl: String = "",
    /** Publish in-progress titles to Android TV's Watch Next row. */
    val watchNext: Boolean = true,
    /** Switch TV display refresh rate to match video frame rate during full-screen playback. */
    val matchFrameRate: Boolean = true,
    /** Only switch between 50 Hz and 60 Hz families (leave 24p on the display's native rate). */
    val matchFrameRateOnly5060: Boolean = false,
    /** Opt-in HDMI surround passthrough (Dolby/DTS bitstream) for full-screen playback. */
    val hdmiPassthrough: Boolean = false,
    /** Persisted full-screen scaling mode (see VideoFit). */
    val videoFit: String = "fit",
    /** Optional external video player package name (VLC, Vimu, MX Player, Just Player). Blank = built-in. */
    val externalPlayerPkg: String = "",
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

    fun sanitized(): Prefs = copy(
        streamLimit = streamLimit.coerceIn(PrefBounds.STREAM_LIMIT),
        skipButtonSec = skipButtonSec.coerceIn(PrefBounds.SKIP_SEC),
        seekStepSec = seekStepSec.coerceIn(PrefBounds.SEEK_SEC),
        autoplayCountdownSec = autoplayCountdownSec.coerceIn(PrefBounds.AUTOPLAY_SEC),
        latitude = latitude.takeIf { it.isFinite() } ?: 0.0,
        longitude = longitude.takeIf { it.isFinite() } ?: 0.0,
        autoLatitude = autoLatitude.takeIf { it.isFinite() } ?: 0.0,
        autoLongitude = autoLongitude.takeIf { it.isFinite() } ?: 0.0,
        tubePoTokenUrl = tubePoTokenUrl.trim(),
    )
}

class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences("aussie", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load().also {
        Http.secureDns = it.secureDns
        clock24Default = it.clock24
    })
    val state: StateFlow<Prefs> = _state
    val current: Prefs get() = _state.value

    /** Debrid, Trakt and Simkl secrets plus the Xtream password: encrypted at rest via [SecurePrefs]. */
    private val SECRET_PREF_NAMES = listOf(
        "rd", "tb", "pm", "rdClientId", "rdClientSecret", "rdRefreshToken",
        "traktSecret", "traktToken", "traktRefresh", "simklToken", "simklRefresh", "xtpass",
    )

    init {
        // Debrid keys written before SecurePrefs sit in the clear: re-store
        // them encrypted once. Encryption needs the Keystore, so a failure
        // (fresh unit-test JVM, broken Keystore) keeps the plain value.
        runCatching {
            val editor = prefs.edit()
            for (name in SECRET_PREF_NAMES) {
                val raw = prefs.getString(name, "").orEmpty()
                if (raw.isBlank() || raw.startsWith("v1:")) continue
                SecurePrefs.encrypt(raw)?.let { editor.putString(name, it) }
            }
            editor.apply()
        }
    }

    private fun secret(name: String): String {
        val stored = prefs.getString(name, "").orEmpty()
        if (stored.isEmpty()) return ""
        val value = SecurePrefs.decrypt(stored)
        if (value == null && stored.startsWith("v1:")) {
            // The Keystore key was lost (e.g. after an OS update): the ciphertext is
            // dead. Log the pref name only; the sign-in screens show the viewer out.
            Log.w("SettingsStore", "secret '$name' is undecryptable; treated as signed out")
        }
        return value.orEmpty()
    }

    /**
     * Encrypts a non-blank secret up front so a keystore failure aborts before any prefs write.
     * A secret the transform left unchanged reuses the stored ciphertext, so an unrelated
     * toggle (say, the clock) doesn't run the Keystore twelve times on every write.
     */
    private fun encryptedSecret(name: String, value: String, previous: String, stored: String): String {
        if (value.isBlank()) return ""
        if (value == previous && stored.isNotEmpty()) return stored
        return SecurePrefs.encrypt(value)
            ?: throw IllegalStateException("Can't secure $name on this device (keystore unavailable).")
    }

    private fun load(): Prefs = Prefs(
        tmdbKey = prefs.getString("tmdb", "").orEmpty(),
        tmdbToken = prefs.getString("tmdbToken", "").orEmpty(),
        fanartKey = prefs.getString("fanart", "").orEmpty(),
        tvdbKey = prefs.getString("tvdb", "").orEmpty(),
        traktClientId = prefs.getString("traktId", "").orEmpty(),
        traktClientSecret = secret("traktSecret"),
        traktAccessToken = secret("traktToken"),
        traktRefreshToken = secret("traktRefresh"),
        simklClientId = prefs.getString("simklId", "").orEmpty(),
        simklAccessToken = secret("simklToken"),
        simklRefreshToken = secret("simklRefresh"),
        m3uUrl = prefs.getString("m3u", "").orEmpty(),
        epgUrls = prefs.getString("epgUrls", "").orEmpty(),
        channelLogos = prefs.getString("channelLogos", "").orEmpty(),
        epgOverrides = prefs.getString("epgOverrides", "").orEmpty(),
        xtreamHost = prefs.getString("xthost", "").orEmpty(),
        xtreamUser = prefs.getString("xtuser", "").orEmpty(),
        xtreamPass = secret("xtpass"),
        stalkerUrl = prefs.getString("stalkerUrl", "").orEmpty(),
        stalkerMac = prefs.getString("stalkerMac", "").orEmpty(),
        stalkerModel = prefs.getString("stalkerModel", "").orEmpty(),
        streamLimit = prefs.getInt("streamLimit", 0),
        rdKey = secret("rd"),
        tbKey = secret("tb"),
        pmKey = secret("pm"),
        rdClientId = secret("rdClientId"),
        rdClientSecret = secret("rdClientSecret"),
        rdRefreshToken = secret("rdRefreshToken"),
        rdTokenAt = prefs.getLong("rdTokenAt", 0L),
        rdTokenIn = prefs.getLong("rdTokenIn", 0L),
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
        spoilerFree = prefs.getBoolean("spoilerFree", false),
        subtitlesByDefault = prefs.getBoolean("subtitlesByDefault", false),
        clock24 = prefs.getBoolean("clock24", true),
        skipButtonSec = prefs.getInt("skipButtonSec", 8),
        seekStepSec = prefs.getInt("seekStepSec", 10),
        autoplayCountdownSec = prefs.getInt("autoplaySec", 5),
        secureDns = prefs.getBoolean("secureDns", false),
        tubePoTokenUrl = prefs.getString("tubePoTokenUrl", "").orEmpty(),
        freeTv = prefs.getBoolean("freeTv", true),
        uiClicks = prefs.getBoolean("uiClicks", true),
        screensaverVideoUrl = prefs.getString("screensaverVideoUrl", "").orEmpty(),
        watchNext = prefs.getBoolean("watchNext", true),
        matchFrameRate = prefs.getBoolean("matchFrameRate", true),
        matchFrameRateOnly5060 = prefs.getBoolean("matchFrameRateOnly5060", false),
        hdmiPassthrough = prefs.getBoolean("hdmiPassthrough", false),
        videoFit = prefs.getString("videoFit", "fit") ?: "fit",
        externalPlayerPkg = prefs.getString("externalPlayerPkg", "").orEmpty(),
    ).sanitized()

    @Synchronized
    fun update(transform: (Prefs) -> Prefs) {
        val current = _state.value
        val next = transform(current).sanitized()
        fun secret(name: String, value: String, previous: String) =
            encryptedSecret(name, value, previous, prefs.getString(name, "").orEmpty())
        val secrets = linkedMapOf(
            "rd" to secret("rd", next.rdKey, current.rdKey),
            "tb" to secret("tb", next.tbKey, current.tbKey),
            "pm" to secret("pm", next.pmKey, current.pmKey),
            "rdClientId" to secret("rdClientId", next.rdClientId, current.rdClientId),
            "rdClientSecret" to secret("rdClientSecret", next.rdClientSecret, current.rdClientSecret),
            "rdRefreshToken" to secret("rdRefreshToken", next.rdRefreshToken, current.rdRefreshToken),
            "traktSecret" to secret("traktSecret", next.traktClientSecret, current.traktClientSecret),
            "traktToken" to secret("traktToken", next.traktAccessToken, current.traktAccessToken),
            "traktRefresh" to secret("traktRefresh", next.traktRefreshToken, current.traktRefreshToken),
            "simklToken" to secret("simklToken", next.simklAccessToken, current.simklAccessToken),
            "simklRefresh" to secret("simklRefresh", next.simklRefreshToken, current.simklRefreshToken),
            "xtpass" to secret("xtpass", next.xtreamPass, current.xtreamPass),
        )
        prefs.edit {
            putString("tmdb", next.tmdbKey)
            putString("tmdbToken", next.tmdbToken)
            putString("fanart", next.fanartKey)
            putString("tvdb", next.tvdbKey)
            putString("traktId", next.traktClientId)
            putString("traktSecret", secrets.getValue("traktSecret"))
            putString("traktToken", secrets.getValue("traktToken"))
            putString("traktRefresh", secrets.getValue("traktRefresh"))
            putString("simklId", next.simklClientId)
            putString("simklToken", secrets.getValue("simklToken"))
            putString("simklRefresh", secrets.getValue("simklRefresh"))
            putString("m3u", next.m3uUrl)
            putString("epgUrls", next.epgUrls)
            putString("channelLogos", next.channelLogos)
            putString("epgOverrides", next.epgOverrides)
            putString("xthost", next.xtreamHost)
            putString("xtuser", next.xtreamUser)
            putString("xtpass", secrets.getValue("xtpass"))
            putString("stalkerUrl", next.stalkerUrl)
            putString("stalkerMac", next.stalkerMac)
            putString("stalkerModel", next.stalkerModel)
            putInt("streamLimit", next.streamLimit)
            putString("rd", secrets.getValue("rd"))
            putString("tb", secrets.getValue("tb"))
            putString("pm", secrets.getValue("pm"))
            putString("rdClientId", secrets.getValue("rdClientId"))
            putString("rdClientSecret", secrets.getValue("rdClientSecret"))
            putString("rdRefreshToken", secrets.getValue("rdRefreshToken"))
            putLong("rdTokenAt", next.rdTokenAt)
            putLong("rdTokenIn", next.rdTokenIn)
            putString("gemini", next.geminiKey)
            putString("openrouter", next.openRouterKey)
            putString("fastcrw", next.fastCrwKey)
            putString("rpdb", next.rpdbKey)
            putString("topposters", next.topPostersKey)
            putString("mdblist", next.mdblistKey)
            putString("publicmetadb", next.publicMetaDbKey)
            putString("place", next.placeName)
            putFloat("lat", next.latitude.toFloat())
            putFloat("lon", next.longitude.toFloat())
            putString("autoPlace", next.autoPlaceName)
            putString("autoRegion", next.autoRegion)
            putFloat("autoLat", next.autoLatitude.toFloat())
            putFloat("autoLon", next.autoLongitude.toFloat())
            putString("llmUrl", next.llmUrl)
            putString("llmKey", next.llmKey)
            putString("llmModel", next.llmModel)
            putString("scraperUrls", next.scraperUrls)
            putString("prowlarrUrl", next.prowlarrUrl)
            putString("prowlarrKey", next.prowlarrKey)
            putString("updateUrl", next.updateUrl)
            putBoolean("collections", next.collectionsEnabled)
            putBoolean("homeCategories", next.homeCategories)
            putBoolean("scrobble", next.scrobbleEnabled)
            putBoolean("autoSkipIntro", next.autoSkipIntro)
            putBoolean("autoSkipOutro", next.autoSkipOutro)
            putBoolean("aniskip", next.aniskipEnabled)
            putBoolean("resume", next.resumeEnabled)
            putBoolean("autoplayNext", next.autoplayNext)
            putBoolean("scorebug", next.scorebug)
            putBoolean("spoilerFree", next.spoilerFree)
            putBoolean("subtitlesByDefault", next.subtitlesByDefault)
            putBoolean("clock24", next.clock24)
            putInt("skipButtonSec", next.skipButtonSec)
            putInt("seekStepSec", next.seekStepSec)
            putInt("autoplaySec", next.autoplayCountdownSec)
            putBoolean("secureDns", next.secureDns)
            putString("tubePoTokenUrl", next.tubePoTokenUrl)
            putBoolean("freeTv", next.freeTv)
            putBoolean("uiClicks", next.uiClicks)
            putString("screensaverVideoUrl", next.screensaverVideoUrl)
            putBoolean("watchNext", next.watchNext)
            putBoolean("matchFrameRate", next.matchFrameRate)
            putBoolean("matchFrameRateOnly5060", next.matchFrameRateOnly5060)
            putBoolean("hdmiPassthrough", next.hdmiPassthrough)
            putString("videoFit", next.videoFit)
            putString("externalPlayerPkg", next.externalPlayerPkg)
        }
        Http.secureDns = next.secureDns
        clock24Default = next.clock24
        _state.value = next
    }

    companion object {
        fun parseEpgOverrides(raw: String): Map<String, String> {
            if (raw.isBlank()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            raw.lineSequence().forEach { line ->
                val tab = line.indexOf('\t')
                if (tab > 0 && tab < line.lastIndex) {
                    val channelId = line.substring(0, tab).trim()
                    val epgId = line.substring(tab + 1).trim()
                    if (channelId.isNotEmpty() && epgId.isNotEmpty()) out[channelId] = epgId
                }
            }
            return out
        }

        fun formatEpgOverrides(map: Map<String, String>): String =
            map.entries
                .mapNotNull { (k, v) ->
                    val cleanKey = k.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').trim()
                    val cleanVal = v.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').trim()
                    if (cleanKey.isNotEmpty() && cleanVal.isNotEmpty()) "$cleanKey\t$cleanVal" else null
                }
                .joinToString("\n")
    }
}
