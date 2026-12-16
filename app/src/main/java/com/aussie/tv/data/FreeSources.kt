package com.aussie.tv.data

import java.util.Locale

/**
 * Free, no-login, no-key sources. Verified live 2026-12-09.
 *
 * Stremio addon protocol: the base URL is the manifest URL with `manifest.json`
 * removed, and the config lives in the first path segment. A saved manifest URL
 * is therefore reusable everywhere: [fromManifestUrl] turns one into the
 * `{type}/{id}` stream template the app already uses.
 *
 * Expert debrid-cache pattern, for the record:
 *  1. search a hash index (Zilean / DMM / StremThru Torznab / DHT) - never adds
 *     anything to a debrid account;
 *  2. check the hash against the provider's cache - cached results are plain
 *     HTTPS links, so the TV never touches a torrent swarm;
 *  3. only on playback, resolve an uncached magnet through the debrid API;
 *  4. one aggregator (AIOStreams) dedupes/filters/sorts every wrapped addon.
 *
 * Dead / unusable in 2026:
 *  - zilean.elfhosted.com - public instance decommissioned 1 Jan 2026.
 *  - comet.elfhosted.com - 403 without a debrid config.
 *  - mediafusion.elfhosted.com - returns zero streams without a debrid config.
 *  - debridmediamanager.com/api/torznab - needs a paid sponsor API key.
 */
object FreeSources {

    data class Addon(val id: String, val name: String, val template: String)

    /** Plug-and-play stream addons: no config, no debrid, no login. */
    val addons = listOf(
        Addon("torrentio", "Torrentio", "https://torrentio.strem.fun/stream/{type}/{id}.json"),
        Addon("comet", "Comet", "https://comet.feels.legal/stream/{type}/{id}.json"),
        Addon("comet-midnight", "Comet Midnight", "https://cometfortheweebs.midnightignite.me/stream/{type}/{id}.json"),
        Addon("mediafusion", "MediaFusion", "https://mediafusionfortheweebs.midnightignite.me/stream/{type}/{id}.json"),
    )

    /** Public AIOStreams instances exist, but a config/manifest is required. */
    const val AIOSTREAMS_BASE = "https://aiostreams.elfhosted.com/stremio/"

    /** DMM hashlist index (Zilean fork) - POST {"queryText": "..."}. */
    const val DMM_SEARCH = "https://zileanfortheweebs.midnightignite.me/dmm/search"

    /** Same instance, Torznab, filter by IMDb id with no auth. */
    const val DMM_BY_ID = "https://zileanfortheweebs.midnightignite.me/dmm/filtered"

    /** StremThru Torznab: DMM + StremThru cache + DHT, JSON output, no auth. */
    const val TORZNAB_JSON = "https://stremthrufortheweebs.midnightignite.me/v0/torznab/api"

    /** bitmagnet DHT indexer, Torznab XML, no auth. */
    const val TORZNAB_XML = "https://bitmagnetfortheweebs.midnightignite.me/torznab/api"

    /** Plain public torrent APIs used as the indexer layer. */
    // Both hosts move domain every few months. Newest first, old ones as
    // fallbacks; Net.getAny tries them in order. Verified live 2026-12-09:
    // YTS's own status_message names movies-api.accel.li as the new base, and
    // eztv.re 301s to eztvx.to.
    val EZTV_MIRRORS = listOf(
        "https://eztvx.to/api/get-torrents",
        "https://eztv.re/api/get-torrents",
    )
    val YTS_MIRRORS = listOf(
        "https://movies-api.accel.li/api/v2/list_movies.json",
        "https://yts.pw/api/v2/list_movies.json",
    )

    /** Each mirror with the same query string appended. */
    fun withQuery(mirrors: List<String>, query: String): List<String> = mirrors.map { "$it?$query" }

    data class RssFeed(val id: String, val name: String, val template: String)

    /** Solid public RSS feeds, all reachable without an account. Verified 2026-12-09. */
    val rssFeeds = listOf(
        RssFeed("nyaa-magnet", "Nyaa RSS", "https://nyaa.net/feed/magnet?q={q}"),
        RssFeed("nyaa-si", "Nyaa.si RSS", "https://nyaa.si/?page=rss&q={q}&c=0_0&f=0"),
        RssFeed("eztv-rss", "EZTV RSS", "https://eztvx.to/ezrss.xml"),
        RssFeed("archive-rss", "Internet Archive RSS", "https://archive.org/advancedsearch.php?q={q}&output=rss&rows=20"),
    )

    /**
     * Turn a saved manifest URL into a reusable stream template. A line that is
     * already a template is kept as written, whether it names {type}, {id}, or
     * both.
     */
    fun fromManifestUrl(url: String): String? {
        val trimmed = url.trim().let {
            if (it.startsWith("stremio://", true)) "https://" + it.substring("stremio://".length) else it
        }
        if (trimmed.contains("{id}") || trimmed.contains("{type}")) return trimmed
        if (!trimmed.endsWith("manifest.json", true)) return null
        val base = Regex("""(?i)/?manifest\.json$""").replace(trimmed, "")
        return base.trimEnd('/') + "/stream/{type}/{id}.json"
    }

    /**
     * Saved templates run beside the baked-in free addons, not instead of them.
     * A free host that is already configured is skipped, so one add-on is never
     * queried twice.
     */
    fun templates(prefs: Prefs): List<Addon> {
        val saved = prefs.scraperUrls.lineSequence()
            .map { it.trim() }
            .filter { it.length > 12 }
            .mapNotNull { fromManifestUrl(it)?.let { t -> Addon("saved", "Saved addon", t) } }
            .toList()
        if (saved.isEmpty()) return addons
        val configured = saved.mapNotNull { host(it.template) }.toSet()
        return saved + addons.filter { host(it.template) !in configured }
    }

    /** The host a template talks to, for the one-addon-per-host rule. */
    internal fun host(template: String): String? =
        Regex("""^[A-Za-z][A-Za-z0-9+.-]*://([^/?#]+)""")
            .find(template)?.groupValues?.get(1)?.lowercase(Locale.US)
}
