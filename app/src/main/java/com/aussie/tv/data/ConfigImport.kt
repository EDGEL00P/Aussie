package com.aussie.tv.data

import org.json.JSONObject

/**
 * Import an AUSSIE config from a JSON file or a URL that returns JSON.
 *
 * Only the keys present in the JSON are applied. Everything else keeps the
 * value it has now, so an import never resets the theme, the location, the
 * extra EPG URLs or the playback settings. A key that is present but empty
 * clears that field.
 */
object ConfigImport {

    /**
     * Parses [text] once, unwrapping a [BackupStore] `{"settings":{...}}` envelope when present,
     * and rejects objects that contain zero recognized AUSSIE keys.
     */
    fun extractSettingsObject(text: String): JSONObject {
        val root = JSONObject(text)
        val settingsObj = root.optJSONObject("settings")
        val target = settingsObj ?: root
        if (!hasRecognizedKeys(target)) {
            throw IllegalArgumentException("No recognized AUSSIE settings found in JSON.")
        }
        return target
    }

    internal fun hasRecognizedKeys(o: JSONObject): Boolean =
        KNOWN_KEYS.any { o.has(it) }

    fun applyJson(o: JSONObject, base: Prefs = Prefs()): Prefs {
        fun s(key: String, old: String) = if (o.has(key)) o.str(key, "").trim() else old
        fun b(key: String, old: Boolean) = if (o.has(key) && !o.isNull(key)) o.optBoolean(key, old) else old
        fun i(key: String, old: Int) = if (o.has(key) && !o.isNull(key)) o.optInt(key, old) else old
        fun l(key: String, old: Long) = if (o.has(key) && !o.isNull(key)) o.optLong(key, old) else old
        fun d(key: String, old: Double) = if (o.has(key) && !o.isNull(key)) o.optDouble(key, old).takeIf { it.isFinite() } ?: old else old
        val collections = when {
            o.has("collectionsEnabled") && !o.isNull("collectionsEnabled") -> o.optBoolean("collectionsEnabled", base.collectionsEnabled)
            o.has("collections") && !o.isNull("collections") -> o.optBoolean("collections", base.collectionsEnabled)
            else -> base.collectionsEnabled
        }
        return base.copy(
            tmdbKey = s("tmdb", base.tmdbKey),
            tmdbToken = s("tmdbToken", base.tmdbToken),
            fanartKey = s("fanart", base.fanartKey),
            tvdbKey = s("tvdb", base.tvdbKey),
            traktClientId = s("traktId", base.traktClientId),
            traktClientSecret = s("traktSecret", base.traktClientSecret),
            traktAccessToken = s("traktToken", base.traktAccessToken),
            traktRefreshToken = s("traktRefresh", base.traktRefreshToken),
            simklClientId = s("simklId", base.simklClientId),
            simklAccessToken = s("simklToken", base.simklAccessToken),
            simklRefreshToken = s("simklRefresh", base.simklRefreshToken),
            m3uUrl = s("m3u", base.m3uUrl),
            epgUrls = s("epgUrls", base.epgUrls),
            epgOverrides = s("epgOverrides", base.epgOverrides),
            channelLogos = s("channelLogos", base.channelLogos),
            xtreamHost = s("xthost", base.xtreamHost),
            xtreamUser = s("xtuser", base.xtreamUser),
            xtreamPass = s("xtpass", base.xtreamPass),
            stalkerUrl = s("stalkerUrl", base.stalkerUrl),
            stalkerMac = s("stalkerMac", base.stalkerMac),
            stalkerModel = s("stalkerModel", base.stalkerModel),
            streamLimit = i("streamLimit", base.streamLimit),
            rdKey = s("rd", base.rdKey),
            rdClientId = s("rdClientId", base.rdClientId),
            rdClientSecret = s("rdClientSecret", base.rdClientSecret),
            rdRefreshToken = s("rdRefreshToken", base.rdRefreshToken),
            rdTokenAt = l("rdTokenAt", base.rdTokenAt),
            rdTokenIn = l("rdTokenIn", base.rdTokenIn),
            tbKey = s("tb", base.tbKey),
            pmKey = s("pm", base.pmKey),
            geminiKey = s("gemini", base.geminiKey),
            openRouterKey = s("openrouter", base.openRouterKey),
            fastCrwKey = s("fastcrw", base.fastCrwKey),
            rpdbKey = s("rpdb", base.rpdbKey),
            topPostersKey = s("topposters", base.topPostersKey),
            mdblistKey = s("mdblist", base.mdblistKey),
            publicMetaDbKey = s("publicmetadb", base.publicMetaDbKey),
            placeName = s("place", base.placeName),
            autoPlaceName = s("autoPlace", base.autoPlaceName),
            autoRegion = s("autoRegion", base.autoRegion),
            autoLatitude = d("autoLat", base.autoLatitude),
            autoLongitude = d("autoLon", base.autoLongitude),
            latitude = d("lat", base.latitude),
            longitude = d("lon", base.longitude),
            llmUrl = s("llmUrl", base.llmUrl),
            llmKey = s("llmKey", base.llmKey),
            llmModel = s("llmModel", base.llmModel),
            scraperUrls = s("scraperUrls", base.scraperUrls),
            prowlarrUrl = s("prowlarrUrl", base.prowlarrUrl),
            prowlarrKey = s("prowlarrKey", base.prowlarrKey),
            updateUrl = s("updateUrl", base.updateUrl),
            collectionsEnabled = collections,
            homeCategories = b("homeCategories", base.homeCategories),
            scrobbleEnabled = b("scrobble", base.scrobbleEnabled),
            autoSkipIntro = b("autoSkipIntro", base.autoSkipIntro),
            autoSkipOutro = b("autoSkipOutro", base.autoSkipOutro),
            aniskipEnabled = b("aniskip", base.aniskipEnabled),
            resumeEnabled = b("resume", base.resumeEnabled),
            subtitlesByDefault = b("subtitlesByDefault", base.subtitlesByDefault),
            autoplayNext = b("autoplayNext", base.autoplayNext),
            scorebug = b("scorebug", base.scorebug),
            spoilerFree = b("spoilerFree", base.spoilerFree),
            clock24 = b("clock24", base.clock24),
            skipButtonSec = i("skipButtonSec", base.skipButtonSec),
            seekStepSec = i("seekStepSec", base.seekStepSec),
            autoplayCountdownSec = i("autoplaySec", base.autoplayCountdownSec),
            secureDns = b("secureDns", base.secureDns),
            tubePoTokenUrl = s("tubePoTokenUrl", base.tubePoTokenUrl),
            freeTv = b("freeTv", base.freeTv),
            uiClicks = b("uiClicks", base.uiClicks),
            screensaverVideoUrl = s("screensaverVideoUrl", base.screensaverVideoUrl),
            watchNext = b("watchNext", base.watchNext),
            matchFrameRate = b("matchFrameRate", base.matchFrameRate),
            matchFrameRateOnly5060 = b("matchFrameRateOnly5060", base.matchFrameRateOnly5060),
            hdmiPassthrough = b("hdmiPassthrough", base.hdmiPassthrough),
            videoFit = s("videoFit", base.videoFit),
            externalPlayerPkg = s("externalPlayerPkg", base.externalPlayerPkg),
        ).sanitized()
    }

