package com.aussie.tv.data

/** Result of resolving a playable source into a player-ready request. */
sealed interface ResolveState {
    data object Resolving : ResolveState
    data class Ready(val request: PlayRequest) : ResolveState
    data class Error(val message: String) : ResolveState
}

/** Unified resolver seam. Implementations turn [PlayableSource] into [PlayRequest]. */
interface PlaybackResolver {
    suspend fun resolve(
        prefs: Prefs,
        title: MediaTitle,
        source: PlayableSource,
        season: Int? = null,
        episode: Int? = null,
    ): ResolveState
}

/** Default resolver that delegates to existing debrid/direct/youtube/stalker behavior. */
class DefaultPlaybackResolver : PlaybackResolver {
    override suspend fun resolve(
        prefs: Prefs,
        title: MediaTitle,
        source: PlayableSource,
        season: Int?,
        episode: Int?,
    ): ResolveState = try {
        when (source) {
            is PlayableSource.Direct -> ResolveState.Ready(
                PlayRequest(
                    title = title.name,
                    subtitle = source.qualityLabel ?: title.year,
                    url = source.url,
                    headers = source.headers,
                    mediaKey = title.ref.key,
                    mediaType = title.type,
                    tmdbId = title.tmdbId?.toInt(),
                    artUrl = title.backdrop ?: title.poster,
                )
            )
            is PlayableSource.YouTubeVideo -> ResolveState.Error("YouTube resolution is handled by AppState.playTube")
            is PlayableSource.Stalker -> {
                val req = PlayRequest(
                    title = title.name,
                    subtitle = "LIVE",
                    url = source.portalUrl,
                    mediaKey = title.ref.key,
                    mediaType = "live",
                    artUrl = title.logo ?: title.poster,
                )
                val resolved = Stalker.resolve(prefs, req.url)
                    ?: return ResolveState.Error("The portal gave no play address.")
                ResolveState.Ready(req.copy(url = resolved))
            }
            is PlayableSource.Torrent -> {
                val resolved = DebridRepository.resolveMagnet(
                    prefs = prefs,
                    magnet = source.magnet,
                    title = title.name,
                    season = season,
                    episode = episode,
                )
                ResolveState.Ready(
                    resolved.copy(
                        mediaKey = title.ref.key,
                        mediaType = title.type,
                        tmdbId = title.tmdbId?.toInt(),
                        artUrl = title.backdrop ?: title.poster ?: resolved.artUrl,
                        subtitle = if (season != null && episode != null) "${resolved.subtitle} - S${season}E$episode" else resolved.subtitle,
                        season = season,
                        episode = episode,
                    )
                )
            }
            is PlayableSource.CatalogScrape -> {
                // Catalog scrape is handled by AppState.playCatalog (ranking + retries).
                // Keep seam explicit; full migration wires this through.
                ResolveState.Error("Catalog scrape resolution is managed by AppState.playCatalog")
            }
        }
    } catch (cancel: kotlinx.coroutines.CancellationException) {
        throw cancel
    } catch (e: Exception) {
        ResolveState.Error(e.message ?: e.javaClass.simpleName)
    }
}
