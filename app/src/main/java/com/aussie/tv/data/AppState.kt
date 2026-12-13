package com.aussie.tv.data

import android.content.Context
import androidx.compose.runtime.getValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Page
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The series episode that follows the one now playing. */
data class EpisodeRef(val title: CatalogTitle, val season: Int, val episode: Int)

/** The ranked sources behind the current play, so a failure can move on. */
private class SourceSession(
    val title: CatalogTitle,
    val season: Int?,
    val episode: Int?,
    val sources: List<ScrapedStream>,
) {
    var index = 0
    var refreshed = false
    var lastUrl: String? = null
    val candidates: List<PlayableCandidate> get() = sources.map { it.toPlayableCandidate() }
}

/**
 * Single owner of launcher state. Screens read these Compose states and call
 * the suspend loaders; nothing else mutates them.
 */
class AppState(val context: Context, private val store: SettingsStore? = null) {

    init {
        TmdbShelves.initCache(context)
    }

    /** Direct links kept from earlier plays, so a resume skips the resolve. */
    private val links = ResolvedLinks(context)
    private val resolver: PlaybackResolver = DefaultPlaybackResolver()

    var iptv by mutableStateOf<IptvData?>(null)
        private set
    var sportsChannels by mutableStateOf<List<Channel>>(emptyList())
        private set
    var iptvLoading by mutableStateOf(false)
        private set
    var iptvError by mutableStateOf<String?>(null)
        private set

    /** The movie/series half of an Xtream panel, loading after the channels. */
    var catalogLoading by mutableStateOf(false)
        private set
    var catalogError by mutableStateOf<String?>(null)
        private set

    var weather by mutableStateOf<Forecast?>(null)
        private set
    var weatherLoading by mutableStateOf(false)
        private set
    var weatherError by mutableStateOf<String?>(null)
        private set

    var debrid by mutableStateOf<List<DebridItem>>(emptyList())
        private set
    var debridLoading by mutableStateOf(false)
        private set
    var debridError by mutableStateOf<String?>(null)
        private set

    var apps by mutableStateOf<List<AppEntry>>(emptyList())
        private set

    /** Direct-play public-domain catalog: works with no key and no setup. */
    var freeTitles by mutableStateOf<List<FreeTitle>>(emptyList())
        private set
    var freeLoading by mutableStateOf(false)
        private set
    var freeError by mutableStateOf<String?>(null)
        private set
    var debridResolving by mutableStateOf<String?>(null)
        private set
    var debridCaching by mutableStateOf(false)
        private set
    private var autoplayAttempted = false
    private var sourceSession: SourceSession? = null

    var guide by mutableStateOf<List<ChannelGuide>>(emptyList())
        private set
    var guideLoading by mutableStateOf(false)
        private set
    var guideError by mutableStateOf<String?>(null)
        private set

    /** Auto-match audit trail, ranked by confidence. */
    var epgMatches by mutableStateOf<List<EpgMatch.Result>>(emptyList())
        private set
    var epgSources by mutableStateOf<List<String>>(emptyList())
        private set

    /** What the last guide load covered, shown in Settings. */
    var epgHealth by mutableStateOf<GuideHealth?>(null)
        private set

    /** Channel icons published by the guide, keyed by EPG id. */
    var epgIcons by mutableStateOf<Map<String, String>>(emptyMap())
        private set

    /** Live and upcoming sports programmes in the next seven days of the guide. */
    var sportsEvents by mutableStateOf<List<SportsEngine.Event>>(emptyList())
        private set

    /** Live league boards: scores, table, form, players and team news. */
    var sportBoards by mutableStateOf<Map<String, SportsFeed.Board>>(emptyMap())
        private set
    var sportBoardErrors by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var sportsFeedLoading by mutableStateOf(false)
        private set

    /** One league dashboard. A failed feed is reported, not retried in a loop. */
    suspend fun loadSportBoard(league: SportsEngine.League, force: Boolean = false) {
        if (!SportsFeed.hasFeed(league.key)) return
        if (!force && SportsFeed.isFresh(league.key) && sportBoards.containsKey(league.key)) return
        attempt { SportsFeed.board(league, force) }
            .onSuccess { board ->
                sportBoards = sportBoards + (league.key to board)
                sportBoardErrors = sportBoardErrors - league.key
            }
            .onFailure { error ->
                sportBoards = sportBoards - league.key
                sportBoardErrors = sportBoardErrors + (league.key to friendly(error))
            }
    }

    /** Hub poll: the leagues that are actually on TV, four at a time. */
    suspend fun loadSportBoards(leagues: List<SportsEngine.League>) {
        if (sportsFeedLoading) return
        val targets = leagues.filter { SportsFeed.hasFeed(it.key) }
            .distinctBy { it.key }
            .take(4)
        if (targets.isEmpty() || targets.all { sportFeedCached(it.key) }) return
        sportsFeedLoading = true
        try {
            coroutineScope {
                targets.map { league -> async { loadSportBoard(league) } }.forEach { it.await() }
            }
        } finally {
            // Without finally, leaving the Sports screen mid-load left this true
            // and the hub never polled again.
            sportsFeedLoading = false
        }
    }

    private fun sportFeedCached(key: String): Boolean =
        SportsFeed.isFresh(key) && sportBoards.containsKey(key)

    /**
     * Home score row. The leagues most likely to be playing are read from the
     * ESPN scoreboard alone, so the row needs no playlist and no guide.
     */
    var homeFixtures by mutableStateOf<List<SportsFeed.Fixture>>(emptyList())
        private set
    var homeScoresLoading by mutableStateOf(false)
        private set

    private var guideKey: String = ""

    var player by mutableStateOf<PlayRequest?>(null)
        private set

    var lastPlayed by mutableStateOf<PlayRequest?>(null)
        private set

    /** Resolved items waiting for autoplay, populated by the screen that starts playback. */
    var queue by mutableStateOf<List<PlayRequest>>(emptyList())
        private set

    /** Next episode of a series, resolved only when the viewer asks for it. */
    var pendingNext by mutableStateOf<EpisodeRef?>(null)
        private set

    /** One line for the player's UP NEXT card. */
    val pendingNextLabel: String?
        get() = pendingNext?.let { "${it.title.name} - S${it.season}E${it.episode}" }

    /** A message for the player, e.g. when the next episode cannot be resolved. */
    var playerNotice by mutableStateOf<String?>(null)
        private set

    /** The ranked list behind the current play, kept for the Back source list. */
    var lastSources by mutableStateOf<List<ScrapedStream>>(emptyList())
        private set
    var lastSourcesTitle by mutableStateOf<String?>(null)
        private set
    var sourcesOpen by mutableStateOf(false)
        private set

    // ---- Pipeline supervision: one lane and one health record per feed ----

    private val iptvLane = Lane()
    private val catalogLane = Lane()
    /** A catalogue that finished before the live channels did; merged on arrival. */
    private var pendingCatalog: IptvCatalog? = null
    private val weatherLane = Lane()
    private val debridLane = Lane()
    private val guideLane = Lane()
    private val freeLane = Lane()
    private val collectionsLane = Lane()
    private val tubeLane = Lane()

    /** A 200k-entry playlist is only re-fetched on failure or a settings change. */
    val iptvHealth = FeedHealth(maxAgeMs = 0L)
    val weatherHealth = FeedHealth(maxAgeMs = 30 * 60_000L)
    val debridHealth = FeedHealth(maxAgeMs = 30 * 60_000L)
    val guideHealth = FeedHealth(maxAgeMs = EpgRepository.REFRESH_INTERVAL_MS)
    val freeHealth = FeedHealth(maxAgeMs = 6 * 60 * 60_000L)

