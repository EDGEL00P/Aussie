package com.aussie.tv.data

import kotlinx.coroutines.Dispatchers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLDecoder
import java.util.Locale

/** One YouTube video, with the artwork and numbers the grid shows. */
data class YouTubeVideo(
    val videoId: String,
    val title: String,
    val channel: String,
    /** NewPipe's own signed thumbnail, 720x404 for most videos. */
    val thumbnail: String?,
    val durationSec: Long,
    val views: Long,
    val published: String,
    val live: Boolean,
) {
    val watchUrl: String get() = "https://www.youtube.com/watch?v=$videoId"

    /** Full-size artwork for the hero. Falls back to [thumbnail] when missing. */
    val heroArt: String get() = "https://i.ytimg.com/vi/$videoId/maxresdefault.jpg"

    val viewsLine: String get() = viewsLabel(views)

    val metaLine: String
        get() = listOf(viewsLine, published.trim())
            .filter { it.isNotBlank() }
            .joinToString(" - ")
}

data class YouTubeRow(val title: String, val items: List<YouTubeVideo>)

/** A button on a channel page: Videos, Shorts, Live, Playlists. */
data class TubeTab(val label: String, val url: String)

/** A listing entry: either a video, or a channel/playlist card. */
sealed interface TubeItem {
    data class Video(val video: YouTubeVideo) : TubeItem

    data class Shelf(
        val title: String,
        val url: String,
        val thumbnail: String?,
        val line: String,
        val channel: Boolean,
    ) : TubeItem
}

data class TubeListing(val items: List<TubeItem>, val next: Page? = null)

enum class TubeKind { SEARCH, TRENDING, KIOSK, CHANNEL, PLAYLIST, SIGN_IN, SUBSCRIPTIONS }

/** Everything one in-screen YouTube page needs to draw itself. */
data class TubePage(
    val kind: TubeKind,
    val title: String,
    val subtitle: String = "",
    /** Search text, kiosk id, channel URL or playlist URL. */
    val key: String = "",
    val tabs: List<TubeTab> = emptyList(),
    val activeTab: String? = null,
    val items: List<TubeItem> = emptyList(),
    val hasMore: Boolean = false,
    /** For a CHANNEL page: the channel's UC id and avatar, so it can be followed. */
    val channelId: String = "",
    val channelAvatar: String? = null,
)

/** A YouTube link, resolved to the page that can show it. */
sealed interface TubeRoute {
    data class Watch(val videoId: String) : TubeRoute
    data class Search(val query: String) : TubeRoute
    data class Trending(val title: String) : TubeRoute
    data class Channel(val url: String) : TubeRoute
    data class Playlist(val url: String) : TubeRoute
    data class Kiosk(val id: String, val title: String) : TubeRoute
    data object SignIn : TubeRoute
    data object Unsupported : TubeRoute
}

fun viewsLabel(views: Long): String = when {
    views <= 0 -> ""
    views >= 1_000_000_000L -> String.format(Locale.US, "%.1fB views", views / 1_000_000_000.0)
    views >= 1_000_000L -> String.format(Locale.US, "%.1fM views", views / 1_000_000.0)
    views >= 1_000L -> String.format(Locale.US, "%.0fK views", views / 1_000.0)
    else -> "$views views"
}

fun subscriberLabel(count: Long): String = when {
    count <= 0 -> ""
    count >= 1_000_000L -> String.format(Locale.US, "%.1fM subscribers", count / 1_000_000.0)
    count >= 1_000L -> String.format(Locale.US, "%.0fK subscribers", count / 1_000.0)
    else -> "$count subscribers"
}

data class ChannelHead(
    val name: String,
    val subscribers: Long,
    val tabs: List<TubeTab>,
    /** The channel's UC id, for the subscriptions feed and follow actions. */
    val id: String = "",
    val avatar: String? = null,
)

data class PlaylistHead(
    val title: String,
    val channel: String,
    val count: Long,
    val listing: TubeListing,
)

/**
 * YouTube home, search, channels, playlists and stream resolution through
 * NewPipeExtractor.
 *
 * Extraction only: Media3 plays the URLs. No account, key or cookie is used.
 * Checked 9 December 2026 against extractor v0.27.1: search returns 20 items,
 * channels return 30 videos plus tabs, playlists return their videos, a watch
 * page returns video-only and audio streams, and a ranged GET answers 206.
 */
