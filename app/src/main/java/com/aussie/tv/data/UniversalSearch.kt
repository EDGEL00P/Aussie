package com.aussie.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

enum class SearchKind { APP, CHANNEL, PROGRAMME, MOVIE, SHOW, PLACE, ACTION }

/** What the launcher does when a universal result is chosen. */
sealed class SearchAction {
    data class LaunchApp(val packageName: String, val activity: String) : SearchAction()
    data class Play(val request: PlayRequest) : SearchAction()
    data class OpenTab(val tab: String) : SearchAction()
    data class YouTube(val query: String) : SearchAction()
    data class Streams(val query: String) : SearchAction()
    data class Weather(val query: String) : SearchAction()
    data class Web(val url: String) : SearchAction()
}

data class UniversalHit(
    val id: String,
    val kind: SearchKind,
    val title: String,
    val subtitle: String,
    val action: SearchAction,
    val badge: String? = null,
)

/**
 * Aggregated search: one query goes to every local index in parallel, plus an
 * optional metadata lookup. Each vertical returns its own ranked list, then
 * the lists are merged with weighted Reciprocal Rank Fusion. Intent hints from
 * the query text boost the matching verticals. No learning, no AI.
 */
object UniversalSearch {

    private const val LIMIT = 24

    suspend fun query(
        prefs: Prefs,
        apps: List<AppEntry>,
        channels: List<Channel>,
        placeName: String,
        raw: String,
        /** Programme titles from the stored guide: (channel, programme), best first. */
        guide: ((String) -> List<Pair<Channel, Program>>)? = null,
        /** Optional IPTV series catalog so TV shows from the playlist are searchable too. */
        series: List<SeriesShow> = emptyList(),
    ): List<UniversalHit> = withContext(Dispatchers.IO) {
        val phrase = SearchText.searchPhrase(raw)
        if (phrase.isBlank()) return@withContext emptyList()
        val intents = SearchText.intents(raw)
        // LIBRARY vertical is disabled, so never let a "cached"/"library" word hide every other vertical.
        val effectiveIntents = intents - SearchText.Intent.LIBRARY
        val wantAll = effectiveIntents.isEmpty()

        val appHits = if (wantAll || SearchText.Intent.APPS in effectiveIntents) {
            AppsRepository.search(apps, phrase).take(7).map { app ->
                UniversalHit(
                    id = "app:${app.packageName}",
                    kind = SearchKind.APP,
                    title = app.label,
                    // "com.google.android.youtube.tv" tells a viewer nothing at
                    // couch distance; the badge already says APP.
                    subtitle = "ON THIS TV",
                    action = SearchAction.LaunchApp(app.packageName, app.activity),
                    badge = "APP",
                )
            }
        } else emptyList()

        // Search live channels when CHANNELS/all, and IPTV movies when MOVIES/CHANNELS/all so
        // queries like "Scary Movie" never hide IPTV VOD movies. Collapse duplicate quality variants.
        val wantLive = wantAll || SearchText.Intent.CHANNELS in effectiveIntents
        val wantVod = wantAll || SearchText.Intent.CHANNELS in effectiveIntents || SearchText.Intent.MOVIES in effectiveIntents
        val channelHits = if (channels.isNotEmpty() && (wantLive || wantVod)) {
            val filtered = channels.filter { ch ->
                if (ch.kind == Channel.Kind.MOVIE) wantVod else wantLive
            }
            val ranked = SearchText.rank(phrase, filtered) { channel ->
                listOf(
                    SearchText.Field(SearchText.cleanDisplayTitle(channel.name), 1.2),
                    SearchText.Field(channel.group, 0.5),
                )
            }
            // Collapse duplicate VOD copies ("4KDV: Dune", "FHD: Dune", "Dune") keeping best quality first.
            val grouped = LinkedHashMap<String, Pair<Channel, Int>>()
            for (r in ranked) {
                val ch = r.value
                val key = if (ch.kind == Channel.Kind.MOVIE) "vod:${SearchText.titleGroupKey(ch.name)}" else "live:${ch.id}"
                val prev = grouped[key]
                if (prev == null) {
                    grouped[key] = ch to 1
                } else {
                    val better = if (SearchText.titleQuality(ch.name).first > SearchText.titleQuality(prev.first.name).first) ch else prev.first
                    grouped[key] = better to (prev.second + 1)
                }
                if (grouped.size >= 14) break
            }
            grouped.values.take(7).map { (channel, copies) ->
                val clean = if (channel.kind == Channel.Kind.MOVIE) SearchText.cleanDisplayTitle(channel.name) else channel.name
                val qTag = if (channel.kind == Channel.Kind.MOVIE) SearchText.titleQuality(channel.name).second else null
                val extra = if (copies > 1) " ($copies sources)" else ""
                UniversalHit(
                    id = "channel:${channel.id}",
                    kind = if (channel.kind == Channel.Kind.MOVIE) SearchKind.MOVIE else SearchKind.CHANNEL,
                    title = clean,
                    subtitle = "${if (channel.kind == Channel.Kind.MOVIE) "MOVIE" else "LIVE"} - ${channel.group}$extra",
                    action = SearchAction.Play(channel.toPlayRequest()),
                    badge = qTag ?: if (channel.kind == Channel.Kind.MOVIE) "VOD" else "TV",
                )
            }
        } else emptyList()

        val seriesHits = if (series.isNotEmpty() && wantVod) {
            val ranked = SearchText.rank(phrase, series) { show ->
                listOf(
                    SearchText.Field(SearchText.cleanDisplayTitle(show.name), 1.2),
                    SearchText.Field(show.group, 0.5),
                )
            }
            val seen = LinkedHashSet<String>()
            ranked.mapNotNull { r ->
                val show = r.value
                val gk = SearchText.titleGroupKey(show.name)
                if (!seen.add(gk)) return@mapNotNull null
                UniversalHit(
                    id = "series:${show.id}",
                    kind = SearchKind.SHOW,
                    title = SearchText.cleanDisplayTitle(show.name),
                    subtitle = "SERIES - ${show.group}",
                    action = SearchAction.Streams(SearchText.cleanDisplayTitle(show.name)),
                    badge = SearchText.titleQuality(show.name).second ?: "SERIES",
                )
            }.take(5)
        } else emptyList()

        val programmeHits = if (guide != null && phrase.length >= 3 &&
            (wantAll || SearchText.Intent.CHANNELS in effectiveIntents)
        ) {
            val now = System.currentTimeMillis()
            attempt { guide(phrase) }.getOrDefault(emptyList()).mapNotNull { (channel, program) ->
                val live = now >= program.start && now < program.stop
                // Ended slots are only worth showing when the archive can replay them.
                val action = if (program.stop <= now) {
                    channel.catchupRequest(program, now)?.let { SearchAction.Play(it) }
                } else {
                    SearchAction.Play(channel.toPlayRequest())
                } ?: return@mapNotNull null
                UniversalHit(
                    id = "programme:${channel.id}:${program.start}",
                    kind = SearchKind.PROGRAMME,
                    title = program.title,
                    subtitle = "${slotLabel(program, now)} - ${channel.name}",
                    action = action,
                    badge = when {
                        live -> "ON NOW"
                        program.stop <= now -> "REPLAY"
                        else -> "GUIDE"
                    },
                )
            }.take(8)
        } else emptyList()

        // No library vertical: Debrid only powers playback, so its downloads stay out of search.

        val placeHits = if (placeName.isNotBlank() &&
            SearchText.match(phrase, placeName).score > 0.0 &&
            (wantAll || SearchText.Intent.WEATHER in intents)
        ) {
            listOf(
                UniversalHit(
                    id = "place:current",
                    kind = SearchKind.PLACE,
                    title = placeName,
                    subtitle = "CURRENT LOCATION",
                    action = SearchAction.OpenTab("Weather"),
                    badge = "PLACE",
                ),
            )
        } else emptyList()

        val metadataHits = if (prefs.hasMetadata && phrase.length >= 3 &&
            (wantAll || SearchText.Intent.MOVIES in intents)
        ) {
            attempt {
                kotlinx.coroutines.withTimeoutOrNull(2_500) { MetadataRepository.searchRanked(prefs, phrase, 1) }
                    .orEmpty()
            }.getOrDefault(emptyList()).take(6).map { title ->
                UniversalHit(
                    id = "metadata:${title.mediaType}:${title.id}",
                    kind = if (title.mediaType == "tv") SearchKind.SHOW else SearchKind.MOVIE,
                    title = title.title,
                    subtitle = listOfNotNull(
                        title.mediaType.uppercase(),
                        title.releaseDate.take(4).ifBlank { null },
                    ).joinToString(" - "),
                    action = SearchAction.Streams(title.title),
                    badge = "TMDB",
                )
            }
        } else emptyList()

        val actionHits = actions(phrase, raw, effectiveIntents)

        val all = appHits + channelHits + seriesHits + programmeHits + placeHits + metadataHits + actionHits
        val intentBoost = all.filter { matchesIntent(it, effectiveIntents) }
        val relevance = SearchText.rank(phrase, all) { hit ->
            listOf(
                SearchText.Field(hit.title, 1.2),
                SearchText.Field(hit.subtitle, 0.4),
            )
        }.map { it.value }

        SearchText.fuseWeighted(
            listOf(
                appHits to 1.0,
                channelHits to 1.0,
                seriesHits to 1.0,
                programmeHits to 0.95,
                placeHits to 0.9,
                metadataHits to 1.1,
                actionHits to 0.9,
                intentBoost to 1.6,
                relevance to 1.4,
            ),
            key = { it.id },
            k = 40,
        ).take(LIMIT)
    }