    fun toJson(prefs: Prefs, includeSecrets: Boolean = false): String = JSONObject().apply {
        put("tmdb", prefs.tmdbKey)
        put("tmdbToken", prefs.tmdbToken)
        put("fanart", prefs.fanartKey)
        put("tvdb", prefs.tvdbKey)
        put("traktId", prefs.traktClientId)
        put("traktSecret", prefs.traktClientSecret)
        put("traktToken", prefs.traktAccessToken)
        put("traktRefresh", prefs.traktRefreshToken)
        put("simklId", prefs.simklClientId)
        put("simklToken", prefs.simklAccessToken)
        put("simklRefresh", prefs.simklRefreshToken)
        put("m3u", prefs.m3uUrl)
        put("epgUrls", prefs.epgUrls)
        put("epgOverrides", prefs.epgOverrides)
        put("channelLogos", prefs.channelLogos)
        put("xthost", prefs.xtreamHost)
        put("xtuser", prefs.xtreamUser)
        put("xtpass", prefs.xtreamPass)
        put("stalkerUrl", prefs.stalkerUrl)
        put("stalkerMac", prefs.stalkerMac)
        put("stalkerModel", prefs.stalkerModel)
        put("streamLimit", prefs.streamLimit)
        put("rd", prefs.rdKey)
        put("rdClientId", prefs.rdClientId)
        put("rdClientSecret", prefs.rdClientSecret)
        put("rdRefreshToken", prefs.rdRefreshToken)
        put("rdTokenAt", prefs.rdTokenAt)
        put("rdTokenIn", prefs.rdTokenIn)
        put("tb", prefs.tbKey)
        put("pm", prefs.pmKey)
        put("gemini", prefs.geminiKey)
        put("openrouter", prefs.openRouterKey)
        put("fastcrw", prefs.fastCrwKey)
        put("rpdb", prefs.rpdbKey)
        put("topposters", prefs.topPostersKey)
        put("mdblist", prefs.mdblistKey)
        put("publicmetadb", prefs.publicMetaDbKey)
        put("place", prefs.placeName)
        put("autoPlace", prefs.autoPlaceName)
        put("autoRegion", prefs.autoRegion)
        put("autoLat", prefs.autoLatitude)
        put("autoLon", prefs.autoLongitude)
        put("lat", prefs.latitude)
        put("lon", prefs.longitude)
        put("llmUrl", prefs.llmUrl)
        put("llmKey", prefs.llmKey)
        put("llmModel", prefs.llmModel)
        put("scraperUrls", prefs.scraperUrls)
        put("prowlarrUrl", prefs.prowlarrUrl)
        put("prowlarrKey", prefs.prowlarrKey)
        put("updateUrl", prefs.updateUrl)
        put("collectionsEnabled", prefs.collectionsEnabled)
        put("homeCategories", prefs.homeCategories)
        put("freeTv", prefs.freeTv)
        put("scrobble", prefs.scrobbleEnabled)
        put("autoSkipIntro", prefs.autoSkipIntro)
        put("autoSkipOutro", prefs.autoSkipOutro)
        put("aniskip", prefs.aniskipEnabled)
        put("resume", prefs.resumeEnabled)
        put("subtitlesByDefault", prefs.subtitlesByDefault)
        put("autoplayNext", prefs.autoplayNext)
        put("scorebug", prefs.scorebug)
        put("spoilerFree", prefs.spoilerFree)
        put("clock24", prefs.clock24)
        put("skipButtonSec", prefs.skipButtonSec)
        put("seekStepSec", prefs.seekStepSec)
        put("autoplaySec", prefs.autoplayCountdownSec)
        put("secureDns", prefs.secureDns)
        put("tubePoTokenUrl", prefs.tubePoTokenUrl)
        put("uiClicks", prefs.uiClicks)
        put("screensaverVideoUrl", prefs.screensaverVideoUrl)
        put("watchNext", prefs.watchNext)
        put("matchFrameRate", prefs.matchFrameRate)
        put("matchFrameRateOnly5060", prefs.matchFrameRateOnly5060)
        put("hdmiPassthrough", prefs.hdmiPassthrough)
        put("videoFit", prefs.videoFit)
        put("externalPlayerPkg", prefs.externalPlayerPkg)
    }.let { o ->
        if (!includeSecrets) SECRET_KEYS.forEach { o.remove(it) }
        o.toString(2)
    }

