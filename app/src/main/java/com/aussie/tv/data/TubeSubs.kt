package com.aussie.tv.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

/** A channel the viewer follows. Kept on the box; no account needed. */
data class TubeSub(val id: String, val name: String, val avatar: String? = null)

/**
 * Subscriptions without a Google account. The feed is each followed channel's
 * public upload feed (`feeds/videos.xml`), merged newest first. It needs no
 * sign-in and YouTube's proof-of-origin checks never touch it, so it plays by
 * the same path as any other video. A signed-in account can seed and sync the
 * list through [TubeAccount]; the videos themselves still come from the feeds.
 */
object TubeSubs {

    private const val PREFS = "aussie_tube"
    private const val KEY_SUBS = "subs"
    private const val MAX_SUBS = 80
    private const val FEED_CAP = 120
    private const val TTL_MS = 2 * 60_000L

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---- The followed list ----

    fun all(context: Context): List<TubeSub> {
        val raw = prefs(context).getString(KEY_SUBS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                TubeSub(id, o.optString("name", id), o.optString("avatar").takeIf { it.isNotBlank() })
            }
        }.getOrDefault(emptyList())
    }

    fun isSubscribed(context: Context, id: String?): Boolean =
        id != null && all(context).any { it.id == id }

    private fun save(context: Context, subs: List<TubeSub>) {
        val array = JSONArray()
        subs.take(MAX_SUBS).forEach { sub ->
            array.put(JSONObject().put("id", sub.id).put("name", sub.name).apply {
                sub.avatar?.let { put("avatar", it) }
            })
        }
        prefs(context).edit().putString(KEY_SUBS, array.toString()).apply()
        invalidateCache()
    }

    /**
     * Serialises read-modify-write on the followed list. Two taps that arrive
     * together used to read the same list, and the second write dropped the
     * first: the button and the list could end up disagreeing.
     */
    private val writeLock = Any()

    /** Subscribes, or unsubscribes if already followed. Returns true when now followed. */
    fun toggle(context: Context, sub: TubeSub): Boolean = synchronized(writeLock) {
        val current = all(context)
        val now = if (current.any { it.id == sub.id }) {
            current.filterNot { it.id == sub.id }
        } else {
            listOf(sub) + current
        }
        save(context, now)
        now.any { it.id == sub.id }
    }

    // ---- The feed ----

    private data class FeedCache(val key: String, val at: Long, val items: List<YouTubeVideo>)

    @Volatile private var feedCache: FeedCache? = null

    fun invalidateCache() { feedCache = null }

    suspend fun feed(context: Context, force: Boolean = false): List<YouTubeVideo> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val subs = all(context)
        val signedIn = TubeSession.signedIn(context)
        val gen = TubeSession.currentGeneration()
        val key = subs.joinToString(",") { it.id } + "|signed=" + signedIn + "|gen=" + gen
        val now = System.currentTimeMillis()
        if (subs.isEmpty() && !signedIn) {
            feedCache = FeedCache(key, now, emptyList())
            return@withContext emptyList()
        }
        val snap = feedCache
        if (!force && snap != null && key == snap.key && snap.items.isNotEmpty() && now - snap.at < TTL_MS) {
            return@withContext snap.items
        }

        // Signed-in: prefer InnerTube subscriptions feed for richer metadata, then
        // merge with RSS (no-auth fallback) so local-only follows still appear.
        val innerResult = if (signedIn) {
            attempt { TubeAccount.subscriptionVideos(context) }
        } else null
        val inner = innerResult?.getOrNull().orEmpty()

        val rssResults = if (subs.isEmpty()) emptyList() else {
            val gate = Semaphore(6)
            coroutineScope {
                subs.map { sub ->
                    async {
                        gate.withPermit {
                            attempt {
                                parseFeed(Net.get("https://www.youtube.com/feeds/videos.xml?channel_id=${sub.id}"))
                            }
                        }
                    }
                }.awaitAll()
            }
        }
        val rss = merge(rssResults.mapNotNull { it.getOrNull() })
        val merged = (inner + rss)
            .distinctBy { it.videoId }
            .take(FEED_CAP)
        // Every source failed: say so. An empty list means "no videos", and
        // showing that for an outage is a lie.
        if (merged.isEmpty()) {
            val failure = innerResult?.exceptionOrNull()
                ?: rssResults.firstNotNullOfOrNull { it.exceptionOrNull() }
            if (failure != null) throw failure
        }
        feedCache = FeedCache(key, System.currentTimeMillis(), merged)
        merged
    }

    /** Newest first, one entry per video, capped. */
    internal fun merge(lists: List<List<FeedEntry>>): List<YouTubeVideo> =
        lists.flatten()
            .distinctBy { it.videoId }
            .sortedByDescending { it.publishedMs }
            .take(FEED_CAP)
            .map { it.toVideo() }

    // ---- Atom feed parsing (public, no key) ----

    internal data class FeedEntry(
        val videoId: String,
        val title: String,
        val channel: String?,
        val thumb: String,
        val publishedMs: Long,
    ) {
        fun toVideo() = YouTubeVideo(
            videoId = videoId,
            title = title,
            channel = channel ?: "YouTube",
            thumbnail = thumb,
            durationSec = 0,
            views = 0,
            published = uploadAge(publishedMs),
            live = false,
        )
    }

    private val ENTRY = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
    private val LINK_ALT = Regex("""<link\b[^>]*rel="alternate"[^>]*href="([^"]+)"""", RegexOption.IGNORE_CASE)
    private val LINK_HREF = Regex("""<link\b[^>]*href="([^"]+)"""", RegexOption.IGNORE_CASE)
    private val AUTHOR = Regex("<author>.*?<name>(.*?)</name>", RegexOption.DOT_MATCHES_ALL)
    private val THUMB = Regex("<media:thumbnail url=\"(.*?)\"")
    private val TAG_VIDEO_ID = Regex("<yt:videoId>(.*?)</yt:videoId>", RegexOption.DOT_MATCHES_ALL)
    private val TAG_TITLE = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL)
    private val TAG_PUBLISHED = Regex("<published>(.*?)</published>", RegexOption.DOT_MATCHES_ALL)

    internal fun unescape(s: String): String = s
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&apos;", "'").replace("&amp;", "&")

    private fun parseTime(iso: String?): Long {
        if (iso.isNullOrBlank()) return 0L
        return runCatching {
            java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli()
        }.getOrDefault(0L)
    }

    /** Videos in a channel's Atom feed. Shorts are left out (links to /shorts/, not full videos). */
    internal fun parseFeed(xml: String): List<FeedEntry> =
        ENTRY.findAll(xml).mapNotNull { m ->
            val b = m.groupValues[1]
            val entryLink = (LINK_ALT.find(b) ?: LINK_HREF.find(b))?.groupValues?.getOrNull(1).orEmpty()
            if (entryLink.contains("youtube.com/shorts/", ignoreCase = true)) return@mapNotNull null
            val id = TAG_VIDEO_ID.find(b)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val title = TAG_TITLE.find(b)?.groupValues?.get(1)?.trim()?.let(::unescape)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val author = AUTHOR.find(b)?.groupValues?.get(1)?.let(::unescape)
            val thumb = THUMB.find(b)?.groupValues?.get(1) ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
            FeedEntry(id, title, author, thumb, parseTime(TAG_PUBLISHED.find(b)?.groupValues?.get(1)?.trim()))
        }.toList()

    /** YouTube's own phrasing for a clip's age ("3 days ago", "2 weeks ago"). */
    internal fun uploadAge(publishedMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (publishedMs <= 0L) return ""
        val min = ((nowMs - publishedMs) / 60_000L).coerceAtLeast(0)
        val hours = min / 60L
        val days = hours / 24L
        return when {
            min < 1L -> "just now"
            min < 60L -> "$min ${plural(min, "minute")} ago"
            hours < 24L -> "$hours ${plural(hours, "hour")} ago"
            days < 7L -> "$days ${plural(days, "day")} ago"
            days < 30L -> "${days / 7L} ${plural(days / 7L, "week")} ago"
            days < 365L -> "${days / 30L} ${plural(days / 30L, "month")} ago"
            else -> "${days / 365L} ${plural(days / 365L, "year")} ago"
        }
    }

    private fun plural(n: Long, unit: String) = if (n == 1L) unit else "${unit}s"
}