    private fun matchesIntent(hit: UniversalHit, intents: Set<SearchText.Intent>): Boolean {
        if (intents.isEmpty()) return false
        return when (hit.kind) {
            SearchKind.APP -> SearchText.Intent.APPS in intents
            SearchKind.CHANNEL, SearchKind.PROGRAMME -> SearchText.Intent.CHANNELS in intents
            SearchKind.MOVIE, SearchKind.SHOW -> SearchText.Intent.MOVIES in intents
            SearchKind.PLACE -> SearchText.Intent.WEATHER in intents
            SearchKind.ACTION -> when (val action = hit.action) {
                is SearchAction.YouTube -> SearchText.Intent.YOUTUBE in intents
                is SearchAction.Streams -> SearchText.Intent.STREAMS in intents
                is SearchAction.Weather -> SearchText.Intent.WEATHER in intents
                is SearchAction.Web -> SearchText.Intent.WEB in intents
                is SearchAction.OpenTab -> false
                else -> false
            }
        }
    }

    /** "ON NOW", "21:30" for later today, otherwise "SAT 21:30". */
    private fun slotLabel(program: Program, now: Long): String {
        if (now >= program.start && now < program.stop) return "ON NOW"
        val zone = java.util.TimeZone.getDefault()
        fun day(t: Long) = (t + zone.getOffset(t)) / 86_400_000L
        return if (day(program.start) == day(now)) hhmm(program.start)
        else java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.US)
            .format(java.util.Date(program.start)).uppercase()
    }

    /** Hand-offs and tab shortcuts are themselves searchable results. */
    private fun actions(
        phrase: String,
        raw: String,
        intents: Set<SearchText.Intent>,
    ): List<UniversalHit> {
        val all = ArrayList<UniversalHit>()
        all += UniversalHit(
            "action:youtube", SearchKind.ACTION,
            "search YouTube for \u201C$phrase\u201D", "HANDOFF - YOUTUBE",
            SearchAction.YouTube(phrase), "GO",
        )
        all += UniversalHit(
            "action:streams", SearchKind.ACTION,
            "find streams for \u201C$phrase\u201D", "SEARCH - FREE INDEXERS",
            SearchAction.Streams(phrase), "GO",
        )
        all += UniversalHit(
            "action:place", SearchKind.ACTION,
            "find location \u201C$phrase\u201D", "SEARCH - CITY",
            SearchAction.Weather(phrase), "GO",
        )
        SearchText.domain(raw)?.let { domain ->
            val trimmed = raw.trim()
            val url = if (SearchText.isUrl(trimmed)) trimmed else "https://$trimmed"
            all += UniversalHit(
                "action:web", SearchKind.ACTION,
                "open $domain", "BROWSER",
                SearchAction.Web(url), "GO",
            )
        }
        listOf("Home", "Live", "Sports", "Cinema", "Broadcast", "Apps", "Options")
            .forEach { tab ->
                all += UniversalHit(
                    "action:tab:${tab.lowercase()}", SearchKind.ACTION,
                    "open $tab", "TAB",
                    SearchAction.OpenTab(tab), "TAB",
                )
            }

        val ranked = SearchText.rank(phrase, all) { hit ->
            listOf(SearchText.Field(hit.title), SearchText.Field(hit.subtitle, 0.3))
        }.map { it.value }

        // A query should always keep the handoff actions reachable (even when text
        // normalizes to empty or carries no English keywords, M19).
        val forced = LinkedHashSet<UniversalHit>()
        if (SearchText.Intent.STREAMS in intents || intents.isEmpty()) {
            all.firstOrNull { it.id == "action:streams" }?.let { forced.add(it) }
        }
        if (SearchText.Intent.YOUTUBE in intents || intents.isEmpty()) {
            all.firstOrNull { it.id == "action:youtube" }?.let { forced.add(it) }
        }
        if (SearchText.Intent.WEATHER in intents || intents.isEmpty()) {
            all.firstOrNull { it.id == "action:place" }?.let { forced.add(it) }
        }
        return (forced + ranked).distinctBy { it.id }.take(8)
    }
}
