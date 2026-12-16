package com.aussie.tv.data

/**
 * Channel-name cleanup and duplicate grouping for M3U and Xtream playlists.
 *
 * Panels repeat one channel at several qualities ("USA: ESPN HD", "USA: ESPN
 * FHD", "USA: ESPN 4K"). This keeps one entry per channel, picks the best
 * quality as the playable copy and keeps the others as [Channel.variants].
 *
 * Names lose country prefixes ("USA:", "|UK|") and quality tags ("HD", "FHD",
 * "4K", "24/7") so the list reads like a channel list, not like a file list.
 */
object ChannelHygiene {

    private val COUNTRIES = setOf(
        "usa", "us", "uk", "gb", "england", "scotland", "wales", "sco", "wal",
        "ca", "can", "canada", "au", "aus", "australia", "nz", "nzl", "ie", "ire", "eire", "ireland",
        "de", "germany", "fr", "france", "it", "italy", "es", "spain", "pt", "portugal",
        "nl", "netherlands", "be", "belgium", "ch", "switzerland", "at", "austria",
        "se", "sweden", "no", "norway", "dk", "denmark", "fi", "finland", "pl", "poland",
        "cz", "ro", "hu", "bg", "gr", "greece", "tr", "turkey", "ru", "russia", "ua",
        "ukraine", "br", "brazil", "mx", "mexico", "ar", "argentina", "cl", "chile",
        "co", "colombia", "pe", "peru", "in", "india", "pk", "pakistan", "bd", "bangladesh",
        "ae", "uae", "sa", "saudi", "qa", "qatar", "il", "israel", "eg", "egypt",
        "za", "ng", "ke", "ma", "ph", "cn", "jp", "kr", "tw", "vn", "th", "my", "id",
        "arabic", "latino", "africa",
        "albania", "armenia", "azerbaijan", "bahrain", "balkan", "balkans", "belarus",
        "bosnia", "caribbean", "croatia", "cyprus", "czechia", "estonia", "ex",
        "georgia", "ghana", "indonesia", "iran", "iraq", "jordan", "kazakhstan",
        "kosovo", "kuwait", "latam", "latvia", "lebanon", "libya", "lithuania",
        "macedonia", "maghreb", "malaysia", "malta", "mena", "moldova", "montenegro",
        "morocco", "nigeria", "nordic", "oman", "palestine", "philippines", "romania",
        "scandinavia", "serbia", "slovakia", "slovenia", "sudan", "syria", "tunisia",
        "uzbekistan", "venezuela", "vietnam", "yemen",
    )

    /** Common English words / US state codes that must not trigger foreign-market match in bare text. */
    private val AMBIGUOUS_CODES = setOf("in", "no", "be", "at", "it", "ar", "co", "de", "il", "ma", "id", "my")

    /** Non-market panel prefixes (tiers, quality, continents, English networks/leagues) that must never look like foreign markets. */
    private val NON_MARKET_PREFIXES = setOf(
        "vip", "hd", "fhd", "uhd", "sd", "4k", "8k", "ppv", "raw", "bk", "vod", "live",
        "eu", "am", "as", "af", "int", "eng", "en", "new", "top", "all",
        "nfl", "nba", "mlb", "nhl", "ufc", "wwe", "f1", "afl", "nrl", "epl",
        "fox", "hbo", "bbc", "sky", "cbs", "nbc", "abc", "tnt", "dazn", "espn",
        "itv", "cnn", "amc", "tbs", "fx", "bt", "tsn", "sn", "show", "star", "cw", "usa",
    )

    /** Markets the launcher keeps: the English-speaking countries. */
    private val ENGLISH_SCOPES = setOf("us", "uk", "ca", "au", "nz", "ie", "english", "eng", "en")

    /** One key per market, so "USA:" and "US:" are treated as the same scope. */
    private fun canonicalScope(scope: String): String = when (scope) {
        "usa" -> "us"
        "gb", "england", "scotland", "wales", "sco", "wal" -> "uk"
        "canada", "can" -> "ca"
        "aus", "australia" -> "au"
        "nzl" -> "nz"
        "ireland", "eire", "ire" -> "ie"
        else -> scope
    }

