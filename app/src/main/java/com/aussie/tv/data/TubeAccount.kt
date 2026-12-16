package com.aussie.tv.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Actions that change the signed-in account, on the ANDROID InnerTube client -
 * the one that takes a plain Bearer token. Subscribing here mirrors the follow
 * to the viewer's real YouTube account; the on-device [TubeSubs] list is what
 * actually builds the feed, so callers update both. Every call returns false
 * when signed out or when YouTube refuses.
 */
object TubeAccount {

    private const val API = "https://www.youtube.com/youtubei/v1/"

    // The TV client: the one that accepts the TV sign-in grant as a plain Bearer
    // token (the old Android client does not). Version as shipped by maintained
    // TV clients in December 2026.
    private const val CLIENT_NAME = "TVHTML5"
    private const val CLIENT_NUMBER = "7"
    private const val CLIENT_VERSION = "21.26.364"

    // A subscribe carries the `params` of the channel's own subscribe button,
    // which this app does not read. Maintained TV clients send an empty value
    // in its place rather than a guessed constant.
    private const val SUBSCRIBE_PARAMS = ""
    private const val UNSUBSCRIBE_PARAMS = ""

    suspend fun subscribe(context: Context, channelId: String): Boolean =
        post(context, "subscription/subscribe",
            "\"channelIds\":[${quoted(channelId)}],\"params\":\"$SUBSCRIBE_PARAMS\"")

    suspend fun unsubscribe(context: Context, channelId: String): Boolean =
        post(context, "subscription/unsubscribe",
            "\"channelIds\":[${quoted(channelId)}],\"params\":\"$UNSUBSCRIBE_PARAMS\"")

    /** The session's visitor id, read from each response and sent on the next request. */
    @Volatile private var visitorData: String? = null

    /** Drops everything tied to the account that was just signed out. */
    fun clearSession() {
        visitorData = null
    }

    private fun body(extraMember: String): ByteArray {
        val visitor = visitorData?.takeIf { it.isNotBlank() }?.let { ",\"visitorData\":${quoted(it)}" }.orEmpty()
        return ("{\"context\":{\"client\":{\"clientName\":\"$CLIENT_NAME\",\"clientVersion\":\"$CLIENT_VERSION\"," +
            "\"hl\":\"en\",\"gl\":\"US\"$visitor}},\"contentCheckOk\":true,\"racyCheckOk\":true,$extraMember}").toByteArray()
    }

    private suspend fun post(context: Context, route: String, extraMember: String): Boolean =
        withContext(Dispatchers.IO) {
            postJson(context, route, extraMember) != null
        }

    /** Signed-in subscriptions feed via InnerTube (richer than RSS); null on failure/signed-out. */
    suspend fun subscriptionVideos(context: Context, limit: Int = 60): List<YouTubeVideo>? =
        withContext(Dispatchers.IO) {
            val out = ArrayList<YouTubeVideo>(limit)
            val seen = HashSet<String>()
            val usedTokens = HashSet<String>()
            var continuation: String? = null
            var page = 0
            while (out.size < limit && page < 3) {
                val json = if (continuation == null) {
                    postJson(context, "browse", "\"browseId\":\"FEsubscriptions\"")
                } else {
                    postJson(context, "browse", "\"continuation\":${JSONObject.quote(continuation)}")
                } ?: break
                val root = runCatching { JSONObject(json) }.getOrNull() ?: break
                collectVideoRenderers(root, out, seen, limit)
                continuation = findContinuation(root)
                page++
                if (continuation.isNullOrBlank() || !usedTokens.add(continuation)) break
            }
            out.takeIf { it.isNotEmpty() }
        }

    internal fun parseSubscriptionVideos(json: String, limit: Int = 60): List<YouTubeVideo> {
        val out = ArrayList<YouTubeVideo>(limit)
        collectVideoRenderers(runCatching { JSONObject(json) }.getOrNull() ?: return emptyList(), out, HashSet(), limit)
        return out
    }