    /**
     * Background refreshes belong to the app, not to the screen that asked for
     * them: leaving the launcher for another app must not cut a guide download
     * short, only the timer that starts them waits for the launcher (M30).
     */
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * Background refresh: reloads whatever is stale or failed. Called on a
     * timer while AUSSIE is in front, on every return to it, and when the
     * network comes back. It never pre-empts a load the viewer started.
     */
    fun refreshDue(prefs: Prefs) {
        if (prefs.hasIptv && iptvHealth.due() && !iptvLane.busy) {
            refreshScope.launch { loadIptv(prefs, force = true, replace = false) }
        }
        if (weatherHealth.due() && !weatherLane.busy) {
            refreshScope.launch { loadWeather(prefs, force = true, replace = false) }
        }
        if (prefs.hasDebrid && debridHealth.due() && !debridLane.busy) {
            refreshScope.launch { loadDebrid(prefs, force = true, replace = false) }
        }
        if (prefs.hasDebrid && freeHealth.due() && !freeLane.busy) {
            refreshScope.launch { loadFree(prefs, force = true, replace = false) }
        }
        val data = iptv
        if (data != null && data.channels.isNotEmpty() && guideHealth.due() && !guideLane.busy) {
            refreshScope.launch { loadGuide(prefs, data, data.channels) }
        }
    }

    /** The default network came back: failed pipelines retry now, not after their backoff. */
    fun networkBack() {
        listOf(iptvHealth, weatherHealth, debridHealth, guideHealth, freeHealth).forEach { it.networkBack() }
    }

    suspend fun loadIptv(prefs: Prefs, force: Boolean = false, replace: Boolean = true) {
        if (!prefs.hasIptv) {
            iptvLane.run(replace = true) {
                iptv = null
                sportsChannels = emptyList()
                iptvError = null
            }
            return
        }
        if (!force && iptv != null) return
        if (!force && iptvLane.busy) return
        iptvLane.run(replace) {
            iptvLoading = true
            try {
                // On an explicit settings change or forced reload, drop the old list
                // before parsing the new one so two huge playlists never sit in RAM together.
                if (replace) {
                    iptv = null
                    sportsChannels = emptyList()
                    pendingCatalog = null
                }
                iptvError = null
                attempt { IptvRepository.loadLive(prefs) }
                    .onSuccess { live ->
                        // A catalogue that finished first is merged here, not lost.
                        val cat = pendingCatalog
                        val merged = if (cat == null) live else live.copy(
                            movies = cat.movies,
                            movieGroups = cat.movieGroups,
                            series = cat.series,
                            seriesGroups = cat.seriesGroups,
                        )
                        val sp = withContext(Dispatchers.Default) { Sports.channels(merged) }
                        iptv = merged
                        sportsChannels = sp
                        iptvHealth.ok()
                    }
                    .onFailure { iptvError = friendly(it); iptvHealth.fail() }
            } finally {
                iptvLoading = false
            }
        }
    }

    /**
     * Loads the movies and series of an Xtream line, separately from the
     * channels. On Demand calls this when it opens: the channel wall, Home and
     * the guide are already usable and never wait for a 100 MB catalogue.
     */
    suspend fun loadCatalog(prefs: Prefs, force: Boolean = false) {
        if (!prefs.hasIptv || !IptvRepository.isXtream(prefs)) return
        val current = iptv
        if (!force && (current?.movies?.isNotEmpty() == true || current?.series?.isNotEmpty() == true)) return
        if (!force && catalogLane.busy) return
        catalogLane.run(replace = true) {
            catalogLoading = true
            catalogError = null
            try {
                val cat = attempt { IptvRepository.loadCatalog(prefs) }
                    .onFailure { catalogError = friendly(it) }
                    .getOrNull() ?: return@run
                if (cat.isEmpty) return@run
                pendingCatalog = cat
                val live = iptv ?: return@run
                iptv = live.copy(
                    movies = cat.movies,
                    movieGroups = cat.movieGroups,
                    series = cat.series,
                    seriesGroups = cat.seriesGroups,
                )
            } finally {
                catalogLoading = false
            }
        }
    }

    suspend fun loadWeather(prefs: Prefs, force: Boolean = false, replace: Boolean = true) {
        if (!force && weather != null) return
        if (!force && weatherLane.busy) return
        weatherLane.run(replace) {
            weatherLoading = true
            weatherError = null
            try {
                // A refresh keeps the old forecast on screen until the new one lands.
                attempt { WeatherRepository.forecast(prefs) }
                    .onSuccess { weather = it; weatherHealth.ok(); saveAutoPlace(it) }
                    .onFailure { weatherError = friendly(it); weatherHealth.fail() }
            } finally {
                weatherLoading = false
            }
        }
    }

    /**
     * Keeps the automatic fix, so the free-to-air city, the radar and the next
     * launch all use the place the forecast just found. A manual place wins and
     * is never overwritten, and an unchanged fix writes nothing.
     */
    private fun saveAutoPlace(forecast: Forecast) {
        val store = store ?: return
        val prefs = store.current
        // Only a real answer is saved. A failed lookup shows Sydney so the HUD
        // is not empty, and that fallback must never become the saved city.
        if (prefs.hasPlace || !forecast.placeFound || forecast.place.isBlank()) return
        if (prefs.autoPlaceName == forecast.place &&
            prefs.autoRegion == forecast.region &&
            kotlin.math.abs(prefs.autoLatitude - forecast.lat) < 0.01 &&
            kotlin.math.abs(prefs.autoLongitude - forecast.lon) < 0.01
        ) return
        store.update {
            it.copy(
                autoPlaceName = forecast.place,
                autoRegion = forecast.region,
                autoLatitude = forecast.lat,
                autoLongitude = forecast.lon,
            )
        }
    }

    suspend fun loadDebrid(prefs: Prefs, force: Boolean = false, replace: Boolean = true) {
        if (!prefs.hasDebrid) {
            debridLane.run(replace = true) {
                debrid = emptyList()
                debridError = null
            }
            return
        }
        if (!force && debrid.isNotEmpty()) return
        if (!force && debridLane.busy) return
        debridLane.run(replace) {
            debridLoading = true
            debridError = null
            try {
                attempt { DebridRepository.library(prefs) }
                    .onSuccess { debrid = it; debridHealth.ok() }
                    .onFailure { debridError = friendly(it); debridHealth.fail() }
            } finally {
                debridLoading = false
            }
        }
    }

    /**
     * Scoreboards polled for whatever game is on screen, by league key. Kept
     * apart from [homeFixtures] so a league outside the home row still gets a
     * live scorebug.
     */
    var liveFixtures by mutableStateOf<Map<String, List<SportsFeed.Fixture>>>(emptyMap())
        private set

    /** Fresh scoreboard for one league; the last good result stays on failure. */
    suspend fun pollLeague(leagueKey: String) {
        val league = SportsEngine.league(leagueKey) ?: return
        val matches = attempt { SportsFeed.scores(league, force = true) }.getOrNull() ?: return
        liveFixtures = liveFixtures + (leagueKey to matches.map { SportsFeed.Fixture(league, it) })
    }

    private val homeLeagues = listOf("afl", "nrl", "epl", "ucl", "nba", "nfl", "mlb", "nhl")

    /**
     * Leagues the guide has on air now or in the next two days. Their
     * scoreboards are read too, so a guide card carries the real score
     * instead of falling back to the kick-off time.
     */
    private fun guideLeagues(now: Long = System.currentTimeMillis()): List<String> =
        sportsEvents
            .filter { it.program.stop > now - 6 * 3_600_000L && it.program.start < now + 48 * 3_600_000L }
            .sortedWith(compareByDescending<SportsEngine.Event> { it.info.live }.thenBy { it.program.start })
            .mapNotNull { it.info.leagueKey }
            .filter { SportsFeed.hasFeed(it) }
            .distinct()

    private var homeScoresAgain = false