    /** A leading country token, with or without brackets: "USA:", "|UK|", "[CA]". */
    private val WRAPPED_PREFIX = Regex("^[|\\[(]\\s*([A-Za-z]{2,12})\\s*[|\\])]")
    private val BARE_PREFIX = Regex("^([A-Za-z]{2,12})\\s*[:|\\-\u2013\u2014]\\s*")

    /** Quality tags, alone or inside brackets: "HD", "[FHD]", "(4K)", "24/7". */
    private val QUALITY_TAG = Regex(
        "(?i)\\b(?:fhd|uhd|hd|sd|4k|8k|2160p|1080p|1080i|720p|720i|576p|480p|hevc|h264|h265|x264|x265|hdr10|hdr|24/7)\\b"
    )
    private val BRACKET_TAG = Regex(
        "(?i)[\\[((]\\s*(?:fhd|uhd|hd|sd|4k|8k|2160p|1080p|1080i|720p|720i|576p|480p|hevc|h264|h265|x264|x265|hdr10|hdr|24/7)\\s*[\\]))]"
    )

    private val RANK_8K = Regex("(^|[^a-z0-9])(8k|4320p)([^a-z0-9]|$)")
    private val RANK_4K = Regex("(^|[^a-z0-9])(4k|uhd|2160p)([^a-z0-9]|$)")
    private val RANK_FHD = Regex("(^|[^a-z0-9])(fhd|1080p|1080i|1080)([^a-z0-9]|$)")
    private val RANK_HD = Regex("(^|[^a-z0-9])(hd|720p|720i|720)([^a-z0-9]|$)")
    private val RANK_SD = Regex("(^|[^a-z0-9])(sd|576p|480p)([^a-z0-9]|$)")

    /** Provider tags in front of the real name: "VIP OLYMPICS", "VOD ESPN".
     *  They are written in capitals; a title-case word such as "Test Cricket"
     *  or "WWE Raw" is part of the name, not a tag. */
    private val PROVIDER_TAG = Regex("(?i)\\b(?:vip|vod|backup|bk)\\b|(?-i)\\b(?:RAW|TEST)\\b")

    /** Backup/relay markers: "[BK]", "[BK1]", "[KM]", "(BACKUP)". The copy merges as a variant. */
    private val BACKUP_TAG = Regex("(?i)[\\[(]\\s*(?:bk\\d*|km\\d*|backup\\s*\\d*|alt\\s*\\d*|b\\d)\\s*[\\])]")

    /** Hoisted: building a regex per channel cost seconds on a 4,000-channel list. */
    private val SPACES = Regex("\\s+")
    private val NON_ALNUM = Regex("[^a-z0-9]+")

    /** Display name without prefixes, quality tags or leftover separators. */
    fun clean(raw: String): String {
        var name = raw.replace('\u00A0', ' ').trim()
        prefix(name)?.let { name = name.substring(it.range.last + 1).trim() }
        name = BACKUP_TAG.replace(name, " ")
        name = BRACKET_TAG.replace(name, " ")
        name = QUALITY_TAG.replace(name, " ")
        // A provider tag is never part of a channel name: "VIP OLYMPICS" is Olympics.
        val withoutTag = PROVIDER_TAG.replace(name, " ")
        if (withoutTag.any { it.isLetter() }) name = withoutTag
        name = name.replace(SPACES, " ")
            .trim(' ', '-', '\u2013', '\u2014', '|', ':', '_', ',')
        return name.ifBlank { raw.trim() }
    }

    /** 8K beats 4K, which beats FHD, HD, SD. Unknown quality is 1. */
    fun qualityRank(raw: String): Int {
        val name = raw.lowercase()
        return when {
            RANK_8K.containsMatchIn(name) -> 7
            RANK_4K.containsMatchIn(name) -> 6
            RANK_FHD.containsMatchIn(name) -> 5
            RANK_HD.containsMatchIn(name) -> 4
            RANK_SD.containsMatchIn(name) -> 3
            else -> 1
        }
    }