    private suspend fun postJson(context: Context, route: String, extraMember: String): String? {
        var token = TubeSession.bearer(context) ?: return null
        repeat(2) { attempt ->
            try {
                val headers = mapOf(
                    "Content-Type" to "application/json",
                    "User-Agent" to TubeHttp.USER_AGENT,
                    "Origin" to "https://www.youtube.com",
                    "Referer" to "https://www.youtube.com/tv",
                    "X-YouTube-Client-Name" to CLIENT_NUMBER,
                    "X-YouTube-Client-Version" to CLIENT_VERSION,
                    "Authorization" to "Bearer $token",
                ) + (visitorData?.takeIf { it.isNotBlank() }?.let { mapOf("X-Goog-Visitor-Id" to it) } ?: emptyMap())
                val json = Net.request("POST", "$API$route?prettyPrint=false", headers, body(extraMember))
                // The visitor id belongs to the session and is echoed back on every page.
                runCatching { JSONObject(json).optJSONObject("responseContext")?.strOrNull("visitorData") }
                    .getOrNull()?.takeIf { it.isNotBlank() }?.let { visitorData = it }
                return json
            } catch (e: HttpStatusException) {
                // A 401 means the cached access token lapsed; re-mint once and retry.
                if (e.code == 401 && attempt == 0) {
                    TubeSession.invalidate()
                    token = TubeSession.bearer(context) ?: return null
                } else {
                    return null
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                return null
            }
        }
        return null
    }

    private fun collectVideoRenderers(node: Any?, out: MutableList<YouTubeVideo>, seen: MutableSet<String>, limit: Int) {
        if (out.size >= limit || node == null) return
        when (node) {
            is JSONObject -> {
                // Feeds mix older renderers with the newest view model: every shape is read.
                node.optJSONObject("videoRenderer")?.let { renderVideo(it, out, seen, limit) }
                node.optJSONObject("gridVideoRenderer")?.let { renderVideo(it, out, seen, limit) }
                node.optJSONObject("tileRenderer")?.let { renderVideo(it, out, seen, limit) }
                node.optJSONObject("lockupViewModel")?.let { renderLockup(it, out, seen, limit) }
                val keys = node.keys()
                while (keys.hasNext() && out.size < limit) {
                    val k = keys.next()
                    if (k in ITEM_KEYS) continue
                    collectVideoRenderers(node.opt(k), out, seen, limit)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    if (out.size >= limit) return
                    collectVideoRenderers(node.opt(i), out, seen, limit)
                }
            }
        }
    }

    private val ITEM_KEYS = setOf("videoRenderer", "gridVideoRenderer", "tileRenderer", "lockupViewModel")

    private fun renderVideo(v: JSONObject, out: MutableList<YouTubeVideo>, seen: MutableSet<String>, limit: Int) {
        if (out.size >= limit) return
        // TVHTML5 tileRenderer stores videoId inside onSelectCommand.watchEndpoint rather than at the top level.
        val id = v.strOrNull("videoId")
            ?: v.optJSONObject("onSelectCommand")?.optJSONObject("watchEndpoint")?.strOrNull("videoId")
            ?: v.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")?.strOrNull("videoId")
            ?: return
        if (!seen.add(id)) return
        // A TVHTML5 tile keeps its artwork and duration in the header, not at the top.
        val tileMeta = v.optJSONObject("metadata")?.optJSONObject("tileMetadataRenderer")
        val header = v.optJSONObject("header")?.optJSONObject("tileHeaderRenderer")
        val title = textOf(v.opt("title")) ?: textOf(tileMeta?.opt("title")) ?: return
        // The metadata lines are channel, views and age, but not in a fixed
        // order across layouts: classify by what each line says.
        val lines = tileLines(tileMeta)
        val channel = textOf(v.opt("ownerText"))
            ?: textOf(v.opt("shortBylineText"))
            ?: lines.firstOrNull { !it.looksLikeViews() && !it.looksLikeAge() }
            ?: "YouTube"
        val published = textOf(v.opt("publishedTimeText")).orEmpty()
            .ifBlank { lines.firstOrNull { it.looksLikeAge() }.orEmpty() }
        val viewsText = textOf(v.opt("viewCountText")).orEmpty()
            .ifBlank { lines.firstOrNull { it.looksLikeViews() }.orEmpty() }
        val lengthText = textOf(v.opt("lengthText")).orEmpty().ifBlank { tileLength(header) }
        val badges = v.optJSONArray("badges")
        val hasLiveBadge = badges != null && (0 until badges.length()).any { i ->
            val renderer = badges.optJSONObject(i)?.optJSONObject("metadataBadgeRenderer")
            renderer?.str("style").equals("BADGE_STYLE_TYPE_LIVE_NOW", true) ||
                renderer?.str("label")?.startsWith("LIVE", true) == true
        }
        // Live also shows as an overlay on the thumbnail rather than a badge.
        val overlays = header?.optJSONArray("thumbnailOverlays") ?: v.optJSONArray("thumbnailOverlays")
        val liveOverlay = overlays != null && (0 until overlays.length()).any { i ->
            val overlay = overlays.optJSONObject(i)?.optJSONObject("thumbnailOverlayTimeStatusRenderer")
            overlay?.str("style").equals("LIVE", true) ||
                textOf(overlay?.opt("text"))?.contains("LIVE", true) == true
        }
        val live = hasLiveBadge || liveOverlay || viewsText.contains("watching", true)
        val thumb = thumbOf(header?.optJSONObject("thumbnail"))
            ?: thumbOf(v.optJSONObject("thumbnail"))
            ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
        out += YouTubeVideo(
            videoId = id,
            title = title,
            channel = channel,
            thumbnail = thumb,
            durationSec = parseDuration(lengthText),
            views = parseViews(viewsText),
            published = published,
            live = live,
        )
    }

    /** The newest feed item: a view model rather than a renderer. */
    private fun renderLockup(v: JSONObject, out: MutableList<YouTubeVideo>, seen: MutableSet<String>, limit: Int) {
        if (out.size >= limit) return
        val type = v.str("contentType")
        if (type.isNotBlank() && type != "VIDEO") return
        val tap = v.optJSONObject("rendererContext")?.optJSONObject("commandContext")
            ?.optJSONObject("onTap")?.optJSONObject("innertubeCommand")
        if (tap?.has("playlistEndpoint") == true) return
        val id = v.strOrNull("contentId") ?: return
        if (!seen.add(id)) return
        val meta = v.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel") ?: return
        val title = meta.optJSONObject("title")?.strOrNull("content") ?: return
        // Rows of parts: the first part names the channel, the rest carry length and views.
        val texts = ArrayList<String>()
        meta.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")?.optJSONArray("metadataRows")?.let { rows ->
            for (r in 0 until rows.length()) rows.optJSONObject(r)?.optJSONArray("metadataParts")?.let { parts ->
                for (p in 0 until parts.length()) {
                    parts.optJSONObject(p)?.optJSONObject("text")?.strOrNull("content")?.let { texts += it }
                }
            }
        }
        val channel = texts.firstOrNull() ?: "YouTube"
        val rest = texts.drop(1)
        val lengthText = rest.firstOrNull { CLOCK.matches(it) }.orEmpty()
        val viewsText = rest.firstOrNull { it.contains("views", true) || it.contains("watching", true) }.orEmpty()
        val image = v.optJSONObject("contentImage")?.optJSONObject("thumbnailViewModel")
        val thumb = bestSource(image?.optJSONObject("image")?.optJSONArray("sources"))
            ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
        val badges = image?.optJSONObject("overlayMetadata")?.optJSONObject("thumbnailOverlayBadgeViewModel")
            ?.optJSONArray("thumbnailBadges")
        val liveBadge = badges != null && (0 until badges.length()).any { i ->
            badges.optJSONObject(i)?.optJSONObject("thumbnailBadgeViewModel")?.str("badgeStyle")
                .equals("THUMBNAIL_OVERLAY_BADGE_STYLE_LIVE", true)
        }
        out += YouTubeVideo(
            videoId = id,
            title = title,
            channel = channel,
            thumbnail = thumb,
            durationSec = parseDuration(lengthText),
            views = parseViews(viewsText),
            published = rest.firstOrNull { it.contains("ago", true) }.orEmpty(),
            live = liveBadge || viewsText.contains("watching", true),
        )
    }