    /**
     * One scoreboard request per league. A failed league is skipped, not retried.
     * A call made mid-load (say, the guide just landed) runs once more when it ends.
     */
    suspend fun loadHomeFixtures(force: Boolean = false) {
        if (homeScoresLoading) {
            homeScoresAgain = true
            return
        }
        homeScoresLoading = true
        try {
            do {
                homeScoresAgain = false
                loadHomeFixturesOnce(force)
            } while (homeScoresAgain)
        } finally {
            homeScoresLoading = false
        }
    }

    private suspend fun loadHomeFixturesOnce(force: Boolean) {
        val leagues = (homeLeagues + guideLeagues()).distinct()
            .take(24)
            .mapNotNull { SportsEngine.league(it) }
        val loaded = coroutineScope {
            leagues.map { league ->
                async {
                    attempt { SportsFeed.scores(league, force) }
                        .getOrDefault(emptyList<SportsFeed.Match>())
                        .map { match -> SportsFeed.Fixture(league, match) }
                }
            }.awaitAll().flatten()
        }
        if (loaded.isNotEmpty() || homeFixtures.isEmpty()) homeFixtures = loaded
    }

    suspend fun loadGuide(prefs: Prefs, iptvData: IptvData, channels: List<Channel>, force: Boolean = false) {
        val key = "${channels.size}|" +
            channels.take(40).joinToString("|") { it.id } + "|" +
            channels.takeLast(10).joinToString("|") { it.id } + "|" + prefs.epgUrls
        val fresh = !guideHealth.failing && guideHealth.lastOk > 0 &&
            System.currentTimeMillis() - guideHealth.lastOk < EpgRepository.REFRESH_INTERVAL_MS
        if (!force && key == guideKey && guide.isNotEmpty() && fresh) return
        // A new playlist or a forced reload replaces a load in flight; a
        // same-key background refresh yields to it.
        val replace = force || key != guideKey
        if (!replace && guideLane.busy) return
        guideLane.run(replace) {
            guideLoading = true
            guideError = null
            try {
                // The stored guide shows at once; the download (if one is due) runs behind it.
                if (guide.isEmpty() || key != guideKey) {
                    attempt { EpgRepository.load(context, prefs, iptvData, channels, network = false) }
                        .getOrNull()
                        ?.takeIf { cached -> cached.guides.any { it.programs.isNotEmpty() } }
                        ?.let { applyGuide(it, key) }
                }
                attempt { EpgRepository.load(context, prefs, iptvData, channels, force = force) }
                    .onSuccess { result ->
                        guideHealth.ok()
                        if (result != null) {
                            applyGuide(result, key)
                            if (result.guides.isNotEmpty() && result.guides.all { it.programs.isEmpty() }) {
                                guideError = "No guide data for this playlist."
                            }
                        }
                    }
                    .onFailure {
                        // A cancelled load (new playlist) is rethrown by attempt
                        // and never lands here, so it cannot mark the guide fresh.
                        guideHealth.fail()
                        if (guide.isEmpty()) guideError = friendly(it)
                    }
            } finally {
                guideLoading = false
            }
        }
    }

    private suspend fun applyGuide(result: EpgLoadResult, key: String) {
        // The guide's own channel name replaces the panel's copy, so the live
        // list reads like a channel list instead of a provider dump.
        val titles = result.titles
        val currentIptv = iptv
        // SportsEngine.events and channel renaming walk the whole guide/playlist;
        // run them off the frame thread so large guides never ANR the launcher.
        val (titled, events, updatedPair) = withContext(Dispatchers.Default) {
            val renamedGuide = result.guides.map { row -> row.copy(channel = row.channel.titled(titles[row.channel.id])) }
            val guideEvents = SportsEngine.events(renamedGuide)
            val updatedIptv = if (titles.isNotEmpty() && currentIptv != null) {
                currentIptv.copy(channels = currentIptv.channels.map { channel -> channel.titled(titles[channel.id]) })
            } else {
                null
            }
            val sp = updatedIptv?.let { Sports.channels(it) }
            Triple(renamedGuide, guideEvents, updatedIptv to sp)
        }
        guide = titled
        val (updatedIptv, sp) = updatedPair
        if (updatedIptv != null && iptv === currentIptv) {
            iptv = updatedIptv
            if (sp != null) sportsChannels = sp
        }
        epgMatches = result.matches
        epgSources = result.sources
        epgHealth = result.health
        epgIcons = result.icons
        sportsEvents = events
        guideKey = key
    }

    suspend fun loadApps() {
        if (apps.isNotEmpty()) return
        apps = attempt { AppsRepository.installed(context) }.getOrDefault(emptyList())
    }

    /** Re-reads the app list after an install, uninstall or update. Keeps the old list on failure. */
    suspend fun refreshApps() {
        attempt { AppsRepository.installed(context) }.onSuccess { apps = it }
    }

    suspend fun loadFree(prefs: Prefs, force: Boolean = false, replace: Boolean = false) {
        if (!force && freeTitles.isNotEmpty()) return
        freeLane.run(replace) {
            freeLoading = true
            freeError = null
            try {
                attempt { FreeCatalog.trending(prefs) }
                    .onSuccess { titles ->
                        // FreeCatalog answers an empty list when every mirror
                        // fails; keep the old row and retry on the backoff.
                        if (titles.isEmpty()) {
                            freeHealth.fail()
                            if (freeTitles.isEmpty()) freeError = "The free catalogue is unavailable. Try again shortly."
                        } else {
                            freeTitles = titles
                            freeHealth.ok()
                        }
                    }
                    .onFailure { freeError = friendly(it); freeHealth.fail() }
            } finally {
                freeLoading = false
            }
        }
    }

    /** One debrid key resolves every source; no per-addon setup. */
    suspend fun playDebrid(prefs: Prefs, title: FreeTitle) {
        debridResolving = title.title
        freeError = null
        try {
            attempt {
                val meta = title.toPlayRequest()
                // Zilean's DMM cache first, the torrent API's hash as fallback.
                val magnet = ScraperRepository.cachedMagnetFor(prefs, title.imdbId) ?: title.magnet
                val resolved = DebridRepository.resolveMagnet(prefs, magnet, title.title)
                play(
                    resolved.copy(
                        mediaKey = meta.mediaKey,
                        mediaType = meta.mediaType,
                        imdbId = meta.imdbId,
                        tmdbId = meta.tmdbId,
                        artUrl = meta.artUrl,
                        subtitle = "${resolved.subtitle} - ${meta.subtitle}",
                    )
                )
            }.onFailure { freeError = friendly(it) }
        } finally {
            debridResolving = null
        }
    }

    /** Streaming-platform behaviour: with one debrid key saved, start playing. */
    suspend fun autoplayDebrid(prefs: Prefs, force: Boolean = false) {
        if (autoplayAttempted && !force) return
        if (player != null || lastPlayed != null || prefs.hasOwnIptv || !prefs.hasDebrid) return
        autoplayAttempted = true
        if (freeTitles.isEmpty()) loadFree(prefs, true)
        val title = freeTitles.firstOrNull()
        if (title == null) {
            freeError = "Nothing to watch in the free catalogue."
            return
        }
        playDebrid(prefs, title)
    }

    var collections by mutableStateOf<List<CollectionRow>>(emptyList())
        private set
    var collectionsLoading by mutableStateOf(false)
        private set
    var collectionsError by mutableStateOf<String?>(null)
        private set

    suspend fun loadCollections(prefs: Prefs, force: Boolean = false) {
        if (!force && collections.isNotEmpty()) return
        collectionsLane.run(replace = force) {
            collectionsLoading = true
            collectionsError = null
            try {
                attempt { CollectionsRepository.build(prefs, debrid, iptv) }
                    .onSuccess { collections = it }
                    .onFailure { collectionsError = friendly(it) }
            } finally {
                collectionsLoading = false
            }
        }
    }

    // ---- YouTube: home, search and stream resolution ----