object YouTubeRepository {

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 11; SHIELD Android TV) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0 Safari/537.36"

    private val VIDEO_ID = Regex("""^[A-Za-z0-9_-]{11}$""")

    @Volatile
    private var ready = false

    /** Channel tab handlers, keyed by channel URL and tab label. */
    private val tabHandlers = java.util.concurrent.ConcurrentHashMap<String, ListLinkHandler>()

    private data class CacheEntry<T>(val at: Long, val value: T)
    private val listingCache = java.util.concurrent.ConcurrentHashMap<String, CacheEntry<TubeListing>>()
    private val headCache = java.util.concurrent.ConcurrentHashMap<String, CacheEntry<ChannelHead>>()
    private const val CACHE_TTL_MS = 120_000L

    private fun <T> cached(map: java.util.concurrent.ConcurrentHashMap<String, CacheEntry<T>>, key: String): T? {
        val e = map[key] ?: return null
        return if (System.currentTimeMillis() - e.at < CACHE_TTL_MS) e.value else { map.remove(key); null }
    }
    private fun <T> putCache(map: java.util.concurrent.ConcurrentHashMap<String, CacheEntry<T>>, key: String, value: T, max: Int = 64) {
        map[key] = CacheEntry(System.currentTimeMillis(), value)
        if (map.size > max) {
            val now = System.currentTimeMillis()
            val it = map.entries.iterator()
            var removed = 0
            val excess = map.size - max
            while (it.hasNext() && removed < excess) {
                val entry = it.next()
                if (entry.key != key && (now - entry.value.at >= CACHE_TTL_MS || removed < excess)) {
                    it.remove()
                    removed++
                }
            }
        }
    }
    private fun putTabHandler(key: String, handler: ListLinkHandler) {
        tabHandlers[key] = handler
        val excess = tabHandlers.size - 128
        if (excess > 0) {
            val it = tabHandlers.keys.iterator()
            var removed = 0
            while (it.hasNext() && removed < excess) {
                val k = it.next()
                if (k != key) { it.remove(); removed++ }
            }
        }
    }

    /** NewPipe holds process-wide state: one init, many calls. */
    private fun ensure() {
        if (ready) return
        synchronized(this) {
            if (ready) return
            NewPipe.init(
                TubeDownloader(),
                Localization.fromLocale(Locale.forLanguageTag("en-US")),
                ContentCountry("US"),
            )
            ready = true
        }
    }

    // ---- Listings ----

    suspend fun search(query: String, limit: Int = 20): List<YouTubeVideo> =
        withContext(Dispatchers.IO) {
            searchListing(query, null).items.take(limit).mapNotNull { (it as? TubeItem.Video)?.video }
        }

    suspend fun searchListing(query: String, next: Page? = null): TubeListing =
        withContext(Dispatchers.IO) {
            val key = "search:$query"
            if (next == null) cached(listingCache, key)?.let { return@withContext it }
            ensure()
            val extractor = ServiceList.YouTube.getSearchExtractor(query)
            val page = if (next == null) {
                extractor.fetchPage()
                extractor.initialPage
            } else {
                extractor.getPage(next)
            }
            TubeListing(page.items.mapNotNull(::toItem), page.next()).also {
                if (next == null) putCache(listingCache, key, it)
            }
        }

    /** Trending tabs work for gaming and live; "Trending" itself is empty now. */
    suspend fun kiosk(id: String, limit: Int = 20): List<YouTubeVideo> =
        withContext(Dispatchers.IO) {
            kioskListing(id).items.take(limit).mapNotNull { (it as? TubeItem.Video)?.video }
        }

    suspend fun kioskListing(id: String): TubeListing = withContext(Dispatchers.IO) {
        val key = "kiosk:$id"
        cached(listingCache, key)?.let { return@withContext it }
        ensure()
        val extractor = ServiceList.YouTube.kioskList.getExtractorById(id, null)
        extractor.fetchPage()
        val page = extractor.initialPage
        // Kiosk paging repeats the first page on YouTube, so it is not offered.
        TubeListing(page.items.mapNotNull(::toItem), null).also { putCache(listingCache, key, it) }
    }

    suspend fun channelHead(url: String): ChannelHead = withContext(Dispatchers.IO) {
        cached(headCache, url)?.let { return@withContext it }
        ensure()
        val extractor = ServiceList.YouTube.getChannelExtractor(url)
        extractor.fetchPage()
        val tabs = runCatching { extractor.tabs }.getOrNull().orEmpty()
            .mapNotNull { handler ->
                val tabUrl = handler.url ?: return@mapNotNull null
                val label = tabLabel(handler.contentFilters ?: emptyList()) ?: return@mapNotNull null
                putTabHandler(tabKey(url, label), handler)
                TubeTab(label, absolute(tabUrl))
            }
            .distinctBy { it.url }
        ChannelHead(
            name = runCatching { extractor.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Channel",
            subscribers = runCatching { extractor.subscriberCount }.getOrDefault(0L),
            tabs = tabs,
            id = runCatching { extractor.id }.getOrNull().orEmpty(),
            avatar = runCatching { extractor.avatars }.getOrNull()
                ?.maxByOrNull { it.height }?.url?.takeIf { it.isNotBlank() },
        ).also { putCache(headCache, url, it) }
    }

    suspend fun channelListing(
        channelUrl: String,
        tabLabel: String? = null,
        next: Page? = null,
    ): TubeListing = withContext(Dispatchers.IO) {
        ensure()
        val label = tabLabel ?: "Videos"
        val handler = tabHandlers[tabKey(channelUrl, label)] ?: run {
            channelHead(channelUrl)
            tabHandlers[tabKey(channelUrl, label)]
        } ?: throw IOException("This tab isn't available.")
        val extractor = ServiceList.YouTube.getChannelTabExtractor(handler)
        val page = if (next == null) {
            extractor.fetchPage()
            extractor.initialPage
        } else {
            extractor.getPage(next)
        }
        TubeListing(page.items.mapNotNull(::toItem), page.next())
    }

    private fun tabKey(channelUrl: String, label: String): String = channelUrl + "|" + label

    suspend fun playlistHead(url: String): PlaylistHead = withContext(Dispatchers.IO) {
        ensure()
        val extractor = ServiceList.YouTube.getPlaylistExtractor(url)
        extractor.fetchPage()
        val page = extractor.initialPage
        PlaylistHead(
            title = runCatching { extractor.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Playlist",
            channel = runCatching { extractor.uploaderName }.getOrNull().orEmpty(),
            count = runCatching { extractor.streamCount }.getOrDefault(0L),
            listing = TubeListing(page.items.mapNotNull(::toItem), page.next()),
        )
    }

    suspend fun playlistListing(url: String, next: Page): TubeListing = withContext(Dispatchers.IO) {
        ensure()
        val extractor = ServiceList.YouTube.getPlaylistExtractor(url)
        val page = extractor.getPage(next)
        TubeListing(page.items.mapNotNull(::toItem), page.next())
    }

    // ---- Playback ----

    /**
     * Resolve a playable request, ad-free, through InnerTube (the extractor's
     * VISIONOS client).
     *
     * HLS comes first, for videos as well as live: YouTube now enforces proof-of-
     * origin tokens on progressive and DASH requests (HTTP 403 part-way into a
     * video, NewPipe #13824; yt-dlp's PO Token guide), and HLS is exempt. The
     * extractor cannot mint tokens (its PoTokenProvider is a no-op until SABR).
     * Checked 9 December 2026: HLS answers 200 to the last segment, up to 2160p
     * VP9 and 1080p H.264. The merged MP4 + M4A pair stays as the fallback, and
     * a 403 mid-play re-resolves (AppState.recoverTube).
     */
    suspend fun playRequest(
        video: YouTubeVideo,
        poTokenProvider: TubePoToken.Provider = TubePoToken.None,
    ): PlayRequest = withContext(Dispatchers.IO) {
        TubeRateLimit.throwIfLimited()
        ensure()
        val extractor = ServiceList.YouTube.getStreamExtractor(video.watchUrl)
        extractor.fetchPage()

        val title = runCatching { extractor.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: video.title.ifBlank { "YouTube" }
        val channel = runCatching { extractor.uploaderName }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: video.channel
        val views = runCatching { extractor.viewCount }.getOrDefault(video.views)
            .takeIf { it > 0 } ?: video.views
        val streamType = runCatching { extractor.streamType }.getOrNull()
        val isLive = video.live || streamType == StreamType.LIVE_STREAM ||
            streamType == StreamType.AUDIO_LIVE_STREAM

        val thumbnails = runCatching { extractor.thumbnails }.getOrNull().orEmpty()
        val art = video.thumbnail
            ?: thumbnails.maxByOrNull { it.width }?.url

        val hls = runCatching { extractor.hlsUrl }.getOrNull()?.takeIf { it.startsWith("http") }
        val muxed = runCatching { extractor.videoStreams }.getOrDefault(emptyList())
        val picture = runCatching { extractor.videoOnlyStreams }.getOrDefault(emptyList())
        val sound = runCatching { extractor.audioStreams }.getOrDefault(emptyList())

        val bestPicture = bestVideo(picture)
        val bestSound = bestAudio(sound)
        val bestMuxed = bestVideo(muxed)

        val poToken = attempt { poTokenProvider.token(video.videoId) }.getOrNull()?.value?.takeIf { it.isNotBlank() }

        val url: String
        val audioUrl: String?
        val source: String
        when {
            hls != null -> {
                url = applyPoToken(hls, poToken)
                audioUrl = null
                source = "hls"
            }
            bestPicture != null && bestSound != null -> {
                url = applyPoToken(bestPicture.content, poToken)
                audioUrl = applyPoToken(bestSound.content, poToken)
                source = "progressive-av"
            }
            bestMuxed != null -> {
                url = applyPoToken(bestMuxed.content, poToken)
                audioUrl = null
                source = "muxed"
            }
            bestPicture != null -> {
                url = applyPoToken(bestPicture.content, poToken)
                audioUrl = null
                source = "video-only"
            }
            else -> {
                val hasAny = muxed.isNotEmpty() || picture.isNotEmpty() || sound.isNotEmpty()
                val sabrHint = if (hasAny) " (formats need SABR/PO token support)" else ""
                throw TubePlayException(
                    TubeFailReason.NO_STREAMS,
                    "This video can't be played right now$sabrHint.",
                )
            }
        }
        android.util.Log.i("YouTube", "play ${video.videoId} source=$source hls=${hls != null} poToken=${poToken != null}")

        PlayRequest(
            title = title,
            subtitle = listOf(channel, viewsLabel(views))
                .filter { it.isNotBlank() }
                .joinToString(" - ")
                .ifBlank { "YouTube" },
            url = url,
            audioUrl = audioUrl,
            isLive = isLive,
            headers = mapOf("User-Agent" to USER_AGENT),
            fallbackUrl = video.watchUrl,
            mediaKey = "yt:${video.videoId}",
            mediaType = "video",
            artUrl = art,
        )
    }

    // ---- Mapping ----

    /** 1080p MP4 first: the Shield decodes it and 4K only wastes bandwidth. */
    private fun bestVideo(streams: List<VideoStream>): VideoStream? {
        val usable = streams.filter { it.content.isNotBlank() }
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .filter { it.height in 1..1080 }
        val order = compareBy<VideoStream> { it.height }.thenBy { it.bitrate }
        return usable.filter { it.format == MediaFormat.MPEG_4 }.maxWithOrNull(order)
            ?: usable.maxWithOrNull(order)
    }

    private fun bestAudio(streams: List<AudioStream>): AudioStream? {
        val usable = streams.filter { it.content.isNotBlank() }
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
        return usable.filter { it.format == MediaFormat.M4A }.maxByOrNull { it.averageBitrate }
            ?: usable.maxByOrNull { it.averageBitrate }
    }

    private fun toItem(item: InfoItem): TubeItem? = when (item) {
        is StreamInfoItem -> toVideo(item)?.let { TubeItem.Video(it) }
        is PlaylistInfoItem -> {
            val url = item.url
            val name = item.name
            if (url.isNullOrBlank() || name.isNullOrBlank()) null else TubeItem.Shelf(
                title = name,
                url = url,
                thumbnail = item.thumbnails.maxByOrNull { it.width }?.url,
                line = buildString {
                    append("PLAYLIST")
                    val count = item.streamCount
                    if (count > 0) append(" - $count videos")
                    item.uploaderName?.takeIf { it.isNotBlank() }?.let { append(" - $it") }
                },
                channel = false,
            )
        }
        is ChannelInfoItem -> {
            val url = item.url
            val name = item.name
            if (url.isNullOrBlank() || name.isNullOrBlank()) null else TubeItem.Shelf(
                title = name,
                url = url,
                thumbnail = item.thumbnails.maxByOrNull { it.width }?.url,
                line = listOf("CHANNEL", subscriberLabel(item.subscriberCount))
                    .filter { it.isNotBlank() }
                    .joinToString(" - "),
                channel = true,
            )
        }
        else -> null
    }

    private fun toVideo(item: StreamInfoItem): YouTubeVideo? {
        val url = item.url ?: return null
        val id = videoIdOf(url) ?: return null
        val rawTitle = item.name ?: return null
        val thumbs = item.thumbnails
        val best = thumbs.maxByOrNull { it.width }
        val type = item.streamType
        return YouTubeVideo(
            videoId = id,
            title = rawTitle,
            channel = item.uploaderName ?: "YouTube",
            thumbnail = best?.url,
            durationSec = item.duration,
            views = item.viewCount,
            published = item.textualUploadDate.orEmpty(),
            // A finished stream (POST_LIVE_STREAM) is an ordinary, seekable video now.
            live = type == StreamType.LIVE_STREAM || type == StreamType.AUDIO_LIVE_STREAM,
        )
    }

    private fun org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage<*>.next(): Page? =
        if (hasNextPage()) nextPage else null

    private fun absolute(url: String): String =
        if (url.startsWith("/")) "https://www.youtube.com$url" else url

    private fun tabLabel(filters: List<String>): String? {
        val raw = filters.firstOrNull { it.isNotBlank() }?.lowercase(Locale.US) ?: return null
        return when (raw) {
            "videos" -> "Videos"
            "shorts" -> "Shorts"
            "livestreams", "streams" -> "Live"
            "playlists" -> "Playlists"
            "about" -> null
            else -> raw.replaceFirstChar { it.uppercase(Locale.US) }
        }
    }

    // ---- Routing ----

    /** Null means "not a YouTube link": callers fall back to a plain search. */
    fun route(raw: String): TubeRoute? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        if (text.startsWith("@")) {
            return if (!text.any { it.isWhitespace() } && text.length > 1) {
                TubeRoute.Channel("https://www.youtube.com/$text")
            } else null
        }
        if (!looksLikeLink(text)) return null
        val normalized = when {
            text.startsWith("http://", true) -> "http://" + text.substring(7)
            text.startsWith("https://", true) -> "https://" + text.substring(8)
            else -> "https://$text"
        }
        val host = normalized.substringAfter("://", "")
            .substringBefore('/')
            .substringBefore('?')
            .lowercase(Locale.US)
            .removePrefix("www.")
            .removePrefix("m.")
        val rest = normalized.substringAfter("://", "").substringAfter('/', "")
        val path = "/" + rest.substringBefore('?').substringBefore('#')
        val query = normalized.substringAfter('?', "").substringBefore('#')

        if (host == "youtu.be") {
            val id = path.trim('/').substringBefore('/')
            return if (VIDEO_ID.matches(id)) TubeRoute.Watch(id) else TubeRoute.Unsupported
        }
        if (host != "youtube.com" && host != "music.youtube.com") return TubeRoute.Unsupported
        if (path == "/watch") {
            val id = param(query, "v")
            return if (id != null && VIDEO_ID.matches(id)) TubeRoute.Watch(id) else TubeRoute.Unsupported
        }
        for (prefix in listOf("/shorts/", "/live/", "/embed/", "/v/")) {
            if (!path.startsWith(prefix)) continue
            val id = path.removePrefix(prefix).trim('/').substringBefore('/')
            return if (VIDEO_ID.matches(id)) TubeRoute.Watch(id) else TubeRoute.Unsupported
        }
        if (path == "/playlist") {
            val list = param(query, "list")
            return when {
                list.isNullOrBlank() -> TubeRoute.Unsupported
                list == "LL" || list == "WL" -> TubeRoute.SignIn
                else -> TubeRoute.Playlist(normalized)
            }
        }
        if (path == "/results") {
            val q = param(query, "search_query")
            return if (!q.isNullOrBlank()) TubeRoute.Search(q) else TubeRoute.Unsupported
        }
        if (path.startsWith("/feed/")) {
            return when (path) {
                "/feed/trending" -> TubeRoute.Trending("Trending")
                "/feed/subscriptions", "/feed/history", "/feed/library",
                "/feed/you", "/feed/playlists", "/feed/channels" -> TubeRoute.SignIn
                else -> TubeRoute.Unsupported
            }
        }
        if (path.startsWith("/channel/") || path.startsWith("/c/") ||
            path.startsWith("/user/") || path.startsWith("/@")
        ) {
            // /channel/ID/videos and /@handle/shorts open on the channel page.
            val channelUrl = normalized.substringBefore('?').substringBefore('#')
                .replace(CHANNEL_TAB_TAIL, "")
            return TubeRoute.Channel(channelUrl)
        }
        return TubeRoute.Unsupported
    }

    private fun looksLikeLink(text: String): Boolean {
        if (text.any { it.isWhitespace() }) return false
        if (text.startsWith("http://", true) || text.startsWith("https://", true)) return true
        val lower = text.lowercase(Locale.US)
        return lower.startsWith("youtube.com/") || lower.startsWith("www.youtube.com/") ||
            lower.startsWith("m.youtube.com/") || lower.startsWith("music.youtube.com/") ||
            lower.startsWith("youtu.be/")
    }

    private fun param(query: String, key: String): String? = query.split('&')
        .firstOrNull { it.substringBefore('=') == key }
        ?.substringAfter('=', "")
        ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }

    fun videoIdOf(url: String): String? {
        val text = url.trim()
        if (VIDEO_ID.matches(text)) return text
        val id = watchId.find(text)?.groupValues?.getOrNull(1) ?: return null
        return id.takeIf { VIDEO_ID.matches(it) }
    }

    private val watchId = Regex("""(?:[?&]v=|/(?:shorts|live|embed|v)/|youtu\.be/)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])""")

    private val CHANNEL_TAB_TAIL = Regex(
        """/(videos|shorts|streams|livestreams|playlists|featured|about|community|channels)/?$""",
        RegexOption.IGNORE_CASE,
    )

    /** The HLS manifest names a PO token is inserted before. */
    private val HLS_TAILS = listOf("/file/index.m3u8", "/playlist/index.m3u8")

    /**
     * A PO token is platform-locked: it belongs on Web stream URLs only, as a
     * `pot` query parameter or as a `/pot/<token>` path segment before an HLS
     * manifest. Other clients' URLs (VisionOS among them) take none, so a Web
     * token sent on one is simply wrong.
     */
    private fun applyPoToken(url: String, poToken: String?): String {
        val token = poToken?.trim().orEmpty()
        if (token.isBlank() || !YoutubeParsingHelper.isWebStreamingUrl(url)) return url
        return runCatching {
            val parsed = url.toHttpUrlOrNull() ?: return url
            if (parsed.queryParameter("pot") != null || parsed.queryParameter("po_token") != null) return url
            val builder = parsed.newBuilder()
            val path = parsed.encodedPath
            val tail = HLS_TAILS.firstOrNull { path.endsWith(it) }
            if (tail != null) {
                // .../hls/pot/<token>/file/index.m3u8
                builder.encodedPath(path.removeSuffix(tail) + "/pot/" + java.net.URLEncoder.encode(token, "UTF-8") + tail)
                builder.build().toString()
            } else {
                builder.addQueryParameter("pot", token).build().toString()
            }
        }.getOrDefault(url)
    }

    /**
     * The extractor's downloader, built like NewPipe's DownloaderImpl: OkHttp
     * (here the shared client, so Secure DNS covers extraction too), its desktop
     * Firefox user agent with the extractor's own headers on top, transparent
     * gzip, and HTTP 429 reported as a ReCaptchaException. No cookies, no login.
     */
    private class TubeDownloader : Downloader() {

        override fun execute(request: Request): Response {
            val wait = TubeRateLimit.waitMs()
            if (wait > 0) {
                throw ReCaptchaException("YouTube rate limit (retry in ${((wait + 999) / 1000)}s)", request.url())
            }
            val data = request.dataToSend()
            val body = when {
                data != null -> data.toRequestBody(null)
                request.httpMethod() == "POST" -> ByteArray(0).toRequestBody(null)
                else -> null
            }
            val builder = okhttp3.Request.Builder()
                .url(request.url())
                .method(request.httpMethod(), body)
                .header("User-Agent", TubeHttp.USER_AGENT)
                .header("Accept-Language", "en-US,en;q=0.9")
            request.headers().forEach { (name, values) ->
                builder.removeHeader(name)
                values.forEach { builder.addHeader(name, it) }
            }
            TubeHttp.extractorClient().newCall(builder.build()).execute().use { response ->
                // YouTube's rate limit: the extractor and the screens see a rate
                // limit, not a parse error.
                if (response.code == 429) {
                    TubeRateLimit.note429(Retry.retryAfterMs(response.header("Retry-After")))
                    throw ReCaptchaException("YouTube rate limit (HTTP 429)", request.url())
                }
                return Response(
                    response.code,
                    response.message,
                    response.headers.toMultimap(),
                    response.body?.string().orEmpty(),
                    response.request.url.toString(),
                )
            }
        }
    }
}