    private val CLOCK = Regex("""^\d{1,2}:\d{2}(?::\d{2})?$""")

    private fun textOf(node: Any?): String? = when (node) {
        is JSONObject -> {
            node.str("simpleText").takeIf { it.isNotBlank() }
                ?: node.optJSONArray("runs")?.let { runs ->
                    (0 until runs.length()).mapNotNull { i ->
                        runs.optJSONObject(i)?.strOrNull("text")
                    }.joinToString("").takeIf { it.isNotBlank() }
                }
        }
        is String -> node.takeIf { it.isNotBlank() }
        else -> null
    }

    /** Every text line of a TVHTML5 tile's metadata block, in the layout's order. */
    private fun tileLines(meta: JSONObject?): List<String> {
        val lines = meta?.optJSONArray("lines") ?: return emptyList()
        return (0 until lines.length()).mapNotNull { i ->
            val items = lines.optJSONObject(i)?.optJSONObject("lineRenderer")?.optJSONArray("items")
                ?: return@mapNotNull null
            (0 until items.length())
                .mapNotNull { j ->
                    textOf(items.optJSONObject(j)?.optJSONObject("lineItemRenderer")?.opt("text"))
                }
                .joinToString(" ")
                .takeIf { it.isNotBlank() }
        }
    }

    /** "1.2M views", "3,456 watching": a line that counts an audience. */
    private fun String.looksLikeViews(): Boolean =
        contains("view", true) || contains("watching", true)