    var tubeRows by mutableStateOf<List<YouTubeRow>>(emptyList())
        private set
    var tubeHero by mutableStateOf<YouTubeVideo?>(null)
        private set
    var tubeLoading by mutableStateOf(false)
        private set
    var tubeError by mutableStateOf<String?>(null)
        private set

    /** The open YouTube page, or null when the home feed is showing. */
    var tubeView by mutableStateOf<TubePage?>(null)
        private set
    var tubePageLoading by mutableStateOf(false)
        private set
    var tubePageError by mutableStateOf<String?>(null)
        private set

    /** Title of the video being resolved, or null when nothing is opening. */
    var tubeResolving by mutableStateOf<String?>(null)
        private set
    var tubeNotice by mutableStateOf<String?>(null)
        private set

    /** True when a YouTube account is signed in on this box. */
    var tubeSignedIn by mutableStateOf(TubeSession.signedIn(context))
        private set

    /** The live device-code while signing in, or null when not signing in. */
    var tubeDevice by mutableStateOf<TubeAuth.DeviceCode?>(null)
        private set

    /** One-line status shown under the sign-in panel. */
    var tubeAuthStatus by mutableStateOf<String?>(null)
        private set

    private var tubeAuthToken = 0

    private var tubeNextPage by mutableStateOf<Page?>(null)
    private var tubePageToken = 0

    /** True when the open page has a cursor: MORE has something to load. */
    val tubeHasMore: Boolean get() = tubeNextPage != null

    /**
     * The pages that can still be shown: every page Back returns to, plus the
     * open one. Anything else has left the stack and is gone for good.
     */
    val tubeLivePages: List<TubePage>
        get() = buildList(tubeHistory.size + 1) {
            tubeHistory.forEach { add(it.page) }
            tubeView?.let { add(it) }
        }

    /** A page left behind, with its next-page token, so Back returns to it whole. */
    private data class TubeBackEntry(val page: TubePage, val next: Page?)

    /** Pages under the open page, newest last: Back shows the one that led here. */
    private val tubeHistory = ArrayDeque<TubeBackEntry>()

    /** Four rows in parallel; a dead tab only costs its own row. */
    suspend fun loadTube(force: Boolean = false) {
        if (!force && tubeRows.isNotEmpty()) return
        tubeLane.run(replace = force) { loadTubeRows() }
    }

    private suspend fun loadTubeRows() {
        tubeLoading = true
        tubeError = null
        try { attempt {
            coroutineScope {
                val feeds = listOf(
                    "Trending Now" to async {
                        attempt { YouTubeRepository.search("trending videos", 14) }.getOrDefault(emptyList())
                    },
                    "Music" to async {
                        attempt { YouTubeRepository.search("music videos", 14) }.getOrDefault(emptyList())
                    },
                    "Gaming" to async {
                        attempt { YouTubeRepository.kiosk("trending_gaming", 14) }.getOrDefault(emptyList())
                    },
                    "Live" to async {
                        attempt { YouTubeRepository.kiosk("live", 14) }.getOrDefault(emptyList())
                    },
                )
                feeds.map { (title, items) -> YouTubeRow(title, items.await()) }
            }
        }.onSuccess { rows ->
            val filled = rows.filter { it.items.isNotEmpty() }
            tubeRows = filled
            tubeHero = filled.firstOrNull()?.items?.firstOrNull { !it.live }
                ?: filled.firstOrNull()?.items?.firstOrNull()
            if (filled.isEmpty()) tubeError = "Nothing on YouTube right now. Try again shortly."
        }.onFailure { tubeError = friendly(it) }
        } finally {
            tubeLoading = false
        }
    }

    /**
     * Search field entry. A YouTube link or @handle opens its page; anything
     * else runs a search. Subscriptions and history need an account, so they
     * land on the sign-in note instead of silently failing.
     */
    suspend fun submitTubeQuery(raw: String) {
        val route = YouTubeRepository.route(raw)
        if (route != null) {
            if (route == TubeRoute.Unsupported) {
                // Rare pages (clips, hashtags) still work: hand them to the app.
                val target = if (raw.startsWith("http")) raw.trim() else "https://" + raw.trim()
                attempt { AppsRepository.openYouTube(context, target) }
                    .onFailure { tubeNotice = "Can't open this page in YouTube." }
            } else {
                followTube(route)
            }
            return
        }
        searchTube(raw)
    }

