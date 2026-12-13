package com.aussie.tv.data

/**
 * A single entry in the setup catalog. The settings screen renders one row per
 * entry; tapping it opens the matching field editor or the fast-setup flow.
 */
data class CatalogEntry(
    val id: String,
    val name: String,
    val category: String,
    val blurb: String,
    val docsUrl: String? = null,
    val status: (Prefs) -> String,
)

object IntegrationCatalog {

    val entries: List<CatalogEntry> = listOf(
        CatalogEntry("tmdb", "TMDB", "Metadata", "Movies, series, genres, posters, backdrops, and collections.", "https://www.themoviedb.org/settings/api", { p -> if (p.tmdbKey.isBlank() && p.tmdbToken.isBlank()) "Not configured" else "Ready" }),
        CatalogEntry("fanart", "fanart.tv", "Metadata", "Clear logos, artwork, disc art, and backgrounds.", "https://fanart.tv/get-an-api-key/", { p -> if (p.fanartKey.isBlank()) "Not configured" else "Ready" }),
        CatalogEntry("tvdb", "TheTVDB", "Metadata", "Series episodes, seasons, and artwork.", "https://thetvdb.com/api-information", { p -> if (p.tvdbKey.isBlank()) "Not configured" else "Ready" }),
        CatalogEntry("trakt", "Trakt", "Metadata", "Watchlist, calendar, history, and recommendations.", "https://trakt.tv/oauth/applications", { p -> if (p.hasTrakt) "Connected" else "Not configured" }),
        CatalogEntry("simkl", "Simkl", "Metadata", "Watch history and scrobbling for movies, TV, and anime.", "https://simkl.com/settings/developer/", { p -> if (p.hasSimkl) "Connected" else "Not configured" }),
        CatalogEntry("rd", "Real-Debrid", "Debrid", "Large cached library; limited to one IP address at a time.", "https://real-debrid.com/apitoken", { p -> if (p.rdKey.isBlank()) "Not configured" else "Saved" }),
        CatalogEntry("torbox", "TorBox", "Debrid", "Supports multiple IP addresses, with a free tier and Usenet on Pro.", "https://torbox.app/settings", { p -> if (p.tbKey.isBlank()) "Not configured" else "Saved" }),
        CatalogEntry("m3u", "M3U Playlist", "Live TV", "Any M3U or M3U8 playlist URL, with optional EPG support.", null, { p -> if (p.m3uUrl.isBlank()) "Not configured" else "Loaded" }),
        CatalogEntry("xtream", "Xtream Codes", "Live TV", "Connect using a server address, username, and password.", null, { p -> if (p.xtreamHost.isBlank()) "Not configured" else "Configured" }),
        CatalogEntry("prowlarr", "Prowlarr", "Indexers", "Indexer manager with public Torznab endpoints included by default.", "https://prowlarr.com", { _ -> "Included (free)" }),
        CatalogEntry("jackett", "Jackett", "Indexers", "Torrent indexer proxy (optional, self-hosted).", "https://github.com/Jackett/Jackett", { _ -> "Self-hosted" }),
        CatalogEntry("zilean", "Zilean", "Indexers", "Debrid Media Manager cached hashes via public Zilean and Torznab.", "https://github.com/iPromKnight/zilean", { _ -> "Included (free)" }),
        CatalogEntry("bitmagnet", "bitmagnet", "Indexers", "DHT indexer with a public Torznab endpoint.", "https://bitmagnet.io", { _ -> "Included (free)" }),
        CatalogEntry("torrentio", "Torrentio", "Stream Sources", "Free public add-on accessed through the aggregator.", "https://torrentio.strem.fun", { _ -> "Included (free)" }),
        CatalogEntry("mediafusion", "MediaFusion", "Stream Sources", "Public peer-to-peer instance; no key required.", "https://github.com/mhdzumair/MediaFusion", { _ -> "Included (free)" }),
        CatalogEntry("comet", "Comet", "Stream Sources", "Free public instance that returns cached results only.", "https://github.com/g0ldyy/comet", { _ -> "Included (free)" }),
        CatalogEntry("aiostreams", "AIOStreams", "Stream Sources", "Add one manifest URL to use it across supported sources.", "https://github.com/Viren070/AIOStreams", { p -> if (p.scraperUrls.contains("manifest.json")) "Manifest saved" else "Optional wrapper" }),
        CatalogEntry("dispatcharr", "Dispatcharr", "Live TV", "IPTV proxy with EPG and HDHomeRun emulation.", "https://github.com/Dispatcharr/Dispatcharr", { _ -> "Self-hosted" }),
        CatalogEntry("llm", "LLM", "AI", "OpenAI-compatible endpoint used for AI-powered rows.", null, { p -> if (p.llmKey.isBlank()) "Not configured" else "Configured" }),
    )

    fun byCategory(): Map<String, List<CatalogEntry>> = entries.groupBy { it.category }
}