    /**
     * Clean every name, then group copies of the same channel.
     *
     * Country scope comes from the name prefix, or from the group when the
     * name has none, so "USA: ESPN" and "UK: ESPN" stay separate entries.
     * The order of first appearance is kept. The best copy becomes the primary
     * and its neighbours move to [Channel.variants].
     */
    fun tidy(channels: List<Channel>): List<Channel> {
        val kept = LinkedHashMap<String, Channel>()
        for (channel in channels) {
            val raw = channel.name
            val scope = market(channel)?.let(::canonicalScope) ?: ""
            val cleaned = channel.copy(
                name = clean(raw),
                quality = qualityRank(raw),
                market = scope.ifBlank { null },
            )
            val key = scope + "|" + searchKey(cleaned.name)
            val prior = kept[key]
            if (prior == null) {
                kept[key] = cleaned
                continue
            }
            val best = if (cleaned.quality > prior.quality) cleaned else prior
            val other = if (best === cleaned) prior else cleaned
            // Catch-up lives on whichever copy the panel archives; keep the longest.
            val archive = if (other.archiveDays > best.archiveDays) other else best
            val primaryEpg = best.epgId ?: other.epgId
            val mergedAliases = buildList {
                addAll(best.epgAliases)
                other.epgId?.takeIf { it != primaryEpg }?.let { add(it) }
                addAll(other.epgAliases)
            }.distinct()
            val flatVariants = (best.variants + other.copy(variants = emptyList()) + other.variants)
                .map { it.copy(variants = emptyList()) }
                .distinctBy { it.id }
                .filter { it.id != best.id }
                .sortedByDescending { it.quality }
            kept[key] = best.copy(
                logo = best.logo ?: other.logo,
                epgId = primaryEpg,
                epgAliases = mergedAliases,
                variants = flatVariants,
                archiveDays = archive.archiveDays,
                catchupTemplate = archive.catchupTemplate,
                catchupCorrectionSec = archive.catchupCorrectionSec,
                catchupZone = archive.catchupZone,
            )
        }
        return kept.values.toList()
    }

    // ------------------------------------------------------------ real channels

    /** Decorative glyphs panels use for category header rows. */
    private val HEADER_GLYPHS = Regex("[\u2726\u25CF\u2605\u2606\u25C6\u25C7\u25A0\u25A1\u25B6\u25BA\u25C4\u25C0\u25BC\u25B2\u2022\u2B50\u2756\u272A\u272F\u2730\u26BD\uD83D\uDD34\uD83D\uDD35\u26AB\u26AA]")
    private val RULE_LINE = Regex("^[\\s#=*~_.|\\-\u2013\u2014+]{3,}|[#=*~_\\-\u2013\u2014]{3,}\\s*$")

    /** A feed slot with nothing on it. */
    private val EMPTY_SLOT = Regex(
        "(?i)\\b(?:event only|events only|no event|no events|off ?air|offline|coming soon|" +
            "not live|placeholder|no stream|no signal|dead link|test stream|reserved)\\b"
    )

    /** A language tag in brackets: "(FR)", "[LATIN]", "(Spanish)". */
    private val LANGUAGE_TAG = Regex(
        "(?iu)[\\[(]\\s*(?:fr|fra|french|es|esp|spa|spanish|espanol|espa\u00F1ol|latin|latino|pt|por|" +
            "portuguese|br|gr|greek|ar|arabic|it|ita|italian|de|ger|german|hindi|urdu|punjabi|" +
            "tamil|telugu|bengali|tr|turk|turkish|pl|polish|ru|russian|nl|dutch|ko|korean|" +
            "zh|chinese|vi|vietnamese|tl|tagalog|fil|ro|hu|cz|sk|hr|sr|bg|he|fa|farsi|persian)\\s*[\\])]"
    )

    /** A language word anywhere in the name: "US| LATIN CANAL 5", "MLS (Spanish)". */
    private val LANGUAGE_WORD = Regex(
        "(?iu)\\b(?:latin|latino|latina|espanol|espa\u00F1ol|spanish|en espa\u00F1ol|en espanol|francais|fran\u00E7ais|" +
            "deportes|noticias|portugu[e\u00EA]s|hindi|urdu|punjabi|tamil|arabic|arabe)\\b"
    )

