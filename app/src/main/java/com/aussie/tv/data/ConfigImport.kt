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

    fun fromJson(text: String, base: Prefs = Prefs()): Prefs {
        val o = JSONObject(text)
        fun s(key: String, old: String) = if (o.has(key)) o.str(key, "").trim() else old
        fun b(key: String, old: Boolean) = if (o.has(key) && !o.isNull(key)) o.optBoolean(key, old) else old
        fun i(key: String, old: Int) = if (o.has(key) && !o.isNull(key)) o.optInt(key, old) else old
        fun d(key: String, old: Double) = if (o.has(key) && !o.isNull(key)) o.optDouble(key, old).takeUnless { it.isNaN() } ?: old else old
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
            channelLogos = s("channelLogos", base.channelLogos),
            xtreamHost = s("xthost", base.xtreamHost),
            xtreamUser = s("xtuser", base.xtreamUser),
            xtreamPass = s("xtpass", base.xtreamPass),
            stalkerUrl = s("stalkerUrl", base.stalkerUrl),
            stalkerMac = s("stalkerMac", base.stalkerMac),
            stalkerModel = s("stalkerModel", base.stalkerModel),
            streamLimit = i("streamLimit", base.streamLimit),
            rdKey = s("rd", base.rdKey),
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
            latitude = d("lat", base.latitude),
            longitude = d("lon", base.longitude),
            theme = s("theme", base.theme),
            llmUrl = s("llmUrl", base.llmUrl),
            llmKey = s("llmKey", base.llmKey),
            llmModel = s("llmModel", base.llmModel),
            scraperUrls = s("scraperUrls", base.scraperUrls),
            prowlarrUrl = s("prowlarrUrl", base.prowlarrUrl),
            prowlarrKey = s("prowlarrKey", base.prowlarrKey),
            updateUrl = s("updateUrl", base.updateUrl),
            collectionsEnabled = b("collectionsEnabled", base.collectionsEnabled),
            homeCategories = b("homeCategories", base.homeCategories),
            scrobbleEnabled = b("scrobble", base.scrobbleEnabled),
            autoSkipIntro = b("autoSkipIntro", base.autoSkipIntro),
            autoSkipOutro = b("autoSkipOutro", base.autoSkipOutro),
            aniskipEnabled = b("aniskip", base.aniskipEnabled),
            resumeEnabled = b("resume", base.resumeEnabled),
            autoplayNext = b("autoplayNext", base.autoplayNext),
            scorebug = b("scorebug", base.scorebug),
            clock24 = b("clock24", base.clock24),
            skipButtonSec = i("skipButtonSec", base.skipButtonSec),
            seekStepSec = i("seekStepSec", base.seekStepSec),
            autoplayCountdownSec = i("autoplaySec", base.autoplayCountdownSec),
            secureDns = b("secureDns", base.secureDns),
            tubePoTokenUrl = s("tubePoTokenUrl", base.tubePoTokenUrl),
            freeTv = b("freeTv", base.freeTv),
        )
    }

    suspend fun fromUrl(url: String, base: Prefs = Prefs()): Prefs =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val text = Net.get(url, timeoutMs = 20_000)
            fromJson(text, base)
        }

    fun toJson(prefs: Prefs): String = JSONObject().apply {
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
        put("channelLogos", prefs.channelLogos)
        put("xthost", prefs.xtreamHost)
        put("xtuser", prefs.xtreamUser)
        put("xtpass", prefs.xtreamPass)
        put("stalkerUrl", prefs.stalkerUrl)
        put("stalkerMac", prefs.stalkerMac)
        put("stalkerModel", prefs.stalkerModel)
        put("streamLimit", prefs.streamLimit)
        put("rd", prefs.rdKey)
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
        put("lat", prefs.latitude)
        put("lon", prefs.longitude)
        put("theme", prefs.theme)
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
        put("autoplayNext", prefs.autoplayNext)
        put("scorebug", prefs.scorebug)
        put("clock24", prefs.clock24)
        put("skipButtonSec", prefs.skipButtonSec)
        put("seekStepSec", prefs.seekStepSec)
        put("autoplaySec", prefs.autoplayCountdownSec)
        put("secureDns", prefs.secureDns)
        put("tubePoTokenUrl", prefs.tubePoTokenUrl)
    }.toString(2)
}