    /**
     * Keys, sign-ins, credential-bearing URLs (docs/secrets.md), and exact coordinates
     * that must never be written to world-readable backups.
     */
    internal val SECRET_KEYS: Set<String> = setOf(
        "tmdb", "tmdbToken", "fanart", "tvdb",
        "traktId", "traktSecret", "traktToken", "traktRefresh",
        "simklId", "simklToken", "simklRefresh",
        "m3u", "epgUrls", "xthost", "xtuser", "xtpass", "stalkerUrl", "stalkerMac",
        "rd", "tb", "pm", "rdClientId", "rdClientSecret", "rdRefreshToken",
        "gemini", "openrouter", "fastcrw", "rpdb", "topposters", "mdblist", "publicmetadb",
        "llmUrl", "llmKey", "scraperUrls", "prowlarrUrl", "prowlarrKey",
        "updateUrl", "tubePoTokenUrl", "screensaverVideoUrl",
        "lat", "lon", "autoLat", "autoLon",
    )

    private val KNOWN_KEYS: Set<String> = SECRET_KEYS + setOf(
        "rdTokenAt", "rdTokenIn",
        "epgOverrides", "channelLogos", "stalkerModel", "streamLimit",
        "place", "autoPlace", "autoRegion", "llmModel",
        "collectionsEnabled", "collections", "homeCategories", "freeTv", "scrobble",
        "autoSkipIntro", "autoSkipOutro", "aniskip", "resume", "subtitlesByDefault",
        "autoplayNext", "scorebug", "spoilerFree", "clock24", "skipButtonSec", "seekStepSec",
        "autoplaySec", "secureDns", "uiClicks", "watchNext",
        "matchFrameRate", "matchFrameRateOnly5060", "hdmiPassthrough", "videoFit",
        "externalPlayerPkg",
    )
}