    /** Whole groups that are another language, even under a US/UK/CA tag. */
    private val FOREIGN_GROUP = Regex(
        "(?iu)\\b(?:others|other countries|francais|fran\u00E7ais|french|latino|latin|latam|vix\\+?|univision|telemundo|" +
            "espanol|espa\u00F1ol|spanish|india|indian|pakistan|desi|arabic|portugu[e\u00EA]s|brasil|brazil)\\b"
    )

    private val LEADING_CODE = Regex("^[\\[(]\\s*([A-Za-z]{2,3})\\s*[\\])]")

    private val ISO_EVENT_DATE = Regex("(\\d{4})-(\\d{2})-(\\d{2})[ T](\\d{2}):(\\d{2})")
    private val MONTH_DAY = Regex(
        "(?i)\\b(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?\\b"
    )
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    /** An event listing stays this long after its start before it counts as over. */
    private const val EVENT_GRACE_MS = 6 * 3_600_000L

    /**
     * Drop rows that are not channels a person would pick: category header
     * rows, rule lines, empty event slots, event slots whose game is over,
     * and feeds in another language that sit inside an English group.
     */
    fun realChannels(channels: List<Channel>, now: Long = System.currentTimeMillis()): List<Channel> =
        channels.filter { isRealChannel(it, now) }

    fun isRealChannel(channel: Channel, now: Long = System.currentTimeMillis()): Boolean {
        val name = channel.name.trim()
        if (name.isEmpty()) return false
        if (HEADER_GLYPHS.containsMatchIn(name)) return false
        if (RULE_LINE.containsMatchIn(name)) return false
        if (name.count { it.isLetterOrDigit() } < 2) return false
        if (EMPTY_SLOT.containsMatchIn(name)) return false
        if (LANGUAGE_TAG.containsMatchIn(name) || LANGUAGE_WORD.containsMatchIn(name)) return false
        if (FOREIGN_GROUP.containsMatchIn(channel.group)) return false
        // "CA| (PH) GMA PINOY TV": drop only if the bracketed code is a known foreign market.
        LEADING_CODE.find(clean(name))?.let { m ->
            val code = canonicalScope(m.groupValues[1].lowercase())
            if (code in COUNTRIES && code !in ENGLISH_SCOPES) return false
        }
        if (isStaleEvent(name, now)) return false
        return true
    }

    /** True when the name lists an event date that has already passed. */
    fun isStaleEvent(name: String, now: Long): Boolean {
        // Only the bracketed part names an event; "CW 02 (KWGN)" has no date.
        val detail = name.substringAfter('[', "").ifEmpty { return false }
        val zone = java.util.TimeZone.getDefault()
        ISO_EVENT_DATE.find(detail)?.let { m ->
            val cal = java.util.Calendar.getInstance(zone).apply {
                clear()
                set(
                    m.groupValues[1].toInt(), m.groupValues[2].toInt() - 1, m.groupValues[3].toInt(),
                    m.groupValues[4].toInt(), m.groupValues[5].toInt(),
                )
            }
            return cal.timeInMillis + EVENT_GRACE_MS < now
        }
        MONTH_DAY.find(detail)?.let { m ->
            val month = MONTHS.indexOf(m.groupValues[1].lowercase().take(3))
            val day = m.groupValues[2].toInt()
            if (month < 0 || day !in 1..31) return false
            val cal = java.util.Calendar.getInstance(zone).apply { timeInMillis = now }
            val year = cal.get(java.util.Calendar.YEAR)
            // No year given. Listings run at most ~45 days ahead, so take the
            // latest reading inside that: a December list can name January,
            // but "May 8th" in December is last May.
            val horizon = now + 45L * 86_400_000L
            val end = (year + 1 downTo year - 1).map { y ->
                java.util.Calendar.getInstance(zone).apply {
                    clear()
                    set(y, month, day, 23, 59)
                }.timeInMillis
            }.firstOrNull { it <= horizon } ?: return false
            return end + EVENT_GRACE_MS < now
        }
        return false
    }

