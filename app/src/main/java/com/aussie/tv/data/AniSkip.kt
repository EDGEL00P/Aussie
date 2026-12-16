package com.aussie.tv.data

import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * Community skip times. AniSkip is keyed by MyAnimeList id + episode number and
 * returns op/ed/recap windows; a 404 simply means nobody has submitted times.
 * MAL ids are resolved through Jikan's public search when a request doesn't
 * already carry one.
 */
object AniSkip {

    private const val SKIP_BASE = "https://api.aniskip.com/v2/skip-times"
    private const val JIKAN = "https://api.jikan.moe/v4/anime"

    private val skipCache = LruCache<String, List<SkipSegment>>(96)
    private val malCache = LruCache<String, Int>(128)

    suspend fun fetch(malId: Int, episode: Int, durationSec: Double): List<SkipSegment> =
        withContext(Dispatchers.IO) {
            if (malId <= 0 || episode <= 0) return@withContext emptyList()
            val key = "$malId:$episode"
            skipCache.get(key)?.let { return@withContext it }

            val length = String.format(Locale.US, "%.3f", durationSec.coerceAtLeast(0.0))
            val url = "$SKIP_BASE/$malId/$episode" +
                "?types=op&types=ed&types=mixed-op&types=mixed-ed&types=recap" +
                "&episodeLength=$length"

            var cacheable = false
            val result = try {
                val json = JSONObject(Net.get(url, timeoutMs = 8_000))
                cacheable = true
                if (!json.optBoolean("found")) {
                    emptyList()
                } else {
                    val array = json.optJSONArray("results")
                    val out = ArrayList<SkipSegment>()
                    if (array != null) {
                        for (i in 0 until array.length()) {
                            val entry = array.optJSONObject(i) ?: continue
                            val interval = entry.optJSONObject("interval") ?: continue
                            val startSec = interval.optDouble("startTime")
                            val endSec = interval.optDouble("endTime")
                            if (!startSec.isFinite() || !endSec.isFinite() || startSec < 0.0) continue
                            val start = (startSec * 1000.0).toLong()
                            val end = (endSec * 1000.0).toLong()
                            if (end <= start) continue
                            out.add(
                                SkipSegment(
                                    type = entry.str("skipType").ifBlank { "op" },
                                    startMs = start,
                                    endMs = end,
                                    source = "aniskip",
                                ),
                            )
                        }
                    }
                    out.sortBy { it.startMs }
                    out
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: HttpStatusException) {
                // 404 genuinely means no skip times submitted; transient 429/5xx are not cached.
                if (e.code == 404) cacheable = true
                emptyList()
            } catch (e: Exception) {
                emptyList()
            }

            if (cacheable) skipCache.put(key, result)
            result
        }

    suspend fun resolveMalId(title: String): Int? = withContext(Dispatchers.IO) {
        val clean = normalize(title)
        if (clean.length < 3) return@withContext null
        malCache.get(clean)?.let { return@withContext it }

        val query = URLEncoder.encode(SearchText.searchPhrase(title), "UTF-8")
        val found = try {
            val json = JSONObject(Net.get("$JIKAN?q=$query&limit=5", timeoutMs = 8_000))
            val array = json.optJSONArray("data") ?: return@withContext null
            var bestId = 0
            var bestScore = 0.0
            for (i in 0 until array.length()) {
                val entry = array.optJSONObject(i) ?: continue
                val id = entry.optInt("mal_id")
                if (id <= 0) continue
                val candidates = listOf(
                    entry.str("title"),
                    entry.str("title_english"),
                    entry.str("title_japanese"),
                )
                // Shared banded matcher: exact/prefix/word-start beat substring,
                // and a small typo still counts through local edit distance.
                val score = candidates.maxOf { candidate -> SearchText.match(clean, candidate).score }
                if (score > bestScore) {
                    bestScore = score
                    bestId = id
                }
            }
            if (bestScore >= SearchText.BAND_WORD_START) bestId else null
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            null
        }

        if (found != null) malCache.put(clean, found)
        found
    }

    private fun normalize(value: String): String = SearchText.normalize(value, releaseNoise = true)
}
