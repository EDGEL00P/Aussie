package com.aussie.tv.data

import java.util.Locale

/**
 * Shared channel-name normalisation for the EPG and sports pipelines:
 * provider/quality noise stripping and word-token extraction, plus the
 * [Entry]/[Result] types the match pipeline passes around. Scoring and
 * candidate selection live in [EpgExact]; the fuzzy matcher that used to live
 * here had no callers left once production matching moved to `preciseMatch`
 * and was retired. [EpgExact] and [SportsEngine] both read tokens from this
 * object so they see identical text rules.
 */
object EpgMatch {

    /** One channel advertised by an EPG source. */
    data class Entry(
        val id: String,
        val names: List<String>,
        val source: String,
        val rank: Int,
        /** Channel icon from the guide, when it publishes one. */
        val icon: String? = null,
    ) {
        val primaryName: String get() = names.firstOrNull().orEmpty()
    }

    /** Outcome for one playlist channel. */
    data class Result(
        val channelId: String,
        val channelName: String,
        val epgId: String?,
        val epgName: String?,
        val source: String?,
        val score: Int,
        val type: String,
    ) {
        val confidence: String
            get() = when {
                score >= 90 -> "HIGH"
                score >= 75 -> "REVIEW"
                score > 0 -> "LOW"
                else -> "NONE"
            }

        val autoApply: Boolean get() = score >= AUTO_APPLY_MIN && !epgId.isNullOrBlank()
    }

    const val AUTO_APPLY_MIN = 80

    /** Provider clutter is dropped; real network/league brands (sky, nba, nfl, mlb, red) stay. */
    private val PROVIDER_PREFIXES = setOf(
        "now", "vip", "prime", "dstv",
        "vo", "mxc", "wow", "mnc", "total", "live", "xtream", "ultra",
        "max", "smart", "fast", "top", "best", "x", "iptv", "tv", "ott",
    )

    private val STOPWORDS = setOf(
        "the", "and", "for", "with", "of", "a", "an", "to", "in", "on", "at",
        "channel", "ch", "tv", "network", "television", "official",
    )

    private val NOISE = Regex(
        "\\b(?:vip|backup|back up|raw|alt|alternative|replay|promo|sample|test)\\b"
    )
    private val QUALITY = Regex(
        "\\b(?:fhd|hd|uhd|sd|4k|8k|hdr|hdr10|hevc|h264|h265|x264|x265|1080p|1080i|720p|720i|576p|480p|2160p|\\d+fps|\\d+bit)\\b"
    )
    private val SUPERSCRIPTS = Regex("[\\u1D00-\\u1DFF\\u2070-\\u209F]")
    private val SHIFT_RE = Regex("\\+\\d+")

    /** Lowercase, strip provider/quality noise, collapse to word tokens while keeping trailing `+`. */
    fun normalize(raw: String): String {
        var s = EpgExact.preprocess(raw).lowercase(Locale.US)
        if (s.any { it.code >= 0x1D00 }) s = s.replace(SUPERSCRIPTS, " ")
        s = s.replace(QUALITY, " ")
        s = s.replace(NOISE, " ")
        if ('+' in s) s = s.replace(SHIFT_RE, " ")
        val tokens = ArrayList<String>(8)
        val sb = StringBuilder(16)
        for (i in 0 until s.length) {
            val c = s[i]
            if ((c in 'a'..'z') || (c in '0'..'9') || (c == '+' && sb.isNotEmpty())) {
                sb.append(c)
            } else if (sb.isNotEmpty()) {
                tokens.add(sb.toString())
                sb.setLength(0)
            }
        }
        if (sb.isNotEmpty()) tokens.add(sb.toString())
        var skip = 0
        while (skip < tokens.size - 1 && tokens[skip] in PROVIDER_PREFIXES) skip++
        if (skip == 0) return tokens.joinToString(" ")
        return tokens.subList(skip, tokens.size).joinToString(" ")
    }

    fun tokens(normalized: String): List<String> =
        normalized.split(' ').filter { it.length >= 2 && it !in STOPWORDS }.distinct()
}