    /** "3 days ago", "Streamed 2 weeks ago", "Scheduled for 5 May": a line that dates it. */
    private fun String.looksLikeAge(): Boolean =
        contains("ago", true) || startsWith("Streamed", true) ||
            startsWith("Premiere", true) || startsWith("Scheduled", true) ||
            contains("waiting", true)

    /** A TVHTML5 tile carries its duration as a time-status overlay, not lengthText. */
    private fun tileLength(header: JSONObject?): String {
        val overlays = header?.optJSONArray("thumbnailOverlays") ?: return ""
        for (i in 0 until overlays.length()) {
            val time = overlays.optJSONObject(i)?.optJSONObject("thumbnailOverlayTimeStatusRenderer") ?: continue
            val text = textOf(time.opt("text")).orEmpty()
            if (text.contains(":")) return text
        }
        return ""
    }

    /** The widest of an image's sources. */
    private fun bestSource(sources: JSONArray?): String? {
        var best: String? = null
        var bestW = -1
        if (sources != null) for (i in 0 until sources.length()) {
            val o = sources.optJSONObject(i) ?: continue
            val url = o.strOrNull("url") ?: continue
            val w = o.optInt("width", 0)
            if (w >= bestW) { bestW = w; best = url }
        }
        return best?.let { if (it.startsWith("//")) "https:$it" else it }
    }

    private fun thumbOf(thumb: JSONObject?): String? = bestSource(thumb?.optJSONArray("thumbnails"))

    private fun parseDuration(text: String): Long {
        val parts = text.trim().split(":").mapNotNull { it.toLongOrNull() }
        if (parts.isEmpty()) return 0
        return when (parts.size) {
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            2 -> parts[0] * 60 + parts[1]
            1 -> parts[0]
            else -> 0
        }
    }

    private val VIEWS_RE = Regex("""([\d.]+)\s*([kmb])?""")

    private fun parseViews(text: String): Long {
        val t = text.lowercase().replace(",", "").trim()
        val m = VIEWS_RE.find(t) ?: return 0
        val n = m.groupValues[1].toDoubleOrNull() ?: return 0
        val mult = when (m.groupValues.getOrNull(2)) {
            "k" -> 1_000.0
            "m" -> 1_000_000.0
            "b" -> 1_000_000_000.0
            else -> 1.0
        }
        return (n * mult).toLong()
    }

    internal fun findContinuation(node: Any?): String? =
        findInContinuationItems(node) ?: findNextContinuation(node)

    private val FILTER_CHIP_KEYS = setOf("chipCloudRenderer", "chipCloudChipRenderer", "feedFilterChipBarRenderer")

    private fun findNextContinuation(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("continuationCommand")?.strOrNull("token")?.let { return it }
                node.optJSONObject("nextContinuationData")?.strOrNull("continuation")?.let { return it }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    // Never follow filter chip continuation tokens on the last page (M53).
                    if (key in FILTER_CHIP_KEYS) continue
                    val found = findNextContinuation(node.opt(key))
                    if (!found.isNullOrBlank()) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findNextContinuation(node.opt(i))
                    if (!found.isNullOrBlank()) return found
                }
            }
        }
        return null
    }

    private fun findInContinuationItems(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("continuationItemRenderer")?.let { item ->
                    findAnyContinuation(item)?.let { return it }
                }
                // The newest feeds wrap the token in a view model instead.
                node.optJSONObject("continuationItemViewModel")?.strOrNull("continuation")?.let { return it }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findInContinuationItems(node.opt(keys.next()))
                    if (!found.isNullOrBlank()) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findInContinuationItems(node.opt(i))
                    if (!found.isNullOrBlank()) return found
                }
            }
        }
        return null
    }

    private fun findAnyContinuation(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("continuationCommand")?.strOrNull("token")?.let { return it }
                node.optJSONObject("nextContinuationData")?.strOrNull("continuation")?.let { return it }
                node.optJSONObject("reloadContinuationData")?.strOrNull("continuation")?.let { return it }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findAnyContinuation(node.opt(keys.next()))
                    if (!found.isNullOrBlank()) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findAnyContinuation(node.opt(i))
                    if (!found.isNullOrBlank()) return found
                }
            }
        }
        return null
    }

    private fun quoted(value: String): String = JSONObject.quote(value)
}
