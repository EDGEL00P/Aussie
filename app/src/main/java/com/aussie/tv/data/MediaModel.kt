package com.aussie.tv.data

/**
 * Canonical identity for any playable/browsable media item.
 * Stable across playlist/TMDB/debrid/free/YouTube sources.
 */
sealed interface MediaRef {
    val key: String

    data class Tmdb(val type: String, val id: Long) : MediaRef {
        override val key: String = "tmdb:$type:$id"
    }
    data class Imdb(val imdbId: String, val type: String) : MediaRef {
        override val key: String = "imdb:$type:$imdbId"
    }
    data class Provider(val providerId: String) : MediaRef {
        override val key: String = "provider:$providerId"
    }
    data class ChannelItem(val channelId: String) : MediaRef {
        override val key: String = "channel:$channelId"
    }
    data class YouTube(val videoId: String) : MediaRef {
        override val key: String = "yt:$videoId"
    }
    data class Debrid(val itemId: String) : MediaRef {
        override val key: String = "debrid:$itemId"
    }
}

/** Normalized title/metadata shown by UI regardless of source. */
data class MediaTitle(
    val ref: MediaRef,
    val type: String, // movie|series|live|video
    val name: String,
    val poster: String? = null,
    val backdrop: String? = null,
    val logo: String? = null,
    val overview: String = "",
    val year: String = "",
    val rating: String? = null,
    val runtimeMin: Int = 0,
    val genres: List<String> = emptyList(),
    val tmdbId: Long? = null,
    val imdbId: String? = null,
)

/** How a title/episode can be played. Source-specific details stay here. */
sealed interface PlayableSource {
    data class Direct(
        val url: String,
        val headers: Map<String, String> = emptyMap(),
        val qualityLabel: String? = null,
    ) : PlayableSource

    data class Torrent(
        val magnet: String,
        val fileHint: String? = null,
        val quality: String? = null,
        val sizeBytes: Long? = null,
    ) : PlayableSource

    data class YouTubeVideo(val videoId: String) : PlayableSource

    data class Stalker(val portalUrl: String) : PlayableSource

    data class CatalogScrape(
        val title: CatalogTitle,
        val season: Int? = null,
        val episode: Int? = null,
    ) : PlayableSource
}

/** Player-boundary request produced by the resolver pipeline. */
data class PlaybackRequest(
    val ref: MediaRef,
    val title: String,
    val subtitle: String = "",
    val source: PlayableSource,
    val artUrl: String? = null,
    val logoUrl: String? = null,
    val resumeKey: String = ref.key,
    val mediaType: String = "movie",
    val tmdbId: Long? = null,
    val season: Int? = null,
    val episode: Int? = null,
)

/** Ranked candidate before resolution (torrent/file/direct option). */
data class PlayableCandidate(
    val source: PlayableSource,
    val label: String,
    val score: Int = 0,
)

fun ScrapedStream.toPlayableCandidate(): PlayableCandidate = PlayableCandidate(
    source = when {
        !infoHash.isNullOrBlank() -> PlayableSource.Torrent(
            magnet = url.takeIf { it.startsWith("magnet:") } ?: "magnet:?xt=urn:btih:$infoHash",
            fileHint = filename ?: title,
            quality = null,
            sizeBytes = sizeBytes.takeIf { it > 0 },
        )
        else -> PlayableSource.Direct(url = url)
    },
    label = title.ifBlank { addon },
)

// --- Adapters from existing models (step 4 seam) ---

fun TmdbCard.toMediaRef(): MediaRef = MediaRef.Tmdb(type = type, id = id)

fun TmdbCard.toMediaTitle(): MediaTitle = MediaTitle(
    ref = toMediaRef(),
    type = if (type == "tv") "series" else "movie",
    name = title,
    poster = poster,
    backdrop = backdrop,
    overview = overview,
    year = year,
    rating = ratingLabel,
    tmdbId = id,
    imdbId = imdbId,
)

fun TmdbFull.toMediaTitle(): MediaTitle = card.toMediaTitle().copy(
    overview = card.overview,
    genres = genres,
    runtimeMin = runtimeMin,
    imdbId = imdbId ?: card.imdbId,
    logo = logo,
)

fun CatalogTitle.toMediaRef(): MediaRef = when {
    id.startsWith("tt") -> MediaRef.Imdb(imdbId = id, type = type)
    else -> MediaRef.Provider(providerId = id)
}

fun CatalogTitle.toMediaTitle(): MediaTitle = MediaTitle(
    ref = toMediaRef(),
    type = type,
    name = name,
    poster = poster,
    backdrop = background,
    overview = description,
    year = year,
    rating = rating,
    genres = genres,
    imdbId = id.takeIf { it.startsWith("tt") },
)

fun Channel.toMediaRef(): MediaRef = MediaRef.ChannelItem(channelId = id)

fun Channel.toPlayableSource(): PlayableSource = PlayableSource.Direct(url = url, headers = headers)

fun PlayRequest.toPlaybackRequest(): PlaybackRequest {
    val key = mediaKey?.takeIf { it.isNotBlank() } ?: progressKey
    val type = mediaType ?: "movie"
    val ref = when {
        key.startsWith("yt:") -> MediaRef.YouTube(key.removePrefix("yt:"))
        key.startsWith("imdb:") -> {
            // Handles both "imdb:<type>:<tt...>" (MediaRef.Imdb.key) and "imdb:<tt...>[:S1E2]".
            val parts = key.removePrefix("imdb:").split(":")
            val id = parts.firstOrNull { it.startsWith("tt") } ?: parts.firstOrNull().orEmpty()
            val refType = parts.firstOrNull { it == "movie" || it == "series" || it == "show" || it == "tv" } ?: type
            MediaRef.Imdb(id, refType)
        }
        key.startsWith("tmdb:") -> {
            // Handles "tmdb:<type>:<id>", "tmdb:<id>", and "tmdb:<id>:S1E2".
            val parts = key.removePrefix("tmdb:").split(":")
            val firstLong = parts.getOrNull(0)?.toLongOrNull()
            if (firstLong != null) {
                MediaRef.Tmdb(type = type, id = firstLong)
            } else {
                MediaRef.Tmdb(type = parts.getOrNull(0) ?: type, id = parts.getOrNull(1)?.toLongOrNull() ?: 0L)
            }
        }
        channelId != null -> MediaRef.ChannelItem(channelId)
        else -> MediaRef.Provider(key)
    }
    return PlaybackRequest(
        ref = ref,
        title = title,
        subtitle = subtitle,
        source = PlayableSource.Direct(url = url, headers = headers),
        artUrl = artUrl,
        logoUrl = null,
        resumeKey = key,
        mediaType = type,
        tmdbId = tmdbId?.toLong(),
        season = season,
        episode = episode,
    )
}
