package com.aussie.tv.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Date
import java.util.Locale
import kotlin.coroutines.coroutineContext

/**
 * Guide data comes from two places:
 *  - Xtream panels: one short-EPG request per channel (now and next programmes).
 *  - XMLTV files advertised by the playlist or configured in settings.
 *
 * XMLTV is streamed into [EpgDatabase] as it arrives, never held in memory.
 * The channel catalogue is small, so it stays in a list for [EpgMatch]. After
 * matching, one indexed query returns the seven days the guide can show.
 */
object EpgRepository {

    /** Past programmes kept: enough for a 3-day catch-up archive. */
    private const val WINDOW_BEFORE_MIN = 3 * 24 * 60L
    private const val WINDOW_AFTER_DAYS = 7L
    /** Per-channel short-EPG requests are capped; XMLTV rows are not. */
    private const val MAX_XTREAM_TARGETS = 40
    private const val MAX_PROGRAMMES_PER_SOURCE = 400_000
    private const val MAX_SOURCES = 4
    private const val XMLTV_READ_TIMEOUT_MS = 45_000
    /** Whole-download cap. Refreshes run behind the cached guide, so this can be generous. */
    private const val XMLTV_DEADLINE_MS = 10 * 60_000L

    /** A stored guide younger than this is used without a download. */
    const val REFRESH_INTERVAL_MS = 3 * 60 * 60_000L

    /** Wait after the 1st, 2nd, 3rd, 4th+ failed refresh of a source. */
    private val RETRY_BACKOFF_MIN = longArrayOf(15, 30, 60, 120)

    /**
     * Build the guide.
     *
     * [network] false reads only what is stored, and returns null when there is
     * nothing stored to show (no XMLTV sources, or none fetched yet). With
     * [network] true, each XMLTV source is downloaded when it is older than
     * [REFRESH_INTERVAL_MS], the playlist changed, or [force] is set. A failed
     * source waits 15, 30, 60, then 120 minutes before it is tried again.
     */
    suspend fun load(
        context: Context,
        prefs: Prefs,
        iptv: IptvData,
        channels: List<Channel>,
        network: Boolean = true,
        force: Boolean = false,
    ): EpgLoadResult? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val from = now - WINDOW_BEFORE_MIN * 60_000L
        val until = now + WINDOW_AFTER_DAYS * 86_400_000L
        val db = EpgDatabase.get(context)
        val stored = db.sources()
        val markets = channelMarkets(channels)

        // A free guide already downloaded for a market the playlist still has
        // stays, even when its channels now have rows. Choosing by the gaps
        // alone would drop a guide the moment it worked, and its rows with it.
        val kept = FREE_GUIDES.filter { EpgDatabase.sourceKey(it.url) in stored && it.market in markets }
        var urls = (ownSources(prefs, iptv) + kept).distinctBy { it.url }
        // No guide of its own: every channel is a gap, so the markets decide.
        if (urls.isEmpty()) urls = freeGuidesFor(gapCounts(channels, emptyMap(), emptySet()), hasCallsigns(channels))

        if (urls.isEmpty()) {
            if (!network) return@withContext null
            val guides = sportsFirst(channels).take(24).map { ChannelGuide(it, emptyList()) }
            return@withContext EpgLoadResult(
                guides = guides,
                matches = emptyList(),
                sources = emptyList(),
                health = guideHealth(channels, guides, emptyList(), db.bytes(), 0, false),
            )
        }

        if (network) db.keepOnly(urls.map { EpgDatabase.sourceKey(it.url) })
        if (!network && stored.values.none { it.programmes > 0 }) return@withContext null

        // A guide is fetched for the markets whose channels still have no
        // programmes, not for every market the playlist has channels in.
        val overrides = SettingsStore.parseEpgOverrides(prefs.epgOverrides)
        val signature = playlistSignature(channels)
        if (network) refresh(db, urls, channels, signature, now, force, from, until)
        var matched = matchAll(db, urls, channels, overrides)
        if (network) {
            val extra = freeGuidesFor(gapCounts(channels, matched.matches, matched.filled), hasCallsigns(channels))
                .filter { free -> urls.none { it.url == free.url } }
            if (extra.isNotEmpty()) {
                urls = urls + extra
                db.keepOnly(urls.map { EpgDatabase.sourceKey(it.url) })
                refresh(db, extra, channels, signature, now, force, from, until)
                matched = matchAll(db, urls, channels, overrides)
            }
        }
        val labels = urls.map { it.label }
        val resolved = channels.map { channel ->
            val match = matched.matches[channel.id]
            if (match != null && !match.epgId.isNullOrBlank()) channel.copy(epgId = match.epgId)
            else channel
        }

        // The guide prints the channel's real name; the panel often adds its own
        // tags ("VIP OLYMPICS"). A sure match takes the guide name as the title.
        val titles = matched.matches.values.mapNotNull { match ->
            val name = match.epgName?.let { ChannelHygiene.clean(it) }.orEmpty()
            val isId = name.equals(match.epgId.orEmpty(), ignoreCase = true) || looksLikeId(name)
            if (!match.autoApply || name.count { it.isLetter() } < 2 || name.length > 40 || isId) null
            else match.channelId to name
        }.toMap()

