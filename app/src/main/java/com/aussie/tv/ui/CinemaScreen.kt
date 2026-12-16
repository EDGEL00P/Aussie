package com.aussie.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aussie.tv.R
import com.aussie.tv.data.AppState
import com.aussie.tv.data.Channel
import com.aussie.tv.data.DebridFile
import com.aussie.tv.data.DebridItem
import com.aussie.tv.data.DebridRepository
import com.aussie.tv.data.MediaKeys
import com.aussie.tv.data.MetadataRepository
import com.aussie.tv.data.OnDemandRepository
import com.aussie.tv.data.OnDemandStore
import com.aussie.tv.data.PlayRequest
import com.aussie.tv.data.PlaybackMeta
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import com.aussie.tv.data.AppleTrailers
import com.aussie.tv.data.PlaybackStore
import com.aussie.tv.data.PlaylistMatch
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.SeriesEpisode
import com.aussie.tv.data.SeriesShow
import com.aussie.tv.data.TmdbCard
import com.aussie.tv.data.TmdbEpisode
import com.aussie.tv.data.TmdbFull
import com.aussie.tv.data.attempt
import com.aussie.tv.data.bytesLabel
import com.aussie.tv.data.toPlayRequest
import kotlinx.coroutines.launch

@Composable
fun CinemaScreen(
    state: AppState,
    prefs: Prefs,
    onTab: (Tab) -> Unit,
    onPlay: (PlayRequest) -> Unit,
    modifier: Modifier = Modifier,
    initialFinderQuery: String? = null,
    /** "tm:movie:123" / "tm:tv:456": opens that title's detail, e.g. from Home's continue row. */
    initialTmdbKey: String? = null,
    /** A collection key from Home's categories dropdown: opens its full grid. */
    initialShelfKey: String? = null,
    /** Back from a list that Home opened returns to Home in one press. */
    onBackHome: () -> Unit = {},
    onSeedConsumed: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var detail by remember { mutableStateOf<DebridItem?>(null) }
    var files by remember { mutableStateOf<List<DebridFile>>(emptyList()) }
    var filesLoading by remember { mutableStateOf(false) }
    var filesError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var fileJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var finderOpen by remember { mutableStateOf(false) }
    var finderQuery by remember { mutableStateOf("") }
    var finderType by remember { mutableStateOf("movie") }
    var finderSeason by remember { mutableIntStateOf(1) }
    var finderEpisode by remember { mutableIntStateOf(1) }

    // The collections toggle and the rows it controls: load when on, clear when off.
    LaunchedEffect(prefs.collectionsEnabled, prefs.hasMetadata, prefs.hasTrakt, state.debrid.size, state.iptv?.channels?.size) {
        // A key or library change replaces the old rows; the first load does not need force.
        state.loadCollections(prefs, force = state.collections.isNotEmpty())
    }

    // These are captured here because playTrailer runs outside composition.
    val noTrailerTemplate = stringResource(R.string.od_no_trailer)
    val trailerTitleTemplate = stringResource(R.string.cinema_title_trailer)
    val trailerBadge = stringResource(R.string.cinema_badge_trailer)

    fun playTrailer(spec: String) {
        scope.launch {
            if (spec.startsWith("apple:")) {
                val payload = spec.removePrefix("apple:")
                val title = payload.substringBefore('|')
                val year = payload.substringAfter('|', "").toIntOrNull()
                val preview = attempt { AppleTrailers.previewFor(title, year) }.getOrNull()
                if (preview != null) {
                    onPlay(
                        PlayRequest(
                            title = trailerTitleTemplate.format(title),
                            subtitle = trailerBadge,
                            url = preview,
                            mediaType = "video",
                            transient = true,
                        ),
                    )
                } else {
                    message = noTrailerTemplate.format(title)
                }
            } else {
                val error = state.playTubeId(spec, transient = true)
                if (error != null) message = error
            }
        }
    }


    // Universal search can deep-link into the finder.
    LaunchedEffect(initialFinderQuery) {
        if (!initialFinderQuery.isNullOrBlank()) {
            finderQuery = initialFinderQuery
            finderOpen = true
            onSeedConsumed()
        }
    }

    val context = LocalContext.current
    val store = remember { OnDemandStore(context.applicationContext) }
    val playback = remember { PlaybackStore(context.applicationContext) }
    var refresh by remember { mutableIntStateOf(0) }
    val playerOpen = state.player != null
    LaunchedEffect(playerOpen) { if (!playerOpen) refresh++ }

    val iptv = state.iptv
    // The channel half of the playlist is already loaded; the movie/series
    // catalogue streams in now, so this screen never holds up Live TV or Home.
    LaunchedEffect(prefs.xtreamHost, prefs.xtreamUser, prefs.xtreamPass) { state.loadCatalog(prefs) }
    // English playlist titles only: other markets stay out of On Demand.
    // Built off the main thread: 200k titles is real work and real memory.
    val library by androidx.compose.runtime.produceState<OdLibrary?>(null, iptv) {
        value = if (iptv == null) null
        else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { OdLibrary.build(iptv) }
    }
    val index = library?.index
    var pickedSection by rememberSaveable { mutableStateOf("movies") }
    val section = if (pickedSection == "tv shows") "tv shows" else "movies"

    // True while this visit started from a Home category, so Back goes Home.
    // Saved with the section, so a recreated screen keeps the same way back.
    var fromHome by rememberSaveable { mutableStateOf(false) }

    // A collection key names its type, so the right side of the tab opens first.
    LaunchedEffect(initialShelfKey) {
        val key = initialShelfKey ?: return@LaunchedEffect
        pickedSection = if (key.startsWith("tv:")) "tv shows" else "movies"
        fromHome = true
    }

    // One level at a time: TV shows steps back to Movies before the tab does.
    // Every detail and SEE ALL dialog above this closes on its own first. A visit
    // that began on Home skips the step and returns there.
    BackHandler(enabled = section != "movies" && !LocalPlayerActive.current) {
        if (fromHome) {
            fromHome = false
            onBackHome()
        } else {
            pickedSection = "movies"
        }
    }
    var openMovie by remember { mutableStateOf<Channel?>(null) }
    var openShow by remember { mutableStateOf<SeriesShow?>(null) }
    var openTmdb by remember { mutableStateOf<TmdbCard?>(null) }
    var openPersonId by remember { mutableStateOf<Long?>(null) }
    // Same rule for a Home "continue" tap: keep the key until the store has it.
    LaunchedEffect(initialTmdbKey, store.version) {
        val key = initialTmdbKey ?: return@LaunchedEffect
        val card = store.card(key) ?: return@LaunchedEffect
        pickedSection = if (card.type == "tv") "tv shows" else "movies"
        // Home opened this title: Back returns there, not to a section never chosen (H18).
        fromHome = true
        openTmdb = card
        onSeedConsumed()
    }

    val movieById = library?.movieById.orEmpty()
    val showById = library?.showById.orEmpty()
    val moviePlaylistRows = library?.movieRows.orEmpty()
    val showPlaylistRows = library?.showRows.orEmpty()
    // Cloud releases by key, for the saved titles the On Demand page shows (H14).
    val cloud = remember(state.debrid) { state.debrid.associateBy { it.key } }

    val playlistBadge = stringResource(R.string.cinema_badge_playlist)

    /** The playlist's own copy first (instant, no Debrid), else the Debrid pipeline. */
    fun playTmdbMovie(full: TmdbFull) {
        openTmdb = null
        val local = index?.movie(full.card.title, full.card.year)
        if (local != null) {
            // Continue Watching records a title only once playback is really on its way (H18).
            store.touch(full.card.key, full.playKey())
            onPlay(
                local.toMovieRequest().copy(
                    title = full.card.title,
                    subtitle = playlistBadge,
                    mediaKey = full.playKey(),
                    imdbId = full.imdbId?.takeIf { it.isNotBlank() },
                    tmdbId = full.card.id.tmdbInt(),
                    artUrl = full.card.backdrop ?: full.card.poster,
                    certification = full.certification,
                ),
            )
            return
        }
        scope.launch {
            val error = state.playCatalog(prefs, full.toCatalog())
            if (error != null) message = error else store.touch(full.card.key, full.playKey())
        }
    }

    fun playTmdbEpisode(full: TmdbFull, episode: TmdbEpisode) {
        openTmdb = null
        scope.launch {
            val show = index?.show(full.card.title, full.card.year)
            val local = show?.let { attempt { OnDemandRepository.seriesDetail(prefs, it) }.getOrNull() }
            val all = local?.allEpisodes.orEmpty()
            val hit = all.firstOrNull { it.season == episode.season && it.episode == episode.episode }
            val playKey = full.episodeKey(episode.season, episode.episode)
            val note = "${episode.label} - ${episode.name}"
            if (local != null && hit != null) {
                fun request(e: SeriesEpisode) = e.toRequest(local.show).copy(
                    title = "${full.card.title} - ${e.label}",
                    mediaKey = full.episodeKey(e.season, e.episode),
                    imdbId = full.imdbId?.takeIf { it.isNotBlank() },
                    tmdbId = full.card.id.tmdbInt(),
                    artUrl = e.image ?: full.card.backdrop,
                    certification = full.certification,
                )
                // The rest of the playlist's episodes queue up for UP NEXT.
                val upcoming = all.drop(all.indexOf(hit) + 1).take(30).map(::request)
                store.touch(full.card.key, playKey, note)
                state.play(request(hit), upcoming)
            } else {
                val error = state.playCatalog(prefs, full.toCatalog(), episode.season, episode.episode)
                if (error != null) message = error else store.touch(full.card.key, playKey, note)
            }
        }
    }

    Column(modifier) {
        // One 56 dp bar, the way a streaming app heads its browse page: the two
        // libraries on the left, the tools on the right. The old header stacked a
        // count line, a 48 dp switch and a status line before the first row.
        Row(
            Modifier.fillMaxWidth().heightIn(min = TabBarHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SegmentBar(
                options = listOf("movies", "tv shows"),
                selected = section,
                // A section chosen here is a level of its own: Back steps through it
                // instead of jumping straight back to Home (H18).
                onSelect = {
                    if (it != section) fromHome = false
                    pickedSection = it
                },
            )
            Spacer(Modifier.weight(1f))
            if (state.debridResolving != null) {
                Txt(
                    if (state.debridCaching) stringResource(R.string.cinema_preparing) else stringResource(R.string.cinema_finding_stream),
                    labelCaps(11.sp, MaterialTheme.colorScheme.primary, 1.4.sp),
                    maxLines = 1,
                )
                Spacer(Modifier.width(14.dp))
            }
            GhostButton(
                stringResource(R.string.action_refresh),
                {
                    OnDemandRepository.invalidateCaches()
                    scope.launch {
                        state.loadIptv(prefs, force = true)
                        state.loadCatalog(prefs, force = true)
                    }
                },
                glyph = Glyph.Refresh,
            )
        }
        Spacer(Modifier.height(TvLayout.contentTopGap))

        // Collections everywhere: without a working TMDB key they fill from Cinemeta.
        val tv = section == "tv shows"
        CollectionsHome(
            type = if (tv) "tv" else "movie",
            prefs = prefs,
            store = store,
            playback = playback,
            index = index,
            playlistRows = if (tv) showPlaylistRows else moviePlaylistRows,
            refresh = refresh,
            initialShelfKey = initialShelfKey,
            onShelfOpened = onSeedConsumed,
            onBackHome = onBackHome,
            onOpen = { openTmdb = it },
            onOpenPlaylist = { card ->
                if (tv) openShow = showById[card.id] else openMovie = movieById[card.id]
            },
            playlistMovies = movieById,
            playlistShows = showById,
            cloud = cloud,
            onOpenCloud = { detail = it },
            collections = state.collections,
            onOpenCollection = { item ->
                val id = item.tmdbId
                when {
                    id != null -> openTmdb = TmdbCard(
                        id = id,
                        type = item.mediaType,
                        title = item.title,
                        poster = item.posterUrl,
                        backdrop = item.backdropUrl,
                        overview = "",
                        year = "",
                        rating = 0.0,
                    )
                    item.source == "debrid" -> cloud[item.id]?.let { detail = it }
                    item.source == "iptv" -> state.channel(item.id)?.let { onPlay(it.toPlayRequest()) }
                    item.source == "trakt" && prefs.hasMetadata -> scope.launch {
                        // Calendar rows have no TMDB id: find the title by name.
                        val found = attempt { MetadataRepository.search(prefs, item.title) }
                            .getOrNull()?.firstOrNull() ?: return@launch
                        openTmdb = TmdbCard(
                            id = found.id,
                            type = found.mediaType,
                            title = found.title,
                            poster = found.posterUrl,
                            backdrop = found.backdropUrl,
                            overview = found.overview,
                            year = found.releaseDate.take(4),
                            rating = found.voteAverage,
                        )
                    }
                }
            },
            collectionsError = state.collectionsError,
            onRetryCollections = { scope.launch { state.loadCollections(prefs, force = true) } },
            modifier = Modifier.fillMaxSize(),
        )
    }

    openTmdb?.let { card ->
        TmdbDetailDialog(
            card = card,
            prefs = prefs,
            store = store,
            playback = playback,
            index = index,
            onPlayMovie = ::playTmdbMovie,
            onPlayEpisode = { full, episode, _ -> playTmdbEpisode(full, episode) },
            onSources = { full ->
                finderType = if (full.card.type == "tv") "series" else "movie"
                finderQuery = full.imdbId?.takeIf { it.startsWith("tt") } ?: full.card.title
                val lastEp = store.recent(full.card.key)?.playKey?.let { PlaybackMeta.episodeOf(it) }
                finderSeason = lastEp?.first ?: full.seasons.firstOrNull() ?: 1
                finderEpisode = lastEp?.second ?: 1
                finderOpen = true
                openTmdb = null
            },
            onPerson = { openPersonId = it },
            onTrailer = ::playTrailer,
            onDismiss = { openTmdb = null },
        )
    }

    openPersonId?.let { personId ->
        ActorDetailDialog(
            personId = personId,
            prefs = prefs,
            onOpenTitle = { title ->
                openPersonId = null
                openTmdb = title
            },
            onPerson = { openPersonId = it },
            onDismiss = { openPersonId = null },
        )
    }

    openMovie?.let { movie ->
        MovieDetailDialog(
            movie = movie,
            prefs = prefs,
            store = store,
            playback = playback,
            canFindStreams = true,
            onPlay = { request ->
                openMovie = null
                onPlay(request)
            },
            onFindStreams = {
                finderType = "movie"
                finderQuery = movie.name
                finderOpen = true
                openMovie = null
            },
            onTrailer = ::playTrailer,
            onDismiss = { openMovie = null },
        )
    }

    openShow?.let { show ->
        SeriesDetailDialog(
            show = show,
            prefs = prefs,
            store = store,
            playback = playback,
            onPlay = { request, upcoming ->
                openShow = null
                state.play(request, upcoming)
            },
            onFindStreams = {
                finderType = "series"
                finderQuery = show.name
                finderSeason = 1
                finderEpisode = 1
                finderOpen = true
                openShow = null
            },
            onTrailer = ::playTrailer,
            onDismiss = { openShow = null },
        )
    }

    detail?.let { item ->
        // Read before the effects: these fallbacks are used inside coroutine callbacks,
        // where stringResource is not reachable.
        val filesErrorMessage = stringResource(R.string.cinema_files_error)
        val filePlayErrorMessage = stringResource(R.string.cinema_file_error)
        var resolveToken by remember(item.key) { mutableIntStateOf(0) }
        LaunchedEffect(item.key) {
            // The previous release's files must never show under this title (M49).
            files = emptyList()
            filesError = null
            filesLoading = true
            try {
                files = inEpisodeOrder(
                    attempt { DebridRepository.files(prefs, item) }
                        .onFailure { filesError = it.message ?: filesErrorMessage }
                        .getOrDefault(emptyList()),
                )
            } finally {
                filesLoading = false
            }
        }
        fun close() {
            // Leaving mid-resolve cancels it, so no stream opens over another screen.
            resolveToken++
            fileJob?.cancel()
            fileJob = null
            busy = false
            files = emptyList()
            filesError = null
            detail = null
        }
        val cloudFavId = "db:${item.key}"
        val cloudFav = store.version >= 0 && store.isFavourite(cloudFavId)
        DialogFrame(onDismiss = { close() }, width = 720.dp) {
            Txt(item.title, display(24.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp), maxLines = 3)
            Spacer(Modifier.height(6.dp))
            Txt(
                "${item.provider.uppercase()} - ${bytesLabel(item.bytes)} - ${item.status.replace('_', ' ').uppercase()}",
                labelCaps(11.sp, MaterialTheme.colorScheme.secondary, 1.6.sp),
                maxLines = 1,
            )
            Spacer(Modifier.height(10.dp))
            when {
                filesLoading -> Txt(stringResource(R.string.cinema_files_loading), cond(13.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
                filesError != null -> Txt(filesError ?: "", body(24.sp, MaterialTheme.colorScheme.error), maxLines = 3)
                files.isEmpty() -> Txt(stringResource(R.string.cinema_no_files), body(24.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 2)
                else -> LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(horizontal = Space.xs, vertical = Space.xxs),
                ) {
                    itemsIndexed(files.take(200), key = { idx, f -> "$idx:${f.id}" }) { index, file ->
                        Focusable(
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                            shape = RoundedCornerShape(Radii.sm),
                            focusBorder = MaterialTheme.colorScheme.focus,
                            scaleTo = FocusScale.row,
                            onClick = {
                                // A second click while the first file resolves must not open another stream (H12).
                                if (!busy) {
                                    busy = true
                                    val myToken = ++resolveToken
                                    // The pack's next episode is resolved in the background after play
                                    // starts: resolving it here delayed the first frame by a whole
                                    // second debrid round-trip (H12).
                                    val nextFile = files.getOrNull(index + 1)
                                    fileJob = scope.launch {
                                        var started: PlayRequest? = null
                                        try {
                                            attempt {
                                                val raw = DebridRepository.play(prefs, item, file)
                                                val hint = "${item.title} ${file.name}"
                                                val enriched = attempt { PlaybackMeta.enrich(prefs, raw, hint) }
                                                    .getOrDefault(raw.copy(mediaKey = "file:${hint.hashCode()}"))
                                                if (resolveToken == myToken) {
                                                    fileJob = null
                                                    files = emptyList()
                                                    detail = null
                                                    store.touch(cloudFavId, enriched.progressKey, file.name.substringAfterLast('/'))
                                                    state.play(enriched)
                                                    started = enriched
                                                }
                                                enriched
                                            }
                                                .onFailure {
                                                    if (resolveToken == myToken) {
                                                        message = it.message ?: filePlayErrorMessage
                                                    }
                                                }
                                            if (started != null && nextFile != null) {
                                                val nextHint = "${item.title} ${nextFile.name}"
                                                val ep = PlaybackMeta.episodeOf(nextFile.name)
                                                val next = attempt { DebridRepository.play(prefs, item, nextFile) }
                                                    .getOrNull()
                                                    ?.copy(
                                                        mediaKey = nextEpisodeKey(started, ep?.first, ep?.second, nextHint),
                                                        mediaType = started.mediaType,
                                                        imdbId = started.imdbId,
                                                        tmdbId = started.tmdbId,
                                                        season = ep?.first,
                                                        episode = ep?.second,
                                                        artUrl = started.artUrl,
                                                    )
                                                // Hand it to Up Next only if this play is still the one on screen.
                                                if (next != null && state.player == started) state.handQueue(listOf(next))
                                            }
                                        } finally {
                                            if (resolveToken == myToken) busy = false
                                        }
                                    }
                                }
                            },
                        ) {
                            Row(
                                Modifier.fillMaxSize().padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                GlyphIcon(Glyph.Play, 18.dp, MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(12.dp))
                                Txt(file.name, cond(14.sp, MaterialTheme.colorScheme.onSurface, 0.8.sp), modifier = Modifier.weight(1f), maxLines = 1)
                                Spacer(Modifier.width(10.dp))
                                Txt(bytesLabel(file.bytes), cond(12.sp, MaterialTheme.colorScheme.muted, 1.sp), maxLines = 1)
                            }
                        }
                    }
                }
            }
            if (busy) {
                Spacer(Modifier.height(8.dp))
                Txt(stringResource(R.string.cinema_preparing), cond(11.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GhostButton(
                    stringResource(if (cloudFav) R.string.cinema_in_my_list else R.string.cinema_add_to_my_list),
                    { store.toggleFavourite(cloudFavId) },
                    glyph = if (cloudFav) Glyph.Heart else Glyph.Plus,
                )
                BackButton({ close() })
            }
        }
    }

    val note = message
    if (note != null) {
        MessageDialog(stringResource(R.string.tab_cinema), note, stringResource(R.string.action_close), { message = null })
    }

    if (finderOpen) {
        StreamFinder(
            prefs,
            onDismiss = { finderOpen = false },
            onPlay = onPlay,
            initialQuery = finderQuery,
            initialType = finderType,
            initialSeason = finderSeason,
            initialEpisode = finderEpisode,
        )
    }
}

/** The English side of the playlist, prepared once per load. */
private class OdLibrary(
    val movies: List<Channel>,
    val shows: List<SeriesShow>,
    val index: PlaylistMatch.Index?,
    val movieRows: List<PlaylistRow>,
    val showRows: List<PlaylistRow>,
    val movieById: Map<String, Channel>,
    val showById: Map<String, SeriesShow>,
) {
    companion object {
        fun build(iptv: com.aussie.tv.data.IptvData): OdLibrary {
            // Groups are pooled strings, so the language check runs once per group.
            val english = HashMap<String, Boolean>()
            fun ok(group: String) = english.getOrPut(group) { PlaylistMatch.isEnglish(group) }
            val movies = iptv.movies.filter { ok(it.group) }
            val shows = iptv.series.filter { ok(it.group) }
            val index = if (movies.isEmpty() && shows.isEmpty()) null else PlaylistMatch.Index(movies, shows)
            // Cards only for the rows on screen, not for every title.
            val movieGroups = topGroups(movies) { it.group }
            val showGroups = topGroups(shows) { it.group }
            return OdLibrary(
                movies, shows, index,
                movieRows = movieGroups.map { (g, list) ->
                    PlaylistRow(g, list.map { OdCard(it.id, it.name, it.logo, it.group, it.rating, it.added, "PLAYLIST") })
                },
                showRows = showGroups.map { (g, list) ->
                    PlaylistRow(g, list.map { OdCard(it.id, it.name, it.cover, it.group, it.rating, it.added, "PLAYLIST") })
                },
                // Every English title, not only the biggest groups: a saved title
                // outside them must still open (H14).
                movieById = movies.associateBy { it.id },
                showById = shows.associateBy { it.id },
            )
        }

        /** The playlist's English categories, biggest first. */
        private fun <T> topGroups(items: List<T>, group: (T) -> String): List<Pair<String, List<T>>> =
            items.groupBy(group).entries
                .sortedByDescending { it.value.size }
                .take(24)
                .map { it.key to it.value }
    }
}

/** TMDB ids are positive Longs; negative placeholder Cinemeta ids return null instead of 0 (H18). */
private fun Long.tmdbInt(): Int? = takeIf { it > 0L }?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt()

/**
 * A pack plays in episode order. A file with no episode marker keeps its place
 * after the one before it, so "up next" is the next episode, not the
 * next-biggest file (H12).
 */
private fun inEpisodeOrder(files: List<DebridFile>): List<DebridFile> {
    if (files.size < 2) return files
    val rank = HashMap<DebridFile, Pair<Int, Int>>()
    var previous = 0 to 0
    files.forEach { file ->
        val episode = PlaybackMeta.episodeOf(file.name) ?: (previous.first to previous.second + 1)
        rank[file] = episode
        previous = episode
    }
    return files.sortedWith(compareBy({ rank.getValue(it).first }, { rank.getValue(it).second }))
}

/**
 * Resume key of the file after this one: its own episode in the app's one key
 * format, or its own name when no episode number is known (H12, ME2).
 */
private fun nextEpisodeKey(current: PlayRequest, season: Int?, number: Int?, hint: String): String {
    if (season == null || number == null) return "file:${hint.hashCode()}"
    return MediaKeys.forTitle(current.imdbId, current.tmdbId, current.mediaType, season, number)
        ?: "file:${hint.hashCode()}"
}