    /**
     * Keep English-market channels only.
     *
     * A worldwide panel (most channels carry a market tag) is filtered
     * strictly: an untagged channel stays only when its group is mostly
     * English, so untagged French or Latino channels no longer slip through.
     * A local list with few tags keeps every Latin-script channel, as before.
     */
    fun englishMarket(channels: List<Channel>): List<Channel> {
        if (channels.isEmpty()) return channels
        val scopes = channels.map { market(it)?.let(::canonicalScope) }
        val tagged = scopes.count { it != null }
        if (channels.size < WORLDWIDE_MIN || tagged < channels.size * WORLDWIDE_SHARE) {
            return channels.filter { isEnglishMarket(it) }
        }
        // Per group: how many tagged members are English, how many are not.
        val english = HashMap<String, Int>()
        val foreign = HashMap<String, Int>()
        channels.forEachIndexed { i, channel ->
            val scope = scopes[i] ?: return@forEachIndexed
            val key = channel.group.trim().lowercase()
            if (scope in ENGLISH_SCOPES) english.merge(key, 1, Int::plus)
            else foreign.merge(key, 1, Int::plus)
        }
        return channels.filterIndexed { i, channel ->
            val scope = scopes[i]
            if (scope != null) return@filterIndexed scope in ENGLISH_SCOPES
            if (isForeignScript(channel.name)) return@filterIndexed false
            val key = channel.group.trim().lowercase()
            val yes = english[key] ?: 0
            val no = foreign[key] ?: 0
            // A group with no tagged members: its own name decides. "EU | UKRAINE"
            // is foreign; a plain "Documentaries" is local and keeps its channels.
            if (yes == 0 && no == 0) {
                val named = groupMarket(channel.group)
                return@filterIndexed named == null || named in ENGLISH_SCOPES
            }
            yes > 0 && yes >= no
        }
    }

    /** Share of tagged channels above which a list is treated as worldwide. */
    private const val WORLDWIDE_SHARE = 0.3

    /** Smaller lists are hand-made or local; keep their untagged channels. */
    private const val WORLDWIDE_MIN = 300

    fun isEnglishMarket(channel: Channel): Boolean {
        val scope = market(channel)
        if (scope != null) return canonicalScope(scope) in ENGLISH_SCOPES
        return !isForeignScript(channel.name)
    }

    private fun isForeignScript(name: String): Boolean {
        val letters = name.filter { it.isLetter() }
        return letters.isNotEmpty() && letters.none { it.code <= 0x024F }
    }

    /** Uppercase English market codes are safe anywhere: "Sky Sports UK HD". */
    private val ENGLISH_CODE = Regex("\\b(?:USA|AUS|NZL|CAN|IRE|ENG|SCO|WAL|US|UK|GB|AU|NZ|CA|IE)\\b")

    /** A market tag in brackets: "[DE]", "(FR)". Quality tags never match. */
    private val BRACKET_CODE = Regex("[\\[((]\\s*([A-Za-z]{2,12})\\s*[\\]))]")

    /** A market code at the end of the name: "Canal+ FR". */
    private val TRAILING_CODE = Regex("\\s([A-Z]{2,3})$")

    /**
     * Market from any evidence: a name or group prefix, a bare group header,
     * the tvg-id tail, a bracket tag, or a market code in the name.
     */
    private fun market(channel: Channel): String? {
        prefixCode(channel.name)?.let { return it }
        prefixCode(channel.group)?.let { return it }
        val group = channel.group.trim().lowercase()
        if (group in COUNTRIES) return group
        val groupHead = group.substringBefore(' ')
        if (groupHead in COUNTRIES && groupHead !in AMBIGUOUS_CODES) return groupHead
        // Groups like "EUROPE | UK GENERAL" or "ASIA | AUSTRALIA": detect an English market past a continent prefix.
        if ('|' in channel.group) {
            for (part in channel.group.split('|')) {
                val word = part.trim().substringBefore(' ').lowercase()
                if (word in COUNTRIES && canonicalScope(word) in ENGLISH_SCOPES) return word
            }
        }
        channel.epgId?.let { idMarket(it)?.let { found -> return found } }
        ENGLISH_CODE.find(channel.name)?.let { return it.value.lowercase() }
        BRACKET_CODE.findAll(channel.name).firstNotNullOfOrNull { match ->
            val code = match.groupValues[1].lowercase()
            code.takeIf { it in COUNTRIES && it !in AMBIGUOUS_CODES }
        }?.let { return it }
        return TRAILING_CODE.find(channel.name)?.groupValues?.get(1)?.lowercase()
            ?.takeIf { it in COUNTRIES }
    }