        // Every channel, not a first page: the guide grid joins the playlist
        // to the guide, so a channel with a schedule must keep it wherever it
        // sits in the list.
        val targets = sportsFirst(resolved)
        val epgIds = targets.mapNotNull { it.epgId }.distinct()
        val window = db.window(epgIds, from, until, MAX_LOADED_PROGRAMMES)
        val rows = window.rows
        var guides = targets.map { channel ->
            ChannelGuide(channel.titled(titles[channel.id]), rows[channel.epgId].orEmpty())
        }
        // Xtream XMLTV is primary, but some panels expose broken/empty xmltv.php
        // while per-channel short EPG still works. Fill only empty rows.
        if (network && IptvRepository.isXtream(prefs)) {
            val need = guides.filter { it.programs.isEmpty() && it.channel.id.startsWith("x:") }
                .take(MAX_XTREAM_TARGETS)
                .map { it.channel }
            if (need.isNotEmpty()) {
                val fallback = loadXtream(prefs, need).associateBy { it.channel.id }
                if (fallback.isNotEmpty()) {
                    guides = guides.map { guide -> fallback[guide.channel.id]?.takeIf { it.programs.isNotEmpty() } ?: guide }
                }
            }
        }
        EpgLoadResult(
            guides = guides,
            matches = matched.matches.values.toList(),
            sources = labels,
            icons = db.icons(epgIds),
            titles = titles,
            health = guideHealth(
                channels = channels,
                guides = guides,
                sources = labels,
                bytes = db.bytes(),
                loaded = maxOf(rows.values.sumOf { it.size }, guides.sumOf { it.programs.size }),
                dropped = window.truncated,
            ),
        )
    }

    /** True when a source should be downloaded now. */
    private fun due(row: EpgDatabase.Source?, signature: String, now: Long, refreshMs: Long): Boolean {
        if (row == null) return true
        if (row.failures > 0) {
            val wait = RETRY_BACKOFF_MIN[minOf(row.failures, RETRY_BACKOFF_MIN.size) - 1] * 60_000L
            if (now - row.lastAttempt < wait) return false
            return true
        }
        if (row.fetchedAt == 0L) return true
        if (row.signature != signature) return true
        return now - row.fetchedAt >= refreshMs
    }

    /**
     * Stored rows are filtered to the playlist's channels, so a changed
     * playlist must refetch. Uses stable channel IDs (never mutable display
     * names that applyGuide() rewrites after the first load).
     */
    private fun playlistSignature(channels: List<Channel>): String {
        var hash = 1125899906842597L
        for (channel in channels) {
            hash = 31 * hash + channel.id.hashCode()
            hash = 31 * hash + (channel.epgId?.hashCode() ?: 0)
        }
        return "${channels.size}:${java.lang.Long.toHexString(hash)}"
    }

    /**
     * Guide channel ids worth storing: direct/market matches plus cross-market
     * exact-name and callsign candidates so [preferFilled] can rescue channels
     * whose panel id has no schedule or was filed under another market.
     */
    private fun channelFilter(
        channels: List<Channel>,
        catalogue: List<EpgMatch.Entry>,
        marketOf: (EpgMatch.Entry) -> String?,
    ): ((String) -> Boolean)? {
        if (catalogue.isEmpty() || channels.isEmpty()) return null
        val matched = preciseMatch(channels, catalogue, marketOf).values
            .mapNotNullTo(HashSet()) { it.epgId }
        val wantedKeys = HashSet<String>(channels.size)
        val wantedSigns = HashSet<String>()
        val catalogSigns = catalogue.mapNotNullTo(HashSet()) { EpgExact.callsignOf(it) }
        for (ch in channels) {
            if (isEventSlot(ch)) continue
            EpgExact.key(ch.name).takeIf { it.isNotEmpty() }?.let(wantedKeys::add)
            ch.epgAliases.forEach { EpgExact.key(it).takeIf { k -> k.isNotEmpty() }?.let(wantedKeys::add) }
            EpgExact.callsign(ch.name, catalogSigns)?.let(wantedSigns::add)
        }
        for (entry in catalogue) {
            if (entry.id in matched) continue
            val sign = EpgExact.callsignOf(entry)
            if (sign != null && sign in wantedSigns) {
                matched.add(entry.id)
                continue
            }
            val namesMatch = (entry.names.map { EpgExact.key(it) } + EpgExact.key(entry.id.replace('.', ' ')) + EpgExact.idKey(entry.id))
                .any { it.isNotEmpty() && it in wantedKeys }
            if (namesMatch) matched.add(entry.id)
        }
        return { id -> id in matched }
    }

    /**
     * `talk.uk`, `espn2.us`: a guide name that is really the channel's id. A
     * panel guide that publishes no `<display-name>` leaves the id as its only
     * name, and a live channel must keep its own name rather than take it.
     */
    internal fun looksLikeId(name: String): Boolean {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return false
        val tail = name.substring(dot + 1)
        if (tail.length !in 2..3 || !tail.all { it.isLetter() }) return false
        return name.substring(0, dot).none { it == ' ' }
    }

    /** "ESPN+ 176 [Football: ... (2026-12-09 12:00)]": a slot whose name is the event. */
    private fun isEventSlot(channel: Channel): Boolean =
        channel.name.contains('[') && channel.name.contains(']')

    /** Exact matching only; see [EpgExact]. A wrong guide is worse than none. */
    internal fun preciseMatch(
        channels: List<Channel>,
        catalogue: List<EpgMatch.Entry>,
        marketOf: (EpgMatch.Entry) -> String?,
    ): Map<String, EpgMatch.Result> = EpgExact.match(channels, catalogue, marketOf)

    /**
     * Move a channel to a guide channel that actually has programmes.
     *
     * A panel can list a guide id and publish no schedule for it, and a
     * playlist channel can match nothing at all. When one guide channel in the
     * load has the same normalised name and programmes behind it, that one is
     * used. Only one candidate is accepted: a name two guide channels share
     * picks neither, as everywhere else in the matcher. Event slots are left
     * alone; they only ever match by their own id.
     */
    internal fun preferFilled(
        channels: List<Channel>,
        matches: Map<String, EpgMatch.Result>,
        catalogue: List<EpgMatch.Entry>,
        filled: Set<String>,
    ): Map<String, EpgMatch.Result> {
        if (filled.isEmpty()) return matches
        // Name key -> the one filled guide channel that carries it.
        val byKey = HashMap<String, EpgMatch.Entry?>()
        for (entry in catalogue.sortedBy { it.rank }) {
            if (!filled.contains(entry.id)) continue
            val keys = (entry.names.map { EpgExact.key(it) } + EpgExact.key(entry.id.replace('.', ' ')) + EpgExact.idKey(entry.id))
                .filter { it.isNotEmpty() }
                .distinct()
            for (key in keys) {
                val prior = byKey[key]
                when {
                    !byKey.containsKey(key) -> byKey[key] = entry
                    prior == null -> Unit
                    prior.id.equals(entry.id, ignoreCase = true) -> Unit
                    else -> byKey[key] = null
                }
            }
        }
        // Callsign -> the one filled guide channel that carries it. A local
        // affiliate is known by its callsign ("CBS 05 (KFSM)"), and the
        // panel's id for it often points at a guide row with no schedule.
        val byCallsign = HashMap<String, EpgMatch.Entry?>()
        for (entry in catalogue.sortedBy { it.rank }) {
            if (!filled.contains(entry.id)) continue
            val sign = EpgExact.callsignOf(entry) ?: continue
            val prior = byCallsign[sign]
            when {
                !byCallsign.containsKey(sign) -> byCallsign[sign] = entry
                prior == null -> Unit
                prior.id.equals(entry.id, ignoreCase = true) -> Unit
                // Two rows of one guide with the same callsign: not a local.
                prior.source == entry.source -> byCallsign[sign] = null
                else -> Unit
            }
        }
        if (byKey.isEmpty() && byCallsign.isEmpty()) return matches
        val out = HashMap(matches)
        var changed = false
        for (channel in channels) {
            if (isEventSlot(channel)) continue
            val current = matches[channel.id]
            if (current != null && !current.epgId.isNullOrBlank() && filled.contains(current.epgId)) continue
            val key = EpgExact.key(channel.name)
            val byName = if (key.isEmpty()) null else byKey[key]
            val hit = byName ?: EpgExact.callsign(channel.name, byCallsign.keys)?.let(byCallsign::get) ?: continue
            out[channel.id] = EpgMatch.Result(
                channelId = channel.id,
                channelName = channel.name,
                epgId = hit.id,
                epgName = hit.primaryName,
                source = hit.source,
                score = 98,
                type = if (byName != null) "exact" else "callsign",
            )
            changed = true
        }
        return if (changed) out else matches
    }



    /**
     * The guide only covers a limited number of channels, so sports channels
     * take the slots first. Playlist order is kept inside each part. Without
     * this, the Sports tab sees no fixtures on a large playlist because the
     * sports channels sit far down the list.
     */
    private fun sportsFirst(channels: List<Channel>): List<Channel> {
        val (sports, rest) = channels.partition { SportsEngine.isSportsChannel(it) }
        return if (sports.isEmpty()) channels else sports + rest
    }

    // ------------------------------------------------------------ XMLTV

    /**
     * One XMLTV source. [market] is null for the panel's own or user-typed
     * guides. [callsignsOnly] keeps only US local affiliates: their guide ids
     * are callsigns, and the rest of that file is not needed.
     */
    private data class Source(
        val label: String,
        val url: String,
        val market: String? = null,
        val refreshMs: Long = REFRESH_INTERVAL_MS,
        val callsignsOnly: Boolean = false,
    )

    private const val FREE_REFRESH_MS = 12 * 60 * 60_000L

    /**
     * Programmes held in memory for the screens. The guide rows are read once
     * and kept, so a guide for several countries could otherwise grow past
     * what a TV box should hold. Sports channels come first ([sportsFirst]).
     */
    internal const val MAX_LOADED_PROGRAMMES = 150_000

    /**
     * Coverage of one load, for the Settings line: the channels that got
     * listings, the rest per market, and whether the ceiling left rows out.
     * An event slot has no schedule to find, so it is never a gap.
     */
    internal fun guideHealth(
        channels: List<Channel>,
        guides: List<ChannelGuide>,
        sources: List<String>,
        bytes: Long,
        loaded: Int,
        dropped: Boolean,
    ): GuideHealth {
        val filled = guides.asSequence().filter { it.programs.isNotEmpty() }
            .mapTo(HashSet()) { it.channel.id }
        val gaps = HashMap<String, Int>()
        for (channel in channels) {
            if (channel.id in filled || isEventSlot(channel)) continue
            val market = ChannelHygiene.marketOf(channel) ?: continue
            gaps[market] = (gaps[market] ?: 0) + 1
        }
        return GuideHealth(
            sources = sources,
            filled = filled.size,
            channels = channels.size,
            gaps = gaps,
            bytes = bytes,
            loaded = loaded,
            dropped = dropped,
        )
    }

    /**
     * Free guides with stable ids, checked Dec 2026. They only fill gaps: the
     * panel's own guide ranks first and wins every tie.
     *  - epgshare01: daily rebuilt per country.
     *  - i.mjh.nz (Matt Huisman): Freeview AU and NZ, 7 days.
     */
    private val FREE_GUIDES = listOf(
        Source("free-uk", "https://epgshare01.online/epgshare01/epg_ripper_UK1.xml.gz", "uk", FREE_REFRESH_MS),
        Source("free-ie", "https://epgshare01.online/epgshare01/epg_ripper_IE1.xml.gz", "ie", FREE_REFRESH_MS),
        Source("free-us", "https://epgshare01.online/epgshare01/epg_ripper_US2.xml.gz", "us", FREE_REFRESH_MS),
        Source("free-ca", "https://epgshare01.online/epgshare01/epg_ripper_CA2.xml.gz", "ca", FREE_REFRESH_MS),
        Source("free-au-fta", "https://i.mjh.nz/au/all/epg.xml.gz", "au", FREE_REFRESH_MS),
        Source("free-au", "https://epgshare01.online/epgshare01/epg_ripper_AU1.xml.gz", "au", FREE_REFRESH_MS),
        Source("free-nz-fta", "https://i.mjh.nz/nz/epg.xml.gz", "nz", FREE_REFRESH_MS),
        Source("free-nz", "https://epgshare01.online/epgshare01/epg_ripper_NZ1.xml.gz", "nz", FREE_REFRESH_MS),
        // US local affiliates. The file is ~55 MB and mostly networks; only the
        // callsign channels are stored, so it fills the local channel gaps
        // without the size it used to cost.
        Source(
            "free-us-locals",
            "https://epgshare01.online/epgshare01/epg_ripper_US_LOCALS1.xml.gz",
            "us",
            // A 58 MB download is not needed twice a day: local affiliates
            // change their ids rarely.
            2 * FREE_REFRESH_MS,
            callsignsOnly = true,
        ),
    )

    /** Markets the playlist has channels in: a stored guide for one stays. */
    private fun channelMarkets(channels: List<Channel>): Set<String> =
        channels.mapNotNullTo(HashSet()) { ChannelHygiene.marketOf(it) }

    /**
     * Free guides for the markets whose channels have no programmes. One empty
     * channel is enough: a small market (AU, IE) would otherwise never get a
     * file, and a file already fetched is kept while the market stays.
     */
    private fun freeGuidesFor(gaps: Map<String, Int>, callsigns: Boolean): List<Source> =
        FREE_GUIDES.filter { (gaps[it.market] ?: 0) > 0 && (!it.callsignsOnly || callsigns) }

    /** True when a channel is named after a US callsign, so the locals guide is worth its size. */
    private fun hasCallsigns(channels: List<Channel>): Boolean =
        channels.any { EpgExact.callsign(it.name) != null }

    /** Channels without programmes, counted per market. */
    private fun gapCounts(
        channels: List<Channel>,
        matches: Map<String, EpgMatch.Result>,
        filled: Set<String>,
    ): Map<String, Int> {
        val out = HashMap<String, Int>()
        for (channel in channels) {
            if (isEventSlot(channel)) continue
            val id = matches[channel.id]?.epgId ?: channel.epgId
            if (!id.isNullOrBlank() && id in filled) continue
            val market = ChannelHygiene.marketOf(channel) ?: continue
            out[market] = (out[market] ?: 0) + 1
        }
        return out
    }

    /** Download every source that is due, one at a time. */
    private suspend fun refresh(
        db: EpgDatabase,
        sources: List<Source>,
        channels: List<Channel>,
        signature: String,
        now: Long,
        force: Boolean,
        from: Long,
        until: Long,
    ) {
        val stored = db.sources()
        for (source in sources) {
            coroutineContext.ensureActive()
            val row = stored[EpgDatabase.sourceKey(source.url)]
            if (!force && !due(row, signature, now, source.refreshMs)) continue
            val filterFor = { entries: List<EpgMatch.Entry> ->
                channelFilter(channels, entries) { source.market }
            }
            val ok = attempt {
                parseXmltv(
                    db, source.url, source.label, signature, filterFor,
                    row?.programmes ?: 0, from, until, source.callsignsOnly,
                )
            }.getOrDefault(false)
            if (!ok) runCatching { db.markFailed(EpgDatabase.sourceKey(source.url), source.label, System.currentTimeMillis()) }
        }
    }

    /** Every channel's match, and the guide ids that carry programmes. */
    /**
     * Whether a fresh download replaces the stored guide and stamps freshness.
     * A complete document replaces any previous copy, except one carrying no
     * programmes: an empty document never wipes a populated guide, but it does
     * stamp freshness over an empty one, or the source is re-downloaded on
     * every refresh cycle. A cut-short download (B2) commits only into an
     * empty guide — a partial parse that beats `previous` on row count is
     * still a half guide, and committing it resets freshness so it is not
     * retried for three hours.
     */
    internal fun epgCommit(programmes: Int, complete: Boolean, previous: Int): Boolean =
        complete && (programmes > 0 || previous == 0) || programmes > 0 && previous == 0

    private class Matched(
        val matches: Map<String, EpgMatch.Result>,
        val filled: Set<String>,
    )

    /** Search stored XMLTV channels for the manual relink picker. */
    suspend fun searchChannels(
        context: Context,
        query: String,
        limit: Int = 40,
    ): List<EpgDatabase.ChannelOption> = withContext(Dispatchers.IO) {
        EpgDatabase.get(context).searchChannels(query, limit)
    }

    /** Match every playlist channel against every loaded guide. */
    private fun matchAll(
        db: EpgDatabase,
        urls: List<Source>,
        channels: List<Channel>,
        overrides: Map<String, String> = emptyMap(),
    ): Matched {
        val marketByLabel = urls.associate { it.label to it.market }
        val catalogue = db.catalogue(urls.map { it.label to EpgDatabase.sourceKey(it.url) })
        val filled = db.filledIds(catalogue.map { it.id })
        if (overrides.isEmpty()) {
            val first = preciseMatch(channels, catalogue) { marketByLabel[it.source] }
            return Matched(preferFilled(channels, first, catalogue, filled), filled)
        }
        val byId = catalogue.associateBy { it.id }
        val manual = LinkedHashMap<String, EpgMatch.Result>()
        val autoChannels = ArrayList<Channel>(channels.size)
        for (channel in channels) {
            val forced = overrides[channel.id]
            if (forced.isNullOrBlank()) {
                autoChannels.add(channel)
            } else {
                val entry = byId[forced]
                manual[channel.id] = EpgMatch.Result(
                    channelId = channel.id,
                    channelName = channel.name,
                    epgId = forced,
                    epgName = entry?.names?.firstOrNull(),
                    source = entry?.source,
                    score = 100,
                    type = "manual",
                )
            }
        }
        val first = preciseMatch(autoChannels, catalogue) { marketByLabel[it.source] }
        val auto = preferFilled(autoChannels, first, catalogue, filled)
        return Matched(auto + manual, filled)
    }

    /** The playlist's own guides; free guides are added by market. */
    private fun ownSources(prefs: Prefs, iptv: IptvData): List<Source> {
        val playlistUrls = iptv.epgUrl.orEmpty()
            .split(',', ' ', '\n')
            .map { it.trim() }
            .filter { it.isNotBlank() }
        val extra = prefs.epgUrls
            .split(Regex("[,\\n]"))
            .map { it.trim() }
            .filter { it.isNotBlank() }

        // An Xtream account publishes its whole guide at xmltv.php. It uses the
        // same channel ids as the panel, so it beats per-channel short EPG.
        val sources = ArrayList<Source>()
        if (IptvRepository.isXtream(prefs)) sources.add(Source("xtream", xtreamXmltvUrl(prefs)))
        playlistUrls.forEachIndexed { index, url ->
            sources.add(Source(if (index == 0) "playlist" else "playlist-${index + 1}", url))
        }
        extra.forEachIndexed { index, url -> sources.add(Source("epg-${index + 1}", url)) }
        return sources.distinctBy { it.url }.take(MAX_SOURCES)
    }

    private fun xtreamXmltvUrl(prefs: Prefs): String {
        val base = IptvRepository.normalizeHost(prefs.xtreamHost)
        val auth = "username=" + URLEncoder.encode(prefs.xtreamUser, "UTF-8") +
            "&password=" + URLEncoder.encode(prefs.xtreamPass, "UTF-8")
        return "$base/xmltv.php?$auth"
    }

    /**
     * Stream one XMLTV file into the database. Rows are written as the parser
     * reaches them, so memory stays flat whatever the file size.
     */
    private suspend fun parseXmltv(
        db: EpgDatabase,
        url: String,
        label: String,
        signature: String,
        filterFor: (List<EpgMatch.Entry>) -> ((String) -> Boolean)?,
        previous: Int,
        from: Long,
        until: Long,
        callsignsOnly: Boolean = false,
    ): Boolean {
        val job = coroutineContext[kotlinx.coroutines.Job]
        return Net.openStream(url, mapOf("User-Agent" to "AndroidTV/1.0"), XMLTV_READ_TIMEOUT_MS) { raw ->
            Net.maybeGzip(raw).use { input ->
                val factory = XmlPullParserFactory.newInstance()
                factory.isNamespaceAware = false
                val parser = factory.newPullParser()
                parser.setInput(input, null)
                db.replaceSource(EpgDatabase.sourceKey(url), label, signature, System.currentTimeMillis()) { writer ->
                    val complete = streamXmltv(parser, writer, filterFor, from, until, callsignsOnly) {
                        job?.isActive != false
                    }
                    if (job?.isActive == false) throw CancellationException("EPG load cancelled")
                    epgCommit(writer.programmes, complete, previous)
                }
            }
        }
    }

    /** Returns true when the whole document was read. */
    private fun streamXmltv(
        parser: XmlPullParser,
        writer: EpgDatabase.Writer,
        filterFor: (List<EpgMatch.Entry>) -> ((String) -> Boolean)?,
        from: Long,
        until: Long,
        callsignsOnly: Boolean,
        active: () -> Boolean = { true },
    ): Boolean {
        val catalogue = ArrayList<EpgMatch.Entry>()
        var filter: ((String) -> Boolean)? = null
        var filterReady = false
        var accepted = 0
        var steps = 0
        try {
            var channelId: String? = null
            var channelNames = ArrayList<String>()
            var channelIcon: String? = null
            var programmeChannel: String? = null
            var start = 0L
            var stop = 0L
            var title = ""
            var titleLang = ""
            var description = ""
            var descLang = ""
            var subTitle = ""
            var subTitleLang = ""
            var categories = ArrayList<String>()
            var episode = ""
            var episodeRank = Int.MAX_VALUE
            var progIcon: String? = null
            var progDate = ""
            var rating = ""
            var isNew = false
            var previouslyShown = false
            var inRating = false
            // A star rating and the credits each hold an icon or image that is not the poster.
            var inStarRating = false
            var inCredits = false
            val deadline = System.currentTimeMillis() + XMLTV_DEADLINE_MS
            var event = parser.eventType

            while (event != XmlPullParser.END_DOCUMENT) {
                if ((++steps and 255) == 0) {
                    if (!active()) throw CancellationException("EPG parse cancelled")
                    if (System.currentTimeMillis() >= deadline) return false
                }
                when (event) {
                    XmlPullParser.START_TAG -> when (parser.name?.lowercase(Locale.US)) {
                        "channel" -> {
                            channelId = parser.getAttributeValue(null, "id")?.trim()
                            channelNames = ArrayList()
                            channelIcon = null
                        }
                        "icon" -> {
                            val src = parser.getAttributeValue(null, "src")?.trim()
                                ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                            if (src != null) {
                                when {
                                    // The first icon of a channel is its logo; later ones are alternates.
                                    channelId != null && programmeChannel == null && channelIcon == null -> channelIcon = src
                                    programmeChannel != null && !inRating && !inStarRating && !inCredits && progIcon == null -> progIcon = src
                                }
                            }
                        }
                        "display-name" -> if (channelId != null) {
                            runCatching { parser.nextText().trim() }.getOrNull()
                                ?.takeIf { it.isNotBlank() }?.let(channelNames::add)
                        }
                        "programme" -> {
                            if (!filterReady) {
                                // Channels come first in XMLTV, so the full
                                // catalogue is known by the first programme.
                                filter = filterFor(catalogue)
                                filterReady = true
                            }
                            programmeChannel = parser.getAttributeValue(null, "channel")?.trim()
                            start = parseXmltvDate(parser.getAttributeValue(null, "start"))
                            stop = parseXmltvDate(parser.getAttributeValue(null, "stop"))
                            title = ""; titleLang = ""
                            description = ""; descLang = ""
                            subTitle = ""; subTitleLang = ""
                            categories = ArrayList()
                            episode = ""; episodeRank = Int.MAX_VALUE
                            progIcon = null
                            progDate = ""
                            rating = ""
                            isNew = false
                            previouslyShown = false
                            inRating = false
                            inStarRating = false
                            inCredits = false
                        }
                        "title" -> if (programmeChannel != null) {
                            val lang = parser.getAttributeValue(null, "lang").orEmpty()
                            val text = runCatching { parser.nextText().trim() }.getOrDefault("")
                            if (text.isNotBlank() && (title.isBlank() || (preferEnglish(lang) && !preferEnglish(titleLang)))) {
                                title = text; titleLang = lang
                            }
                        }
                        "sub-title" -> if (programmeChannel != null) {
                            val lang = parser.getAttributeValue(null, "lang").orEmpty()
                            val text = runCatching { parser.nextText().trim() }.getOrDefault("")
                            if (text.isNotBlank() && (subTitle.isBlank() || (preferEnglish(lang) && !preferEnglish(subTitleLang)))) {
                                subTitle = text; subTitleLang = lang
                            }
                        }
                        "desc" -> if (programmeChannel != null) {
                            val lang = parser.getAttributeValue(null, "lang").orEmpty()
                            val text = runCatching { parser.nextText().trim() }.getOrDefault("")
                            if (text.isNotBlank() && (description.isBlank() || (preferEnglish(lang) && !preferEnglish(descLang)))) {
                                description = text; descLang = lang
                            }
                        }
                        "category" -> if (programmeChannel != null) {
                            runCatching { parser.nextText().trim() }.getOrNull()
                                ?.takeIf { it.isNotBlank() && categories.size < 4 }
                                ?.let(categories::add)
                        }
                        "episode-num" -> if (programmeChannel != null) {
                            val system = parser.getAttributeValue(null, "system").orEmpty().lowercase(Locale.US)
                            val raw = runCatching { parser.nextText().trim() }.getOrDefault("")
                            val rank = when (system) {
                                "xmltv_ns" -> 0
                                "onscreen" -> 1
                                else -> 2
                            }
                            val formatted = formatEpisodeNum(system, raw)
                            if (formatted.isNotBlank() && rank < episodeRank) {
                                episode = formatted
                                episodeRank = rank
                            }
                        }
                        "date" -> if (programmeChannel != null && progDate.isBlank()) {
                            progDate = runCatching { parser.nextText().trim() }.getOrDefault("")
                        }
                        "rating" -> if (programmeChannel != null) { inRating = true }
                        "star-rating" -> if (programmeChannel != null) { inStarRating = true }
                        "credits" -> if (programmeChannel != null) { inCredits = true }
                        "value" -> if (programmeChannel != null && inRating && rating.isBlank()) {
                            rating = runCatching { parser.nextText().trim() }.getOrDefault("")
                        }
                        "new" -> if (programmeChannel != null) { isNew = true }
                        "premiere" -> if (programmeChannel != null) { isNew = true }
                        "previously-shown" -> if (programmeChannel != null) { previouslyShown = true }
                        // A cast member's head shot is an image too: it is not the programme poster.
                        "image" -> if (programmeChannel != null && !inCredits && !inStarRating && progIcon == null) {
                            val text = runCatching { parser.nextText().trim() }.getOrDefault("")
                            if (text.startsWith("http://") || text.startsWith("https://")) progIcon = text
                        }
                    }
                    XmlPullParser.END_TAG -> when (parser.name?.lowercase(Locale.US)) {
                        "rating" -> inRating = false
                        "star-rating" -> inStarRating = false
                        "credits" -> inCredits = false
                        "channel" -> {
                            val id = channelId
                            // A networks-only row is not a local affiliate.
                            if (!id.isNullOrBlank() && (!callsignsOnly || EpgExact.isCallsignId(id))) {
                                // The display names come first: the id is a
                                // fallback for a guide that publishes none.
                                val names = (channelNames + id).distinct()
                                catalogue.add(EpgMatch.Entry(id, names, "", 0, channelIcon))
                                writer.channel(id, names, channelIcon)
                                // Interleaved XMLTV: if a channel arrives after programmes have
                                // already started, drop the upfront filter (accepting all rows)
                                // instead of rebuilding the full channel filter O(N^2) times.
                                if (filterReady) filter = null
                            }
                            channelId = null
                            channelIcon = null
                        }
                        "programme" -> {
                            val id = programmeChannel
                            val end = if (stop > start) stop else if (start > 0L) start + 3_600_000L else 0L
                            if (!id.isNullOrBlank() && start > 0L && end > start &&
                                end > from && start < until &&
                                accepted < MAX_PROGRAMMES_PER_SOURCE &&
                                filter?.invoke(id) != false
                            ) {
                                writer.programme(
                                    channelId = id,
                                    start = start,
                                    stop = end,
                                    title = title.ifBlank { "Programme" },
                                    description = description,
                                    subTitle = subTitle,
                                    categories = categories,
                                    episode = episode,
                                    icon = progIcon,
                                    date = progDate,
                                    rating = rating,
                                    isNew = isNew,
                                    previouslyShown = previouslyShown,
                                )
                                accepted++
                            }
                            programmeChannel = null
                        }
                    }
                }
                event = parser.next()
            }
            return true
        } catch (e: java.io.IOException) {
            return false
        } catch (e: org.xmlpull.v1.XmlPullParserException) {
            return false
        }
    }

    /**
     * Fast path for `yyyyMMddHHmm[ss] [+-]hhmm`. A guide can hold 250k
     * programmes with two dates each, so building date formatters per call
     * was the slowest part of a refresh. Anything unusual falls back.
     */
    private fun parseXmltvDate(value: String?): Long {
        if (value.isNullOrBlank()) return 0L
        fastXmltvDate(value)?.let { return it }
        return slowXmltvDate(value)
    }

    private fun fastXmltvDate(raw: String): Long? {
        val s = raw.trim()
        var i = 0
        fun digits(n: Int): Int? {
            if (i + n > s.length) return null
            var v = 0
            for (k in 0 until n) {
                val c = s[i + k]
                if (c !in '0'..'9') return null
                v = v * 10 + (c - '0')
            }
            i += n
            return v
        }
        val year = digits(4) ?: return null
        val month = digits(2) ?: return null
        val day = digits(2) ?: return null
        val hour = digits(2) ?: return null
        // Hour precision ("yyyyMMddHH") is valid XMLTV too.
        val minute = if (i + 2 <= s.length && s[i].isDigit()) digits(2) ?: return null else 0
        val second = if (i + 2 <= s.length && s[i].isDigit()) digits(2) ?: return null else 0
        while (i < s.length && s[i] == ' ') i++
        var offsetMin = 0
        if (i < s.length && s[i] == 'Z' && i + 1 == s.length) {
            // The compact form of UTC.
            i++
        } else if (i < s.length) {
            val sign = when (s[i]) {
                '+' -> 1
                '-' -> -1
                else -> return null
            }
            i++
            val oh = digits(2) ?: return null
            if (i < s.length && s[i] == ':') i++
            val om = digits(2) ?: return null
            offsetMin = sign * (oh * 60 + om)
            if (i != s.length) return null
        } else {
            // No timezone in the feed: XMLTV spec assumes UTC. We store absolute
            // epoch ms; display converts to the device's local time automatically.
            offsetMin = 0
        }
        if (month !in 1..12 || day !in 1..31 || hour > 23 || minute > 59 || second > 60) return null
        val days = daysFromCivil(year, month, day)
        val utcSeconds = days * 86_400L + hour * 3_600L + minute * 60L + second
        return (utcSeconds - offsetMin * 60L) * 1000L
    }

    /** Days since 1970-01-01 for a proleptic Gregorian date (Howard Hinnant). */
    private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = (if (month <= 2) year - 1 else year).toLong()
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val mp = (month + 9) % 12
        val doy = (153 * mp + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097 + doe - 719_468
    }

    private fun slowXmltvDate(value: String): Long {
        val trimmed = value.trim()
        // ISO-8601 timestamps (e.g. "2026-12-12T18:00:00Z" or "+10:00").
        if ('T' in trimmed || '-' in trimmed) {
            runCatching { OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }.getOrNull()?.let { return it }
            runCatching { Instant.parse(trimmed).toEpochMilli() }.getOrNull()?.let { return it }
        }
        // Normalize a trailing Z to an offset, 2-digit offsets like "+10" -> "+1000",
        // and drop colons in "+10:00".
        var clean = trimmed.replace(":", "")
        if (clean.endsWith("Z")) clean = clean.dropLast(1) + "+0000"
        clean = Regex("""([+-]\d{2})$""").replace(clean) { "${it.groupValues[1]}00" }
        // Numeric offsets first, then the zone names the DTD allows ("BST", "UTC", "GMT").
        val zoned = listOf(
            "yyyyMMddHHmmss Z",
            "yyyyMMddHHmmssZ",
            "yyyyMMddHHmm Z",
            "yyyyMMddHHmmZ",
            "yyyyMMddHHmmss z",
            "yyyyMMddHHmm z",
        )
        for (pattern in zoned) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }.parse(clean)
            }.getOrNull()
            if (parsed != null) return parsed.time
        }
        // Only treat as UTC when no explicit timezone offset was supplied.
        if (Regex("""[+-]\d""").containsMatchIn(clean)) return 0L
        for (pattern in listOf("yyyyMMddHHmmss", "yyyyMMddHHmm", "yyyyMMddHH", "yyyyMMdd")) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                    timeZone = java.util.TimeZone.getTimeZone("UTC")
                }.parse(clean)
            }.getOrNull()
            if (parsed != null) return parsed.time
        }
        return 0L
    }

    private fun preferEnglish(lang: String?): Boolean {
        val code = lang?.trim()?.lowercase(Locale.US).orEmpty()
        return code == "en" || code.startsWith("en-") || code.startsWith("en_")
    }

    /**
     * XMLTV episode-num to a compact label.
     * xmltv_ns is 0-indexed "season.episode.part"; "1.0." means S2E1.
     */
    internal fun formatEpisodeNum(system: String, raw: String): String {
        val value = raw.trim()
        if (value.isBlank()) return ""
        if (system == "xmltv_ns") {
            val parts = value.split('.')
            val season = parts.getOrNull(0)?.trim()?.substringBefore('/')?.toIntOrNull()
            val episode = parts.getOrNull(1)?.trim()?.substringBefore('/')?.toIntOrNull()
            return when {
                season != null && episode != null -> "S${season + 1}E${episode + 1}"
                season != null -> "S${season + 1}"
                episode != null -> "E${episode + 1}"
                else -> ""
            }
        }
        // onscreen / dd_progid / anything else: keep it readable.
        return value.take(24)
    }

    // ------------------------------------------------------------ Xtream

    private suspend fun loadXtream(prefs: Prefs, targets: List<Channel>): List<ChannelGuide> {
        if (targets.isEmpty()) return emptyList()
        val base = IptvRepository.normalizeHost(prefs.xtreamHost)
        val auth = "username=" + URLEncoder.encode(prefs.xtreamUser, "UTF-8") +
            "&password=" + URLEncoder.encode(prefs.xtreamPass, "UTF-8")
        // A listing without timestamps is in the panel's own clock: read it once, only if needed.
        var panelZone: java.util.TimeZone? = null
        var zoneAsked = false
        suspend fun zone(): java.util.TimeZone? {
            if (!zoneAsked) {
                zoneAsked = true
                panelZone = attempt {
                    JSONObject(Net.get("$base/player_api.php?$auth", timeoutMs = 15_000))
                        .optJSONObject("server_info")?.strOrNull("timezone")
                }.getOrNull()?.let { IptvRepository.panelZone(it) }
            }
            return panelZone
        }
        val result = ArrayList<ChannelGuide>(targets.size)
        for (channel in targets) {
            val streamId = channel.id.removePrefix("x:")
            val programs = attempt {
                val url = "$base/player_api.php?$auth&action=get_short_epg&stream_id=$streamId&limit=10"
                parseXtream(JSONObject(Net.get(url, timeoutMs = 12_000))) { zone() }
            }.getOrDefault(emptyList())
            result.add(ChannelGuide(channel, programs))
        }
        return result
    }

    private suspend fun parseXtream(root: JSONObject, panelZone: suspend () -> java.util.TimeZone?): List<Program> {
        val list = root.optJSONArray("epg_listings") ?: return emptyList()
        val programs = ArrayList<Program>(list.length())
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            // get_short_epg marks Base64 payloads with base64=1; title/description
            // are otherwise plain text, so no content guessing is needed here.
            val raw64 = item.strOrNull("base64") == "1"
            val title = if (raw64) decodeStrict(item.str("title")).ifBlank { "Programme" } else item.str("title").ifBlank { "Programme" }
            val description = if (raw64) decodeStrict(item.str("description")) else item.str("description")
            val start = item.str("start_timestamp").toLongOrNull()?.takeIf { it > 0L }?.times(1000L)
                ?: parseXtreamTime(item.str("start"), panelZone())
            val stop = item.str("stop_timestamp").toLongOrNull()?.takeIf { it > 0L }?.times(1000L)
                ?: parseXtreamTime(item.str("end").ifBlank { item.str("stop") }, panelZone())
            if (start <= 0L || stop <= start) continue
            programs.add(Program(title, description, start, stop))
        }
        return programs.sortedBy { it.start }
    }

    private fun parseXtreamTime(raw: String?, zone: java.util.TimeZone?): Long {
        val value = raw?.trim().orEmpty()
        if (value.isBlank()) return 0L
        if (value.all { it.isDigit() }) {
            when (value.length) {
                in 9..10 -> value.toLongOrNull()?.let { return it * 1000L }
                13 -> value.toLongOrNull()?.let { return it }
            }
        }
        val clean = value.replace(Regex("[^0-9]"), "")
        if (clean.length >= 12) {
            val padded = clean.padEnd(14, '0').substring(0, 14)
            // No timezone in panel-local strings: they run on the panel's clock,
            // not this device's.
            val parsed = runCatching {
                SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply {
                    isLenient = false
                    timeZone = zone ?: java.util.TimeZone.getDefault()
                }.parse(padded)
            }.getOrNull()
            if (parsed != null) return parsed.time
        }
        return 0L
    }

    /** Strict Base64 decode for values the panel itself marked `base64=1`. */
    private fun decodeStrict(raw: String): String {
        if (raw.isBlank()) return ""
        return runCatching {
            val decoded = String(java.util.Base64.getDecoder().decode(raw.trim()), Charsets.UTF_8)
            if (decoded.any { it.isISOControl() && it != '\n' && it != '\r' && it != '\t' }) "" else decoded
        }.getOrDefault("")
    }

    /**
     * Content-only guess for a Base64-shaped value. Used where the source does
     * not mark the encoding, so a false negative just keeps the readable raw
     * text and a false positive would print Base64 to the viewer.
     */
    private val BASE64_TEXT = Regex("^[A-Za-z0-9+/]+={0,2}$")

    /** Words a 4-char Base64 token could otherwise be confused with. */
    private val PLAIN_4CH = setOf("kids", "star", "news", "film", "sport", "live", "hd", "4k", "sky", "itv", "bbc")

    internal fun decode(raw: String): String {
        if (raw.isBlank()) return ""
        val text = raw.trim()
        if (text.length < 4 || text.length % 4 != 0 || !BASE64_TEXT.matches(text)) return raw
        // A 4-char all-alnum token is ambiguous (it may be a plain word). It is
        // trusted as Base64 only when it is NOT a known plain word: "QkJD" -> BBC
        // decodes, "Kids"/"Star" stay plain. Padding ('=') or '+'/'/' disambiguate.
        if (text.length == 4 && !text.any { it == '+' || it == '/' || it == '=' } && text.lowercase(Locale.US) in PLAIN_4CH) return raw
        return runCatching {
            val bytes = java.util.Base64.getDecoder().decode(text)
            val decoded = java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
            // Real EPG titles are human-readable; junk that decodes from a plain
            // word is not. Unmapped chars outside printable ASCII say plain.
            if (decoded.isNotEmpty() &&
                decoded.none { it in "{}[]<>|~^;=%@#_" } &&
                decoded.none { it.code > 126 } &&
                decoded.any { it.isLetterOrDigit() }
            ) decoded else raw
        }.getOrElse { raw }
    }

    // ------------------------------------------------------------ window helpers

    /** Visible part of a programme inside the guide window, in minutes. */
    fun overlapMinutes(program: Program, windowStart: Long, windowEnd: Long): Long {
        val start = maxOf(program.start, windowStart)
        val stop = minOf(program.stop, windowEnd)
        return ((stop - start) / 60_000L).coerceAtLeast(0L)
    }

    fun nowMinuteFraction(start: Long, stop: Long): Float {
        val now = Date().time
        if (now <= start) return 0f
        if (now >= stop) return 1f
        return (now - start).toFloat() / (stop - start).toFloat()
    }
}