    /** Search opens as a page: videos, channels and playlists, with MORE paging. */
    suspend fun searchTube(query: String) {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) return
        openTubeSearchPage(cleaned, cleaned)
    }

    suspend fun openTubeSearchPage(query: String, title: String) {
        openTubeListing(TubeKind.SEARCH, title, query, query) { next ->
            YouTubeRepository.searchListing(query, next)
        }
    }

    suspend fun openTubeKiosk(id: String, title: String) {
        openTubeListing(TubeKind.KIOSK, title, "YouTube tab", id) { next ->
            YouTubeRepository.kioskListing(id)
        }
    }

    suspend fun openTubeSignIn() {
        tubePageToken++
        tubePageLoading = false
        tubePageError = null
        showTubePage(
            TubePage(
                kind = TubeKind.SIGN_IN,
                title = "Sign in",
                subtitle = "Link your YouTube account on this TV",
            ),
        )
    }

    /**
     * The subscriptions page. Works signed out: it merges the public upload
     * feeds of the channels followed on this box ([TubeSubs]). Signing in adds
     * account sync; the videos still come from the same feeds, so they play by
     * the ordinary path.
     */
    suspend fun openTubeSubscriptions() {
        val token = ++tubePageToken
        tubePageError = null
        tubePageLoading = true
        tubeSignedIn = TubeSession.signedIn(context)
        val subs = TubeSubs.all(context)
        val page = TubePage(
            kind = TubeKind.SUBSCRIPTIONS,
            title = "Subscriptions",
            subtitle = when {
                subs.isEmpty() -> "No channels yet"
                subs.size == 1 -> "1 channel"
                else -> "${subs.size} channels"
            },
        )
        showTubePage(page)
        try {
            attempt { TubeSubs.feed(context, force = true) }
                .onSuccess { videos ->
                    if (token != tubePageToken) return@onSuccess
                    tubeView = tubeView?.copy(items = videos.map { TubeItem.Video(it) })
                    if (videos.isEmpty()) {
                        tubePageError = if (subs.isEmpty()) {
                            "Subscribe to a channel to see its videos."
                        } else {
                            "Nothing new from your channels."
                        }
                    }
                }
                .onFailure { if (token == tubePageToken) tubePageError = friendly(it) }
        } finally {
            if (token == tubePageToken) tubePageLoading = false
        }
    }

    /**
     * Drives YouTube's TV device-code sign-in: fetches a code, shows it, then
     * polls until the viewer approves on their phone. On success the refresh
     * token is kept by [TubeSession] and the subscriptions page opens.
     */
    suspend fun startTubeSignIn() {
        val token = ++tubeAuthToken
        tubeAuthStatus = "Connecting to YouTube..."
        tubeDevice = null
        val code = attempt { TubeAuth.beginLogin() }.getOrNull()
        if (token != tubeAuthToken) return
        if (code == null) {
            tubeAuthStatus = "YouTube sign-in didn't start. Check your connection and try again."
            return
        }
        tubeDevice = code
        tubeAuthStatus = "On your phone, open ${code.verifyUrl} and enter ${code.userCode} - or scan the code."
        val deadline = System.currentTimeMillis() + code.expiresInSec * 1000L
        var interval = code.intervalSec
        while (System.currentTimeMillis() < deadline) {
            delay(interval * 1000L)
            if (token != tubeAuthToken) return
            when (val poll = TubeAuth.pollLogin(code.deviceCode)) {
                is TubeAuth.LoginPoll.Granted -> {
                    TubeSession.granted(context, poll.refreshToken)
                    if (token != tubeAuthToken) return
                    tubeSignedIn = true
                    tubeDevice = null
                    tubeAuthStatus = null
                    openTubeSubscriptions()
                    return
                }
                TubeAuth.LoginPoll.Pending -> {}
                TubeAuth.LoginPoll.SlowDown -> interval += 5
                TubeAuth.LoginPoll.Denied -> {
                    tubeDevice = null
                    tubeAuthStatus = "Sign-in was declined on the other device. Try again."
                    return
                }
                TubeAuth.LoginPoll.NoClient -> {
                    tubeDevice = null
                    tubeAuthStatus = "YouTube sign-in is unavailable. Try again later."
                    return
                }
                TubeAuth.LoginPoll.Rejected -> {
                    tubeDevice = null
                    tubeAuthStatus = "YouTube didn't accept the code. Start sign-in again."
                    return
                }
                TubeAuth.LoginPoll.Retry -> {}
            }
        }
        if (token == tubeAuthToken) {
            tubeDevice = null
            tubeAuthStatus = "The sign-in code expired. Start sign-in again."
        }
    }

    fun cancelTubeSignIn() {
        tubeAuthToken++
        tubeDevice = null
        tubeAuthStatus = null
    }

    fun signOutTube() {
        TubeSession.signOut(context)
        tubeSignedIn = false
        tubeAuthToken++
        tubeDevice = null
        tubeAuthStatus = null
    }

    fun isTubeSubscribed(channelId: String): Boolean =
        channelId.isNotBlank() && TubeSubs.isSubscribed(context, channelId)

    /**
     * Follows or unfollows the channel on the current page: always saved on the
     * box, and mirrored to the signed-in account when there is one. Returns the
     * new followed state.
     */
    suspend fun toggleTubeSubscription(): Boolean {
        val view = tubeView ?: return false
        val id = view.channelId.takeIf { it.isNotBlank() } ?: return false
        val nowFollowing = TubeSubs.toggle(context, TubeSub(id, view.title, view.channelAvatar))
        if (TubeSession.signedIn(context)) {
            attempt {
                if (nowFollowing) TubeAccount.subscribe(context, id)
                else TubeAccount.unsubscribe(context, id)
            }
        }
        return nowFollowing
    }

    suspend fun followTube(route: TubeRoute): Boolean = when (route) {
        is TubeRoute.Watch -> {
            playTubeId(route.videoId)
            true
        }
        is TubeRoute.Search -> {
            searchTube(route.query)
            true
        }
        is TubeRoute.Trending -> {
            openTubeSearchPage("trending videos", route.title)
            true
        }
        is TubeRoute.Channel -> {
            openTubeChannel(route.url)
            true
        }
        is TubeRoute.Playlist -> {
            openTubePlaylist(route.url)
            true
        }
        is TubeRoute.Kiosk -> {
            openTubeKiosk(route.id, route.title)
            true
        }
        TubeRoute.SignIn -> {
            openTubeSignIn()
            true
        }
        TubeRoute.Unsupported -> false
    }

    /**
     * Back one level: the page that opened this one, or the home feed when
     * this page came straight from it.
     */
    fun closeTubePage(): Boolean {
        if (tubeView == null) return false
        tubePageToken++
        tubePageLoading = false
        tubePageError = null
        val previous = tubeHistory.removeLastOrNull()
        // The items, the scroll and the next-page token all come back, so the
        // page looks exactly as it did when the viewer left it, MORE included.
        tubeView = previous?.page
        tubeNextPage = previous?.next
        return true
    }

    /**
     * Shows [next] and remembers the page it came from, so Back steps one level
     * up (search -> channel -> search, channel -> playlist -> channel). A reload
     * of the same page, which "try again" does, replaces it and adds nothing.
     */
    private fun showTubePage(next: TubePage) {
        val current = tubeView
        if (current != null && (current.kind != next.kind || current.key != next.key)) {
            tubeHistory.addLast(TubeBackEntry(current, tubeNextPage))
        }
        tubeNextPage = null
        tubeView = next
    }

    private suspend fun openTubeListing(
        kind: TubeKind,
        title: String,
        subtitle: String,
        key: String,
        load: suspend (Page?) -> TubeListing,
    ) {
        val token = ++tubePageToken
        tubePageError = null
        tubePageLoading = true
        showTubePage(TubePage(kind = kind, title = title, subtitle = subtitle, key = key))
        try {
            attempt { load(null) }
                .onSuccess { listing ->
                    if (token != tubePageToken) return@onSuccess
                    tubeNextPage = listing.next
                    tubeView = tubeView?.copy(items = dedupTubeItems(listing.items), hasMore = listing.next != null)
                    if (listing.items.isEmpty()) tubePageError = "Nothing on this page."
                }
                .onFailure { if (token == tubePageToken) tubePageError = friendly(it) }
        } finally {
            if (token == tubePageToken) tubePageLoading = false
        }
    }

    suspend fun openTubeChannel(url: String) {
        val token = ++tubePageToken
        tubePageError = null
        tubePageLoading = true
        showTubePage(TubePage(kind = TubeKind.CHANNEL, title = "Channel", key = url))
        try {
            attempt {
                val head = YouTubeRepository.channelHead(url)
                val active = head.tabs.firstOrNull { it.label == "Videos" }
                    ?: head.tabs.firstOrNull()
                    ?: error("This channel has no public tabs.")
                Triple(head, active, YouTubeRepository.channelListing(url, active.label, null))
            }.onSuccess { (head, active, listing) ->
                if (token != tubePageToken) return@onSuccess
                tubeNextPage = listing.next
                tubeView = TubePage(
                    kind = TubeKind.CHANNEL,
                    title = head.name,
                    subtitle = subscriberLabel(head.subscribers),
                    key = url,
                    tabs = head.tabs,
                    activeTab = active.url,
                    items = dedupTubeItems(listing.items),
                    hasMore = listing.next != null,
                    channelId = head.id,
                    channelAvatar = head.avatar,
                )
                if (listing.items.isEmpty()) tubePageError = "No videos on this channel."
            }.onFailure { if (token == tubePageToken) tubePageError = friendly(it) }
        } finally {
            if (token == tubePageToken) tubePageLoading = false
        }
    }

    suspend fun openTubeTab(tab: TubeTab) {
        val view = tubeView ?: return
        if (view.activeTab == tab.url) return
        val token = ++tubePageToken
        tubeNextPage = null
        tubePageError = null
        tubePageLoading = true
        try {
            attempt { YouTubeRepository.channelListing(view.key, tab.label, null) }
                .onSuccess { listing ->
                    if (token != tubePageToken) return@onSuccess
                    tubeNextPage = listing.next
                    tubeView = view.copy(
                        activeTab = tab.url,
                        items = dedupTubeItems(listing.items),
                        hasMore = listing.next != null,
                    )
                    if (listing.items.isEmpty()) tubePageError = "Nothing in this tab."
                }
                .onFailure { if (token == tubePageToken) tubePageError = friendly(it) }
        } finally {
            if (token == tubePageToken) tubePageLoading = false
        }
    }

    suspend fun openTubePlaylist(url: String) {
        val token = ++tubePageToken
        tubePageError = null
        tubePageLoading = true
        showTubePage(TubePage(kind = TubeKind.PLAYLIST, title = "Playlist", key = url))
        try {
            attempt { YouTubeRepository.playlistHead(url) }
                .onSuccess { head ->
                    if (token != tubePageToken) return@onSuccess
                    tubeNextPage = head.listing.next
                    tubeView = TubePage(
                        kind = TubeKind.PLAYLIST,
                        title = head.title,
                        subtitle = buildString {
                            if (head.count > 0) append("${head.count} videos")
                            if (head.channel.isNotBlank()) {
                                if (isNotEmpty()) append(" - ")
                                append(head.channel)
                            }
                        },
                        key = url,
                        items = dedupTubeItems(head.listing.items),
                        hasMore = head.listing.next != null,
                    )
                    if (head.listing.items.isEmpty()) tubePageError = "No videos in this playlist."
                }
                .onFailure { if (token == tubePageToken) tubePageError = friendly(it) }
        } finally {
            if (token == tubePageToken) tubePageLoading = false
        }
    }

    suspend fun moreTube() {
        val view = tubeView ?: return
        val next = tubeNextPage ?: return
        if (tubePageLoading) return
        val token = tubePageToken
        tubePageLoading = true
        tubePageError = null
        try {
            attempt {
                when (view.kind) {
                    TubeKind.SEARCH, TubeKind.TRENDING -> YouTubeRepository.searchListing(view.key, next)
                    TubeKind.CHANNEL -> YouTubeRepository.channelListing(
                        view.key,
                        view.tabs.firstOrNull { it.url == view.activeTab }?.label,
                        next,
                    )
                    TubeKind.PLAYLIST -> YouTubeRepository.playlistListing(view.key, next)
                    TubeKind.KIOSK, TubeKind.SIGN_IN, TubeKind.SUBSCRIPTIONS -> TubeListing(emptyList())
                }
            }.onSuccess { listing ->
                if (token != tubePageToken) return@onSuccess
                tubeNextPage = listing.next
                tubeView = view.copy(
                    items = dedupTubeItems(view.items + listing.items),
                    hasMore = listing.next != null,
                )
            }.onFailure { if (token == tubePageToken) tubePageError = friendly(it) }
        } finally {
            if (token == tubePageToken) tubePageLoading = false
        }
    }

    private fun dedupTubeItems(items: List<TubeItem>): List<TubeItem> = items.distinctBy {
        when (it) {
            is TubeItem.Video -> "v:${it.video.videoId}"
            is TubeItem.Shelf -> "s:${it.url}"
        }
    }

    fun dismissTubeNotice() {
        tubeNotice = null
    }

    /** Re-resolves spent on the video now playing; a fresh play starts at zero. */
    private var tubeRecoverKey: String? = null
    private var tubeRecoveries = 0

    /**
     * A YouTube stream died mid-play (a 403 from poToken enforcement, or a link
     * that expired during a long pause). Resolve the same video again and carry
     * on from [positionMs], all in-app. Gives up after [TUBE_RECOVERIES] tries
     * per video so a hard block ends in the player's error, not a loop.
     */
    private suspend fun recoverTube(playing: PlayRequest, positionMs: Long): Boolean {
        val key = playing.mediaKey ?: return false
        val id = key.removePrefix("yt:")
        if (key != tubeRecoverKey) {
            tubeRecoverKey = key
            tubeRecoveries = 0
        }
        if (tubeRecoveries >= TUBE_RECOVERIES) {
            playerNotice = "YouTube can't play this video right now. Try again in a few minutes."
            return false
        }
        tubeRecoveries++
        playerNotice = "Reconnecting to YouTube..."
        val video = YouTubeVideo(id, playing.title, "", playing.artUrl, 0, 0, "", playing.isLive)
        val provider = TubePoToken.fromUrl(store?.current?.tubePoTokenUrl)
        return attempt { YouTubeRepository.playRequest(video, provider) }
            .onSuccess { fresh ->
                // The player is still on this video: the viewer has not moved on.
                if (player?.mediaKey == key) {
                    val start = if (fresh.isLive) 0L else positionMs
                    play(fresh.copy(startPositionMs = start), queue)
                }
            }
            .onFailure { playerNotice = "Reconnect failed. " + friendly(it) }
            .isSuccess
    }

    /** Resolution happens first; the player only opens with a playable URL. */
    suspend fun playTube(video: YouTubeVideo) {
        if (tubeResolving != null) return
        tubeResolving = video.title.ifBlank { "YouTube video" }
        tubeNotice = null
        tubeRecoverKey = null
        try {
            val provider = TubePoToken.fromUrl(store?.current?.tubePoTokenUrl)
            attempt { YouTubeRepository.playRequest(video, provider) }
                .onSuccess { play(it) }
                .onFailure { e ->
                    tubeNotice = if (e is TubePlayException) friendly(e) else "This video didn't play. " + friendly(e)
                }
        } finally {
            tubeResolving = null
        }
    }

    suspend fun playTubeId(videoId: String) {
        playTube(YouTubeVideo(videoId, "", "", null, 0, 0, "", false))
    }

    /**
     * One-press play for WATCH: takes the best cached Debrid release, ranks it
     * by resolution and release quality, resolves it, then opens the player.
     * A series asks the addons for `tt...:season:episode`, so a pack can report
     * the right file; the resolve step then picks that file by name.
     * Returns a plain error message, or null when playback starts.
     */
    suspend fun playCatalog(
        prefs: Prefs,
        title: CatalogTitle,
        season: Int? = null,
        episode: Int? = null,
    ): String? {
        if (!prefs.hasDebrid) return "Add a TorBox, Real-Debrid or Premiumize key in Options."
        if (debridResolving != null) return "A stream is already loading."
        val seasonNo = if (title.isSeries) (season ?: 1).coerceAtLeast(1) else null
        val episodeNo = if (title.isSeries) (episode ?: 1).coerceAtLeast(1) else null
        debridResolving = title.name
        android.util.Log.i("Playback", "start ${title.name} id=${title.id} S=$seasonNo E=$episodeNo")
        return try {
            val type = if (title.isSeries) "series" else "movie"
            val streams = if (seasonNo != null && episodeNo != null) {
                ScraperRepository.streamsForEpisode(prefs, title.id, seasonNo, episodeNo)
            } else {
                ScraperRepository.streamsForQuery(prefs, title.id.ifBlank { title.name }, type)
            }
            val candidates = streams
                .filter { !it.isCameraRelease() && it.isEnglishFriendly() }
                .filter { it.infoHash != null || it.url.startsWith("http") }
                .filter { namesEpisode(it, seasonNo, episodeNo) }
            // TorBox has a real cache check; Real-Debrid does not. One batch
            // call turns guessed flags into provider truth before any add.
            val cachedHashes = if ((prefs.tbKey.isNotBlank() || prefs.pmKey.isNotBlank()) && prefs.rdKey.isBlank()) {
                attempt {
                    DebridRepository.cachedHashes(prefs, candidates.mapNotNull { it.infoHash })
                }.getOrNull()
            } else null
            val ranked = if (cachedHashes == null) {
                candidates
            } else {
                candidates.map { stream ->
                    if (stream.cached) stream
                    else stream.copy(cached = normalizeHash(stream.infoHash)?.let { it in cachedHashes } == true)
                }
            }
            val ordered = ranked
                .filter { it.infoHash != null || it.url.startsWith("http") }
                .sortedWith(
                    compareByDescending<ScrapedStream> { it.cached }
                        .thenByDescending { it.playabilityRank() }
                        .thenByDescending { it.resolutionRank() }
                        .thenByDescending { it.qualityRank() }
                        .thenByDescending { if (namesOneEpisode(it)) 1 else 0 }
                        .thenByDescending { it.relevance },
                )
            if (ordered.isEmpty()) {
                return "No sources for ${title.name}. Choose one in SOURCES."
            }
            lastSources = ordered
            lastSourcesTitle = title.name
            sourceSession = SourceSession(title, seasonNo, episodeNo, ordered)
            android.util.Log.i("Playback", "sources=${ordered.size} first=${ordered.first().title}")
            return tryFrom(prefs, 0)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            android.util.Log.w("Playback", "fail ${error.message}")
            friendly(error)
        } finally {
            debridResolving = null
            debridCaching = false
        }
    }

    /** One kept link per release, so the next source has its own entry. */
    private fun linkKey(session: SourceSession, stream: ScrapedStream): String =
        episodeKey(session.title, session.season, session.episode) + "|" + stream.identity

    private fun episodeKey(title: CatalogTitle, season: Int?, episode: Int?): String {
        // A title with no IMDb id (a keyless Cinemeta title) still needs a key of
        // its own, or every such title shares one resume point (H18).
        val base = title.id.takeIf { it.isNotBlank() }?.let { "imdb:$it" }
            ?: "name:${title.type}:${title.name.trim().lowercase(java.util.Locale.US)}"
        return if (season != null && episode != null) "$base:S${season}E$episode" else base
    }

    /** A release that names a different episode must never play for this one. */
    private fun namesEpisode(stream: ScrapedStream, season: Int?, episode: Int?): Boolean {
        if (season == null || episode == null) return true
        val named = PlaybackMeta.episodeOf(stream.filename ?: stream.title) ?: return true
        return named.first == season && named.second == episode
    }

    /** A single-episode release is a safer pick than a whole pack. */
    private fun namesOneEpisode(stream: ScrapedStream): Boolean =
        PlaybackMeta.episodeOf(stream.filename ?: stream.title) != null

    /** The last two live channels, kept across restarts for resume and the Last button. */
    private val zap = context.getSharedPreferences(Profiles.ZAP, Context.MODE_PRIVATE).also { prefs ->
        // Before profiles the history had no owner: it belongs to Main.
        prefs.getString("last", null)?.let { old ->
            prefs.edit().putString("last:${Profiles.MAIN}", old)
                .putString("previous:${Profiles.MAIN}", prefs.getString("previous", null))
                .remove("last").remove("previous").apply()
        }
    }
    var profile by mutableStateOf(Profiles.current(context))
        private set
    var lastLiveChannelId by mutableStateOf(zap.getString("last:${profile.id}", null))
        private set
    var previousLiveChannelId by mutableStateOf(zap.getString("previous:${profile.id}", null))
        private set

    /** Favourite live channels of the active profile. */
    var favouriteChannels by mutableStateOf(Profiles.favourites(context))
        private set

    fun toggleFavourite(channelId: String): Boolean {
        val next = favouriteChannels.toMutableSet()
        val added = next.add(channelId)
        if (!added) next.remove(channelId)
        Profiles.setFavourites(context, next)
        favouriteChannels = next
        return added
    }

    val reminders = ReminderStore(context)

    /** A reminder whose programme is starting, shown as a banner until handled. */
    var dueReminder by mutableStateOf<Reminder?>(null)
        private set

    /** Called on a timer: surfaces the next reminder that has come due. */
    fun checkReminders(now: Long = System.currentTimeMillis()) {
        if (dueReminder != null) return
        val next = reminders.due(now).firstOrNull() ?: return
        // A reminder fires once: it leaves the list as it is shown.
        reminders.remove(next)
        // Already watching that channel: nothing to say.
        if (player?.channelId == next.channelId) return
        dueReminder = next
    }

    fun dismissReminder() {
        dueReminder = null
    }

    fun switchProfile(id: String) {
        Profiles.setActive(context, id)
        profile = Profiles.current(context)
        lastLiveChannelId = zap.getString("last:${profile.id}", null)
        previousLiveChannelId = zap.getString("previous:${profile.id}", null)
        favouriteChannels = Profiles.favourites(context)
        dueReminder = null
        reminders.version.value++
    }

    /** Channel ids on the multiview wall, in tile order. */
    var multiview by mutableStateOf<List<String>>(emptyList())
        private set
    var multiviewOpen by mutableStateOf(false)

    /**
     * Streams the account can open at once: the viewer's setting first, then
     * the count Xtream reports, then four when neither says.
     */
    val connectionLimit: Int
        get() {
            val chosen = store?.current?.streamLimit ?: 0
            if (chosen > 0) return chosen
            val reported = iptv?.maxConnections ?: 0
            return if (reported > 0) reported else MULTIVIEW_MAX
        }

    /**
     * Tiles the account can feed: one stream per tile, never more than four.
     * The full player is closed while the wall is up, so all connections are free.
     */
    val multiviewLimit: Int
        get() = connectionLimit.coerceIn(1, MULTIVIEW_MAX)

    /** Adds or removes a channel. Returns false when the wall is already full. */
    fun toggleMultiview(channelId: String): Boolean {
        if (channelId in multiview) {
            multiview = multiview - channelId
            return true
        }
        if (multiview.size >= multiviewLimit) return false
        multiview = multiview + channelId
        return true
    }

    fun openMultiview() {
        // A limit lowered since the wall was filled drops the extra tiles.
        if (multiview.size > multiviewLimit) multiview = multiview.take(multiviewLimit)
        if (multiview.isEmpty()) return
        // One connection per tile: the full player gives its stream back first.
        player = null
        multiviewOpen = true
    }

    /** Re-reads profile data after an import from another box. */
    fun reloadProfiles() = switchProfile(Profiles.activeId(context))

    /** The channel watched before the current one, ready to play. */
    fun previousChannelRequest(): PlayRequest? = channelRequest(previousLiveChannelId)

    /** The channel watched most recently, ready to play. */
    fun lastChannelRequest(): PlayRequest? = channelRequest(lastLiveChannelId)

    private fun channelRequest(id: String?): PlayRequest? = channel(id)?.toPlayRequest()

    fun channel(id: String?): Channel? {
        if (id == null) return null
        val channels = iptv?.channels ?: return null
        // A merged row answers for every copy folded into it.
        return channels.firstOrNull { it.id == id }
            ?: channels.firstOrNull { row -> row.variants.any { it.id == id } }
    }

    /** Whether live [channelId] can resume from the archive after a pause. */
    fun canTimeshift(channelId: String?): Boolean = channel(channelId)?.canTimeshift == true

    /** Resume live [channelId] from [fromMs] out of the archive. False when it cannot. */
    fun timeshift(channelId: String?, fromMs: Long): Boolean {
        val request = channel(channelId)?.timeshiftRequest(fromMs) ?: return false
        play(request)
        return true
    }

    /** Leave archive playback for the live channel. */
    fun goLive(channelId: String?) {
        channel(channelId)?.toPlayRequest()?.let { play(it) }
    }

    /** A portal link is a network call, so it runs off the screens' own thread. */
    private val linkScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var stalkerResolveJob: kotlinx.coroutines.Job? = null

    /** Cancels background work owned by this state holder. */
    fun release() {
        linkScope.cancel()
        refreshScope.cancel()
    }

    fun play(request: PlayRequest, upcoming: List<PlayRequest> = emptyList()) {
        // A Stalker channel carries a portal command, not an address yet.
        if (request.url.startsWith(Stalker.MARK)) {
            stalkerResolveJob?.cancel()
            stalkerResolveJob = linkScope.launch {
                val prefs = store?.current
                val link = if (prefs == null) null else Stalker.resolve(prefs, request.url)
                withContext(Dispatchers.Main) {
                    if (link == null) {
                        playerNotice = "The portal gave no play address. Check the MAC address and try again."
                    } else {
                        play(request.copy(url = link), upcoming)
                    }
                }
            }
            return
        }
        stalkerResolveJob?.cancel()
        val channelId = request.channelId
        if (request.isLive && channelId != null && channelId != lastLiveChannelId) {
            previousLiveChannelId = lastLiveChannelId
            lastLiveChannelId = channelId
            zap.edit()
                .putString("last:${profile.id}", channelId)
                .putString("previous:${profile.id}", previousLiveChannelId)
                .apply()
        }
        lastPlayed = request
        // Full screen takes over from the wall and its connections.
        multiviewOpen = false
        queue = upcoming
        player = request
        pendingNext = null
        // A new play must not sit behind the old source list.
        sourcesOpen = false
    }

    fun playNext() {
        val next = queue.firstOrNull() ?: return
        queue = queue.drop(1)
        player = next
    }

    /**
     * Player UP NEXT: take the queued request, or resolve the following episode
     * of the show now playing. Returns an error message, or null on success.
     */
    suspend fun playNextEpisode(prefs: Prefs): String? {
        if (queue.isNotEmpty()) {
            playNext()
            return null
        }
        val next = pendingNext ?: return "No next episode."
        pendingNext = null
        // pendingNext already holds the requested next episode (season, episodeNo + 1).
        // Verify against the catalog: if that exact episode exists, play it; otherwise
        // look up the previous episode we just watched to roll over to the next season or end.
        val all = attempt { CatalogRepository.episodes(next.title.id) }.getOrDefault(emptyList())
        val target = if (all.isNotEmpty()) {
            all.firstOrNull { it.season == next.season && it.episode == next.episode }
                ?: run {
                    val prevIdx = all.indexOfFirst { it.season == next.season && it.episode == next.episode - 1 }
                    if (prevIdx >= 0) {
                        all.getOrNull(prevIdx + 1) ?: run {
                            playerNotice = "That's the final episode of ${next.title.name}."
                            return playerNotice
                        }
                    } else {
                        null
                    }
                }
        } else null
        val season = target?.season ?: next.season
        val episode = target?.episode ?: next.episode
        val error = playCatalog(prefs, next.title, season, episode)
        if (error != null) {
            // Put it back so the viewer can try again from the same card.
            pendingNext = next
            playerNotice = error
        }
        return error
    }

    fun clearPlayerNotice() {
        playerNotice = null
    }

    fun closePlayer() {
        player = null
    }

    /**
     * Back from the player opens the ranked source list, one press away.
     * False when the current play has no list (a channel, YouTube, a file).
     */
    fun openSources(): Boolean {
        val session = sourceSession
        if (session == null) {
            android.util.Log.i("PlaybackNav", "no session")
            return false
        }
        val current = player
        if (current == null) {
            android.util.Log.i("PlaybackNav", "no player")
            return false
        }
        if (session.lastUrl == null || current.url != session.lastUrl) {
            android.util.Log.i("PlaybackNav", "url changed")
            return false
        }
        if (lastSources.isEmpty()) {
            android.util.Log.i("PlaybackNav", "empty list")
            return false
        }
        android.util.Log.i("PlaybackNav", "open ${lastSources.size}")
        sourcesOpen = true
        return true
    }

    fun closeSources() {
        sourcesOpen = false
    }

    /** Play one row of the Back source list. Null means playback started. */
    suspend fun playSourceAt(prefs: Prefs, index: Int): String? {
        val session = sourceSession ?: return "Choose a title first."
        if (index !in session.sources.indices) return "That source is no longer available."
        if (debridResolving != null) return "A stream is already loading."
        debridResolving = session.title.name
        val error = try {
            session.index = index
            session.refreshed = false
            attempt { playStream(prefs, session, session.sources[index]) }
                .getOrElse { friendly(it) }
        } finally {
            debridResolving = null
            debridCaching = false
        }
        if (error == null) sourcesOpen = false
        return error
    }

    /**
     * The player failed. A 401/403/410 means the CDN link expired, so resolve
     * the same source again once; anything else moves to the next ranked
     * source. Returns true when a new stream started.
     */
    suspend fun handleStreamFailure(prefs: Prefs, expired: Boolean, positionMs: Long = 0L): Boolean {
        val playing = player ?: return false
        // YouTube has no source list: the same video is resolved again instead.
        if (playing.mediaKey?.startsWith("yt:") == true) return recoverTube(playing, positionMs)
        val session = sourceSession ?: return false
        if (session.lastUrl == null || playing.url != session.lastUrl) return false
        if (debridResolving != null) return false
        debridResolving = session.title.name
        return try {
            if (expired && !session.refreshed) {
                session.refreshed = true
                // The CDN refused this link: drop it before asking again.
                session.sources.getOrNull(session.index)?.let {
                    withContext(Dispatchers.IO) { links.forget(linkKey(session, it)) }
                }
                val again = attempt { playStream(prefs, session, session.sources[session.index]) }
                    .getOrElse { friendly(it) }
                if (again == null) return true
                android.util.Log.i("Playback", "refresh failed: $again")
            }
            val next = tryFrom(prefs, session.index + 1)
            if (next != null) {
                android.util.Log.i("Playback", "failover exhausted: $next")
                playerNotice = "No working source found automatically."
            }
            next == null
        } finally {
            debridResolving = null
            debridCaching = false
        }
    }

    /** Try ranked sources in order automatically, at most [limit] attempts per failure. */
    private suspend fun tryFrom(prefs: Prefs, from: Int, limit: Int = 10): String? {
        val session = sourceSession ?: return "No sources found."
        var index = from
        var used = 0
        var last = "No source worked."
        while (index < session.sources.size && used < limit) {
            used++
            session.index = index
            session.refreshed = false
            val error = attempt { playStream(prefs, session, session.sources[index]) }
                .getOrElse { friendly(it) }
            if (error == null) return null
            last = error
            android.util.Log.i("Playback", "source $index failed: $error")
            index++
        }
        return last
    }

    /** Resolve one ranked stream and open the player. Null means it played. */
    private suspend fun playStream(
        prefs: Prefs,
        session: SourceSession,
        stream: ScrapedStream,
    ): String? {
        val title = session.title
        val seasonNo = session.season
        val episodeNo = session.episode
        val hash = stream.infoHash?.takeIf { it.isNotBlank() }
        val request = if (hash == null) {
            // Addon resolver link: the addon turns its own config into a CDN
            // address, so play it as-is and touch no debrid key.
            PlayRequest(
                title = title.name,
                subtitle = "${stream.addon} - ${stream.title.take(48)}",
                url = stream.url,
                mediaKey = episodeKey(title, seasonNo, episodeNo),
                mediaType = if (title.isSeries) "show" else "movie",
                imdbId = title.id.takeIf { it.isNotBlank() },
                season = seasonNo,
                episode = episodeNo,
                artUrl = title.background ?: title.poster,
            )
        } else {
            val key = linkKey(session, stream)
            val kept = links.get(key)
            val resolved = if (kept != null) {
                PlayRequest(
                    title = stream.title,
                    subtitle = "KEPT LINK",
                    url = kept.url,
                    headers = kept.headers,
                )
            } else {
                debridCaching = !stream.cached
                val magnet = stream.url.takeIf { it.startsWith("magnet:") }
                    ?: "magnet:?xt=urn:btih:$hash"
                val fresh = DebridRepository.resolveMagnet(
                    prefs = prefs,
                    magnet = magnet,
                    title = title.name,
                    season = seasonNo,
                    episode = episodeNo,
                    fileIdx = stream.fileIdx,
                    filename = stream.filename,
                    infoHash = stream.infoHash,
                )
                links.put(key, fresh.url, fresh.headers)
                fresh
            }
            resolved.copy(
                title = title.name,
                subtitle = if (seasonNo != null && episodeNo != null) {
                    "${resolved.subtitle} - S${seasonNo}E${episodeNo}"
                } else resolved.subtitle,
                mediaKey = episodeKey(title, seasonNo, episodeNo),
                mediaType = if (title.isSeries) "show" else "movie",
                imdbId = title.id.takeIf { it.isNotBlank() },
                season = seasonNo,
                episode = episodeNo,
                artUrl = title.background ?: title.poster,
            )
        }
        session.lastUrl = request.url
        play(request)
        pendingNext = if (seasonNo != null && episodeNo != null) {
            EpisodeRef(title, seasonNo, episodeNo + 1)
        } else {
            null
        }
        return null
    }

    private fun friendly(error: Throwable): String {
        if (error is org.schabi.newpipe.extractor.exceptions.ReCaptchaException) {
            return "YouTube is limiting requests right now. Try again in a few minutes."
        }
        return viewerErrorMessage(error)
    }
}

/** Four 1080p decodes is what the Shield handles comfortably. */
private const val MULTIVIEW_MAX = 4

/** In-app re-resolves per YouTube video before the player shows its error. */
private const val TUBE_RECOVERIES = 3