    /** A market named by the group itself, e.g. "EU | UKRAINE" or "AM | USA SPORTS". */
    private fun groupMarket(group: String): String? {
        val text = group.trim().lowercase()
        if (text in COUNTRIES) return canonicalScope(text)
        for (part in text.split('|', ':', '-')) {
            val word = part.trim().substringBefore(' ')
            if (word in COUNTRIES) return canonicalScope(word)
        }
        return null
    }

    /** A guide id often ends in the market: "bbc1.uk", "tsn1.ca", "espn.us". */
    private fun idMarket(id: String): String? {
        val clean = id.trim().lowercase()
        val tail = clean.substringAfterLast('.')
        if (tail in COUNTRIES) return tail
        return clean.takeIf { it in COUNTRIES }
    }

    /** True when some signal places the channel in a country. */
    fun hasMarket(channel: Channel): Boolean = channel.market != null || market(channel) != null

    /** Canonical market (us, uk, ca, au, nz, ie, ...) or null. */
    fun marketOf(channel: Channel): String? = channel.market ?: market(channel)?.let(::canonicalScope)

    private val PANEL_CODE_PAIR = Regex("^\\|?([A-Z]{2,4})-([A-Z]{2,3})\\|")
    private val PANEL_CODE = Regex("^\\|?([A-Z]{2,4})(?:-[A-Z0-9]{1,10})?\\|")

    private fun prefixCode(text: String): String? {
        val trimmed = text.trimStart()
        val wrapped = WRAPPED_PREFIX.find(trimmed)
        if (wrapped != null && wrapped.groupValues[1].lowercase() in COUNTRIES) {
            return wrapped.groupValues[1].lowercase()
        }
        val bare = BARE_PREFIX.find(trimmed)
        if (bare != null && bare.groupValues[1].lowercase() in COUNTRIES) {
            return bare.groupValues[1].lowercase()
        }
        PANEL_CODE_PAIR.find(trimmed)?.let { m ->
            val first = m.groupValues[1].lowercase()
            val second = m.groupValues[2].lowercase()
            if (first in COUNTRIES) return first
            if (second in COUNTRIES) return second
        }
        PANEL_CODE.find(trimmed)?.let { m ->
            val code = m.groupValues[1].lowercase()
            // Only a known market counts: "CTV|" or "RTE|" is a network, not a country.
            if (code in COUNTRIES) return code
        }
        return null
    }

    private fun prefix(text: String): MatchResult? {
        val trimmed = text.trimStart()
        val wrapped = WRAPPED_PREFIX.find(trimmed)
        if (wrapped != null && wrapped.groupValues[1].lowercase() in COUNTRIES) return wrapped
        val bare = BARE_PREFIX.find(trimmed)
        if (bare != null && bare.groupValues[1].lowercase() in COUNTRIES) return bare
        // Panels tag every market as "XX|" or "XXX|". Skip non-market tags like "VIP|" or "EU|".
        PANEL_CODE_PAIR.find(trimmed)?.let { m ->
            val first = m.groupValues[1].lowercase()
            val second = m.groupValues[2].lowercase()
            if (first in COUNTRIES || second !in NON_MARKET_PREFIXES) return m
        }
        PANEL_CODE.find(trimmed)?.let { m ->
            if (m.groupValues[1].lowercase() !in NON_MARKET_PREFIXES) return m
        }
        return null
    }

    private fun searchKey(name: String): String =
        name.lowercase()
            .replace("+", " plus ")
            .replace('&', ' ')
            .replace(NON_ALNUM, " ")
            .trim()
}
