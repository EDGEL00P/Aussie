package com.aussie.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import com.aussie.tv.R
import com.aussie.tv.data.AppsRepository
import com.aussie.tv.data.Channel
import com.aussie.tv.data.CollectionItem
import com.aussie.tv.data.CollectionRow
import com.aussie.tv.data.DebridItem
import com.aussie.tv.data.attempt
import com.aussie.tv.data.OnDemandStore
import com.aussie.tv.data.PlaybackStore
import com.aussie.tv.data.PlaylistMatch
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.SeriesShow
import com.aussie.tv.data.Shelf
import com.aussie.tv.data.ShelfPagingSource
import com.aussie.tv.data.TmdbCard
import com.aussie.tv.data.TmdbEpisode
import com.aussie.tv.data.TmdbFull
import com.aussie.tv.data.TmdbShelves

/** Resume keys shared with the Debrid pipeline: "imdb:tt..." and "imdb:tt...:S1E2". */
fun TmdbFull.playKey(): String = imdbId?.let { "imdb:$it" } ?: "tmdb:${card.type}:${card.id}"

fun TmdbFull.episodeKey(season: Int, episode: Int): String = "${playKey()}:S${season}E$episode"

private val EPISODE_KEY = Regex(""":S(\d+)E(\d+)$""")

/** Season and episode of the last thing played under a show, from its key. */
fun lastEpisodeOf(playKey: String?): Pair<Int, Int>? =
    playKey?.let { EPISODE_KEY.find(it) }?.let { m ->
        val s = m.groupValues[1].toIntOrNull() ?: return null
        val e = m.groupValues[2].toIntOrNull() ?: return null
        s to e
    }

internal fun progressOf(playback: PlaybackStore, key: String?): Float? {
    if (key.isNullOrBlank() || playback.watched(key)) return null
    val total = playback.duration(key)
    val at = playback.position(key)
    return if (total > 0 && at > 5_000) at.toFloat() / total else null
}

/** A playlist category as a collection row. */
data class PlaylistRow(val title: String, val cards: List<OdCard>)

/** The row rhythm of the browse pages: tight spacing to maximize visible content. */
private val CardGap = TvLayout.shelfCardGap
private val RowGap = TvLayout.shelfRowSpacing
private val CardWidth = 128.dp

/** A full collection is a dense library grid: 7 columns, tight gaps. */
private const val DenseColumns = 7
private val DenseGap = TvLayout.shelfDenseGap

/**
 * On Demand, all collections, laid out the way a streaming service lays out its
 * browse page: one featured title, then rows of posters whose header carries the
 * row name and SEE ALL, then the playlist's own English categories. Every SEE ALL
 * opens a full-page grid that pages deeper.
 */
@Composable
fun CollectionsHome(
    type: String,
    prefs: Prefs,
    store: OnDemandStore,
    playback: PlaybackStore,
    index: PlaylistMatch.Index?,
    playlistRows: List<PlaylistRow>,
    refresh: Int,
    /** A collection key to open on arrival, from Home's categories dropdown. */
    initialShelfKey: String? = null,
    onShelfOpened: () -> Unit = {},
    /** Back from a grid that Home opened: return there instead of the rows. */
    onBackHome: () -> Unit = {},
    onOpen: (TmdbCard) -> Unit,
    onOpenPlaylist: (OdCard) -> Unit,
    /** Playlist titles and cloud releases by id: MY LIST and CONTINUE WATCHING hold them too (H14). */
    playlistMovies: Map<String, Channel> = emptyMap(),
    playlistShows: Map<String, SeriesShow> = emptyMap(),
    cloud: Map<String, DebridItem> = emptyMap(),
    onOpenCloud: (DebridItem) -> Unit = {},
    /** Curated rows from CollectionsRepository, when the toggle is on. */
    collections: List<CollectionRow> = emptyList(),
    collectionsError: String? = null,
    onOpenCollection: (CollectionItem) -> Unit = {},
    onRetryCollections: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val vm: OnDemandViewModel = viewModel()
    val version = store.version
    val shelfSections = remember(type, prefs.mdblistKey) { TmdbShelves.sections(type, prefs) }
    val shelves = remember(shelfSections) { shelfSections.flatMap { it.shelves } }
    var seeAll by remember { mutableStateOf<Shelf?>(null) }
    var seeAllPlaylist by remember { mutableStateOf<PlaylistRow?>(null) }
    var seeAllCollection by remember { mutableStateOf<Pair<CollectionRow, List<CollectionItem>>?>(null) }
    // True while the open grid came from a Home pick, so Back goes Home.
    var gridFromHome by remember { mutableStateOf(false) }
    // Read here, in composition, so a failure redraws the screen.
    val tmdbStatus by vm.tmdbStatus.collectAsStateWithLifecycle()
    val currentKey = prefs.tmdbToken.ifBlank { prefs.tmdbKey }.trim()
    val keyRejected = tmdbStatus.rejectedKey != null && tmdbStatus.rejectedKey == currentKey
    // A failure is reported only while it is the latest word: rows that load
    // afterwards, from the network or the cache, clear it (M40). A rejected key
    // stays on screen until the key itself changes.
    val tmdbError = tmdbStatus.lastError?.takeIf { keyRejected || tmdbStatus.errorIsCurrent }
    val emptyShelves = remember(type, prefs.tmdbKey, prefs.tmdbToken, prefs.mdblistKey, refresh) {
        androidx.compose.runtime.mutableStateListOf<String>()
    }

    // A Home pick already knows its collection, so the full grid opens at once
    // instead of asking the viewer to scroll to the row and press SEE ALL.
    LaunchedEffect(initialShelfKey, type) {
        val key = initialShelfKey ?: return@LaunchedEffect
        val shelf = shelves.firstOrNull { it.key == key } ?: return@LaunchedEffect
        seeAll = shelf
        gridFromHome = true
        onShelfOpened()
    }

    val continueCards = remember(type, version, refresh) {
        store.recents()
            .filter { it.id.startsWith("tm:$type:") }
            .mapNotNull { recent -> store.card(recent.id)?.let { it to recent.playKey } }
            .filter { (_, key) ->
                progressOf(playback, key) != null || (type == "tv" && key != null)
            }
    }
    val myList = remember(type, version) {
        store.favourites().filter { it.startsWith("tm:$type:") }.mapNotNull { store.card(it) }
    }

    /**
     * A saved title that is not a TMDB card: a playlist title or a cloud
     * release. These are saved with their own id shapes, so they are looked up
     * in the data this tab already holds (H14).
     */
    class SavedTitle(
        val id: String,
        val show: Boolean,
        val title: String,
        val image: String?,
        val cloud: Boolean,
    )

    fun savedTitle(id: String, playKey: String?): SavedTitle? {
        playlistMovies[id]?.let { return SavedTitle(id, false, it.name, it.logo, false) }
        playlistShows[id]?.let { return SavedTitle(id, true, it.name, it.cover, false) }
        if (!id.startsWith("db:")) return null
        val item = cloud[id.removePrefix("db:")] ?: return null
        // A cloud release counts as a show when the last thing played under it was an episode.
        val episode = lastEpisodeOf(playKey)?.let { it.first > 0 && it.second > 0 } == true
        return SavedTitle(id, episode, item.title, null, true)
    }

    fun openSaved(saved: SavedTitle) {
        when {
            saved.cloud -> cloud[saved.id.removePrefix("db:")]?.let(onOpenCloud)
            else -> {
                val card = if (saved.show) {
                    playlistShows[saved.id]?.let { OdCard(it.id, it.name, it.cover, it.group, it.rating, it.added, "PLAYLIST") }
                } else {
                    playlistMovies[saved.id]?.let { OdCard(it.id, it.name, it.logo, it.group, it.rating, it.added, "PLAYLIST") }
                }
                card?.let(onOpenPlaylist)
            }
        }
    }

    val otherContinue = remember(type, version, refresh, playlistMovies, playlistShows, cloud) {
        store.recents()
            .filter { !it.id.startsWith("tm:") }
            .mapNotNull { recent -> savedTitle(recent.id, recent.playKey)?.let { it to recent } }
            .filter { (saved, recent) ->
                saved.show == (type == "tv") &&
                    (progressOf(playback, recent.playKey) != null || (type == "tv" && recent.playKey != null))
            }
    }
    val otherList = remember(type, version, playlistMovies, playlistShows, cloud) {
        store.favourites()
            .mapNotNull { savedTitle(it, null) }
            .filter { it.show == (type == "tv") }
    }

    fun inPlaylist(card: TmdbCard): Boolean = index != null && if (card.type == "tv") {
        index.show(card.title, card.year) != null
    } else {
        index.movie(card.title, card.year) != null
    }

    // The featured title is the first card of the first collection. It loads in
    // the background; until it does, a plate holds the same space so the rows do
    // not jump when the artwork arrives.
    val heroShelf = remember(shelves, emptyShelves.size) { shelves.firstOrNull { it.key !in emptyShelves } }
    var heroCard by remember(type, heroShelf?.key, prefs.mdblistKey) {
        mutableStateOf(
            heroShelf?.takeIf { it.mdblist == null }?.let { com.aussie.tv.data.Collections.cached(it)?.firstOrNull() },
        )
    }
    var heroChecked by remember(type, heroShelf?.key, prefs.mdblistKey) { mutableStateOf(heroCard != null) }
    LaunchedEffect(heroShelf?.key, prefs.mdblistKey) {
        if (!heroChecked && heroShelf != null) {
            heroCard = attempt {
                if (heroShelf.mdblist != null) TmdbShelves.page(prefs, heroShelf, 1)
                else com.aussie.tv.data.Collections.pool(heroShelf)
            }.getOrDefault(emptyList()).firstOrNull()
            heroChecked = true
        }
    }
    val heroProgress = heroCard?.let { progressOf(playback, store.recent(it.key)?.playKey) }
    val showHero = initialShelfKey == null && heroShelf != null && (heroCard != null || !heroChecked)

    // Curated collections render as a mosaic wall of artwork: one tile per
    // collection, its cover lifted from the first title's art. Selecting a tile
    // opens the title wall from data already in memory — nothing fetches on click.
    // Each tab shows its own half of a row: a genre rail of films stays off the
    // TV tab, while cloud and live rows belong to both.
    val collectionRows = remember(collections, type) {
        collections.mapNotNull { row ->
            val items = row.items.filter {
                it.mediaType == type || it.mediaType == "live" || it.mediaType == "cloud"
            }
            if (items.isEmpty()) null else row to items
        }
    }

    LazyColumn(
        modifier,
        verticalArrangement = Arrangement.spacedBy(RowGap),
        // The gap under the screen bar belongs to CinemaScreen; keep slight air for focus lift.
        contentPadding = PaddingValues(start = Space.xs, end = Space.xs, top = Space.xxs, bottom = TvLayout.shelfEndPadding),
    ) {
        if (showHero) {
            item(key = "featured") {
                val card = heroCard
                if (card != null) {
                    FeaturedHero(card, heroProgress) { onOpen(card) }
                } else {
                    HeroPlate()
                }
            }
        }
        if (collectionsError != null && collections.isEmpty()) {
            item(key = "collections-err") {
                EmptyPanel(
                    stringResource(R.string.collections_unavailable),
                    collectionsError,
                    action = stringResource(R.string.collections_retry),
                    onAction = onRetryCollections,
                )
            }
        }
        if (collectionRows.isNotEmpty()) {
            item(key = "col-wall-head") { CollectionSection("COLLECTIONS") }
            // Static chunked rows, not a nested LazyVerticalGrid: a lazy grid
            // inside a LazyColumn item has unbounded height and will not compose.
            collectionRows.chunked(DenseColumns).forEachIndexed { index, chunk ->
                item(key = "col-wall:$index") {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(DenseGap),
                    ) {
                        chunk.forEach { (row, items) ->
                            PlainTile(
                                title = row.title,
                                image = items.firstNotNullOfOrNull { it.posterUrl ?: it.backdropUrl },
                                badge = "",
                                rating = null,
                                modifier = Modifier.weight(1f),
                            ) { seeAllCollection = row to items }
                        }
                    }
                }
            }
        }
        if (continueCards.isNotEmpty() || otherContinue.isNotEmpty()) {
            item(key = "continue") {
                RowSection("CONTINUE WATCHING", "${continueCards.size + otherContinue.size} TITLES") {
                    items(continueCards, key = { it.first.key }, contentType = { "tile" }) { (card, key) ->
                        TmdbTile(
                            card,
                            progress = progressOf(playback, key),
                            note = lastEpisodeOf(key)?.let { "S${it.first}E${it.second}" },
                            inPlaylist = inPlaylist(card),
                        ) { onOpen(card) }
                    }
                    // Playlist and cloud titles sit beside the TMDB ones (H14).
                    items(otherContinue, key = { "other:" + it.first.id }, contentType = { "tile" }) { (saved, recent) ->
                        val episode = lastEpisodeOf(recent.playKey)?.takeIf { it.first > 0 }
                        PlainTile(
                            saved.title,
                            saved.image,
                            badge = if (episode != null) "S${episode.first}E${episode.second}"
                            else recent.note?.substringBefore(" - ")?.takeIf { it.isNotBlank() } ?: "PLAYLIST",
                            rating = null,
                            progress = progressOf(playback, recent.playKey),
                        ) { openSaved(saved) }
                    }
                }
            }
        }
        if (myList.isNotEmpty() || otherList.isNotEmpty()) {
            item(key = "mylist") {
                RowSection("MY LIST", "${myList.size + otherList.size} TITLES") {
                    items(myList, key = { card -> card.key }, contentType = { "tile" }) { card ->
                        TmdbTile(card, inPlaylist = inPlaylist(card)) { onOpen(card) }
                    }
                    items(otherList, key = { "other:" + it.id }, contentType = { "tile" }) { saved ->
                        PlainTile(saved.title, saved.image, if (saved.cloud) "CLOUD" else "PLAYLIST", rating = null) { openSaved(saved) }
                    }
                }
            }
        }
        if (tmdbError != null) {
            item(key = "tmdberr") { EmptyPanel(stringResource(R.string.collections_unavailable), tmdbError) }
        }
        // Top Picks stay as full poster rows. Other sections render as compact
        // category tiles grouped under their section header, not one poster row each.
        shelfSections.forEach { group ->
            val rows = group.shelves.filter { it.key !in emptyShelves }
            if (rows.isEmpty()) return@forEach
            if (group.title == com.aussie.tv.data.Collections.TOP) {
                items(rows, key = { shelf -> shelf.key }) { shelf ->
                    ShelfRow(
                        shelf, prefs, ::inPlaylist,
                        onOpen = onOpen,
                        onSeeAll = { seeAll = shelf },
                        onEmpty = { if (shelf.key !in emptyShelves) emptyShelves.add(shelf.key) },
                    )
                }
            } else {
                item(key = "sec:${group.title}") { CollectionSection(group.title) }
                rows.chunked(DenseColumns).forEachIndexed { index, chunk ->
                    item(key = "sec:${group.title}:$index") {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(DenseGap),
                        ) {
                            chunk.forEach { shelf ->
                                ShelfCategoryTile(
                                    shelf = shelf,
                                    prefs = prefs,
                                    modifier = Modifier.weight(1f),
                                    onOpen = { seeAll = shelf },
                                    onEmpty = { if (shelf.key !in emptyShelves) emptyShelves.add(shelf.key) },
                                )
                            }
                            repeat((DenseColumns - chunk.size).coerceAtLeast(0)) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
        if (playlistRows.isNotEmpty()) {
            item(key = "playlist-head") { CollectionSection("FROM YOUR PLAYLIST") }
            items(playlistRows, key = { row -> "pl:" + row.title }) { row ->
                RowSection(
                    row.title.uppercase(),
                    "${row.cards.size} TITLES",
                    onSeeAll = { seeAllPlaylist = row },
                ) {
                    items(row.cards.distinctBy { it.id }.take(30), key = { it.id }, contentType = { "tile" }) { card ->
                        PlainTile(card.title, card.image, card.badge, card.rating) { onOpenPlaylist(card) }
                    }
                }
            }
        }
    }

    seeAll?.let { shelf ->
        ShelfGrid(
            shelf = shelf,
            prefs = prefs,
            vm = vm,
            inPlaylist = ::inPlaylist,
            onOpen = {
                seeAll = null
                gridFromHome = false
                onOpen(it)
            },
            onDismiss = {
                seeAll = null
                // A grid opened from Home closes back to Home, not to the rows.
                if (gridFromHome) {
                    gridFromHome = false
                    onBackHome()
                }
            },
        )
    }
    seeAllPlaylist?.let { row ->
        PageFrame(onDismiss = { seeAllPlaylist = null }) {
            Column(Modifier.fillMaxSize().pagePadding()) {
                PageHeader(row.title.uppercase(), "${row.cards.size} TITLES - YOUR PLAYLIST") { seeAllPlaylist = null }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(DenseColumns),
                    modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                    horizontalArrangement = Arrangement.spacedBy(DenseGap),
                    verticalArrangement = Arrangement.spacedBy(DenseGap),
                    contentPadding = PaddingValues(start = Space.xs, end = Space.xs, top = Space.xs, bottom = TvLayout.shelfEndPadding),
                ) {
                    itemsIndexed(row.cards.distinctBy { it.id }, key = { _, it -> it.id }, contentType = { _, _ -> "tile" }) { _, card ->
                        PlainTile(card.title, card.image, card.badge, card.rating, Modifier.fillMaxWidth(), compact = true) {
                            seeAllPlaylist = null
                            onOpenPlaylist(card)
                        }
                    }
                }
            }
        }
    }
    seeAllCollection?.let { (row, items) ->
        PageFrame(onDismiss = { seeAllCollection = null }) {
            Column(Modifier.fillMaxSize().pagePadding()) {
                PageHeader(row.title.uppercase(), "${items.size} TITLES") { seeAllCollection = null }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(DenseColumns),
                    modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                    horizontalArrangement = Arrangement.spacedBy(DenseGap),
                    verticalArrangement = Arrangement.spacedBy(DenseGap),
                    contentPadding = PaddingValues(start = Space.xs, end = Space.xs, top = Space.xs, bottom = TvLayout.shelfEndPadding),
                ) {
                    itemsIndexed(items, key = { _, it -> it.id }, contentType = { _, _ -> "tile" }) { _, item ->
                        PlainTile(
                            item.title,
                            item.posterUrl ?: item.backdropUrl,
                            when (item.source) {
                                "trakt" -> "TRAKT"
                                "debrid" -> "CLOUD"
                                "iptv" -> "LIVE"
                                else -> ""
                            },
                            null,
                            Modifier.fillMaxWidth(),
                            compact = true,
                        ) {
                            seeAllCollection = null
                            onOpenCollection(item)
                        }
                    }
                }
            }
        }
    }
}

/** The row header: gold rule, name, count, then SEE ALL at the far end. */
@Composable
private fun RowSection(
    title: String,
    trailing: String,
    onSeeAll: (() -> Unit)? = null,
    icon: Int? = null,
    content: LazyListScope.() -> Unit,
) {
    Column {
        Row(
            Modifier.fillMaxWidth().padding(top = TvLayout.shelfTopPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(3.dp).height(18.dp).background(MaterialTheme.colorScheme.primary))
                Spacer(Modifier.width(10.dp))
                if (icon != null) {
                    HolidayIcon(icon, 22.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Txt(title, cond(19.sp, MaterialTheme.colorScheme.onSurface, 2.sp), maxLines = 1)
                Spacer(Modifier.width(10.dp))
                Txt(trailing, labelCaps(10.sp, MaterialTheme.colorScheme.muted, 1.6.sp), maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
            if (onSeeAll != null) SeeAllButton(onSeeAll)
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(CardGap),
            contentPadding = PaddingValues(horizontal = Space.xs, vertical = Space.xs),
            verticalAlignment = Alignment.Top,
        ) {
            content()
        }
    }
}
/** A compact SEE ALL control in the row header, not a poster at the end of it. */
@Composable
private fun SeeAllButton(onClick: () -> Unit) {
    Focusable(
        modifier = Modifier.height(36.dp),
        shape = RoundedCornerShape(Radii.xs),
        baseBorder = Color.Transparent,
        focusBorder = MaterialTheme.colorScheme.focus,
        background = Color.Transparent,
        scaleTo = FocusScale.chip,
        onClick = onClick,
    ) {
        Row(
            Modifier.fillMaxHeight().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt(stringResource(R.string.od_see_all), labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
            Spacer(Modifier.width(4.dp))
            GlyphIcon(Glyph.ChevronRight, 14.dp, MaterialTheme.colorScheme.primary)
        }
    }
}

/** A section divider: quiet gold caps with a hairline running to the frame edge. */
@Composable
private fun CollectionSection(text: String) {
    Row(
        Modifier.fillMaxWidth().padding(top = 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(text.uppercase(), labelCaps(11.sp, MaterialTheme.colorScheme.primary, 3.sp), maxLines = 1)
        Spacer(Modifier.width(12.dp))
        Hairline(Modifier.weight(1f))
    }
}

/**
 * The featured title at the top of the browse page: one backdrop, the facts and
 * two lines of synopsis. The whole card is the target, as on a streaming home.
 */
@Composable
private fun FeaturedHero(card: TmdbCard, progress: Float?, onClick: () -> Unit) {
    Focusable(
        modifier = Modifier.fillMaxWidth().height(170.dp),
        shape = RoundedCornerShape(Radii.lg),
        baseBorder = Color.Transparent,
        focusBorder = MaterialTheme.colorScheme.focus,
        background = MaterialTheme.colorScheme.surfaceContainer,
        scaleTo = FocusScale.row,
        onClick = onClick,
    ) {
        Box(Modifier.fillMaxSize()) {
            RemoteImage(
                card.backdrop ?: card.poster,
                card.title,
                Modifier.fillMaxSize(),
                ContentScale.Crop,
                maxPx = 1280,
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.horizontalGradient(
                        listOf(MaterialTheme.colorScheme.background.copy(alpha = 0.96f), MaterialTheme.colorScheme.background.copy(alpha = 0.55f), Color.Transparent),
                    ),
                ),
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Transparent, MaterialTheme.colorScheme.background.copy(alpha = 0.82f)),
                    ),
                ),
            )
            Column(
                Modifier.align(Alignment.BottomStart).fillMaxWidth(0.62f).padding(14.dp),
            ) {
                Txt(stringResource(R.string.od_featured), labelCaps(10.sp, MaterialTheme.colorScheme.primary, 2.6.sp), maxLines = 1)
                Spacer(Modifier.height(4.dp))
                Txt(card.title, display(26.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp), maxLines = 1)
                Spacer(Modifier.height(4.dp))
                Txt(
                    listOfNotNull(
                        card.year.ifBlank { null },
                        card.ratingLabel,
                        if (card.type == "tv") "SERIES" else "MOVIE",
                    ).joinToString("  -  "),
                    labelCaps(11.sp, MaterialTheme.colorScheme.primary, 1.8.sp),
                    maxLines = 1,
                )
                if (card.overview.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    // Only the height the banner has left: it gives way before the title does.
                    Txt(
                        card.overview,
                        body(14.sp, MaterialTheme.colorScheme.onSurfaceVariant),
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = 2,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .height(36.dp)
                            .background(Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.accentStrong)), RoundedCornerShape(Radii.sm))
                            .padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            GlyphIcon(Glyph.Info, 16.dp, MaterialTheme.colorScheme.onPrimary)
                            Spacer(Modifier.width(8.dp))
                            Txt(stringResource(R.string.od_view_title), cond(15.sp, MaterialTheme.colorScheme.onPrimary, 1.4.sp), maxLines = 1)
                        }
                    }
                }
            }
            if (progress != null && progress > 0f) {
                Box(
                    Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp)
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)),
                ) {
                    Box(Modifier.fillMaxWidth(progress.coerceIn(0.03f, 1f)).fillMaxHeight().background(MaterialTheme.colorScheme.accentStrong))
                }
            }
        }
    }
}

/** Holds the featured row's space while its artwork loads. */
@Composable
private fun HeroPlate() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(170.dp)
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.35f), RoundedCornerShape(Radii.lg))
            .padding(18.dp),
    ) {
        Column(Modifier.align(Alignment.BottomStart)) {
            Txt(stringResource(R.string.od_featured), labelCaps(10.sp, MaterialTheme.colorScheme.muted, 2.6.sp), maxLines = 1)
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth(0.42f).height(18.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f), RoundedCornerShape(Radii.xs)))
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth(0.28f).height(12.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f), RoundedCornerShape(Radii.xs)))
        }
    }
}

@Composable
private fun ShelfRow(
    shelf: Shelf,
    prefs: Prefs,
    inPlaylist: (TmdbCard) -> Boolean,
    onOpen: (TmdbCard) -> Unit,
    onSeeAll: () -> Unit,
    onEmpty: () -> Unit,
) {
    var cards by remember(shelf.key, prefs.mdblistKey) {
        mutableStateOf<List<TmdbCard>?>(
            if (shelf.mdblist != null) null else com.aussie.tv.data.Collections.cached(shelf),
        )
    }
    var failed by remember(shelf.key, prefs.mdblistKey) { mutableStateOf(false) }
    var retry by remember(shelf.key, prefs.mdblistKey) { mutableIntStateOf(0) }
    LaunchedEffect(shelf.key, prefs.mdblistKey, retry) {
        if (cards == null || retry > 0) {
            failed = false
            val result = attempt {
                if (shelf.mdblist != null) TmdbShelves.page(prefs, shelf, 1)
                else com.aussie.tv.data.Collections.pool(shelf)
            }
            result.onSuccess { cards = it }
                .onFailure { failed = true; if (cards == null) cards = emptyList() }
        }
    }
    val all = cards
    val loaded = all?.take(150)
    if (loaded != null && loaded.isEmpty() && !failed) {
        LaunchedEffect(Unit) { onEmpty() }
        return
    }
    if (failed && loaded.isNullOrEmpty()) {
        RowSection(
            shelf.title.uppercase(),
            "COULDN'T LOAD",
            onSeeAll = { retry++ },
            icon = HolidayIcons.forKey(shelf.key),
        ) {
            item(key = "retry:${shelf.key}") {
                PlainTile(shelf.title, null, "RETRY", null) { retry++ }
            }
        }
        return
    }
    RowSection(
        shelf.title.uppercase(),
        // No count in the header: "367 TITLES" is noise next to the row's name.
        if (all == null) "LOADING..." else "",
        onSeeAll = onSeeAll,
        icon = HolidayIcons.forKey(shelf.key),
    ) {
        if (loaded == null) {
            items(6, contentType = { "placeholder" }) {
                Box(
                    Modifier.width(CardWidth).aspectRatio(2f / 3f)
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.3f), RoundedCornerShape(Radii.md)),
                )
            }
        } else {
            items(loaded.distinctBy { it.key }, key = { it.key }, contentType = { "tile" }) { card ->
                TmdbTile(card, inPlaylist = inPlaylist(card)) { onOpen(card) }
            }
        }
    }
}

/** A compact category tile for a shelf; opens the shelf's full grid. */
@Composable
private fun ShelfCategoryTile(
    shelf: Shelf,
    prefs: Prefs,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onEmpty: () -> Unit,
) {
    var cover by remember(shelf.key, prefs.mdblistKey) {
        mutableStateOf<String?>(
            (if (shelf.mdblist != null) null else com.aussie.tv.data.Collections.cached(shelf))
                ?.firstOrNull()?.let { it.backdrop ?: it.poster },
        )
    }
    var failed by remember(shelf.key, prefs.mdblistKey) { mutableStateOf(false) }
    var checked by remember(shelf.key, prefs.mdblistKey) { mutableStateOf(cover != null) }
    var retry by remember(shelf.key, prefs.mdblistKey) { mutableIntStateOf(0) }
    LaunchedEffect(shelf.key, prefs.mdblistKey, retry) {
        if (checked && retry == 0) return@LaunchedEffect
        failed = false
        val result = attempt {
            if (shelf.mdblist != null) TmdbShelves.page(prefs, shelf, 1)
            else com.aussie.tv.data.Collections.pool(shelf)
        }
        result.onSuccess { list ->
            cover = list.firstOrNull()?.let { it.backdrop ?: it.poster }
            checked = true
            if (list.isEmpty()) onEmpty()
        }.onFailure {
            failed = true
            checked = true
        }
    }
    PlainTile(
        title = shelf.title,
        image = cover,
        badge = if (failed) "RETRY" else "",
        rating = null,
        modifier = modifier,
        compact = true,
        onClick = { if (failed) { retry++ } else onOpen() },
    )
}

/** SEE ALL: the whole collection as a full page, paged via Paging 3. */
@Composable
private fun ShelfGrid(
    shelf: Shelf,
    prefs: Prefs,
    vm: OnDemandViewModel,
    inPlaylist: (TmdbCard) -> Boolean,
    onOpen: (TmdbCard) -> Unit,
    onDismiss: () -> Unit,
) {
    val cards = remember(shelf.key, prefs.tmdbKey, prefs.tmdbToken, prefs.mdblistKey) { vm.shelfPager(prefs, shelf) }
        .collectAsLazyPagingItems()
    val count = cards.itemCount
    val refreshFailed = cards.loadState.refresh is LoadState.Error
    val appendFailed = cards.loadState.append is LoadState.Error
    val subtitle = when {
        cards.loadState.refresh is LoadState.Loading && count == 0 -> "LOADING..."
        refreshFailed && count == 0 -> "COULDN'T LOAD THIS COLLECTION"
        else -> "$count TITLES - NEWEST AND HIGHEST RATED"
    }
    PageFrame(onDismiss = onDismiss) {
        Column(Modifier.fillMaxSize().pagePadding()) {
            PageHeader(shelf.title.uppercase(), subtitle, onDismiss)
            if ((refreshFailed && count == 0) || appendFailed) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Txt(
                        stringResource(if (refreshFailed) R.string.od_load_collection_failed else R.string.od_load_more_failed),
                        body(15.sp, MaterialTheme.colorScheme.error),
                        maxLines = 1,
                    )
                    GhostButton(stringResource(R.string.home_try_again), { cards.retry() }, glyph = Glyph.Refresh)
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(DenseColumns),
                modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                horizontalArrangement = Arrangement.spacedBy(DenseGap),
                verticalArrangement = Arrangement.spacedBy(DenseGap),
                contentPadding = PaddingValues(start = Space.xs, end = Space.xs, top = Space.xs, bottom = TvLayout.shelfEndPadding),
            ) {
                items(
                    count = cards.itemCount,
                    // Position-qualified: one title can sit twice in a collection, and
                    // two rows can share a key while a page loads (H13).
                    key = { index -> cards.peek(index)?.key?.let { "$index:$it" } ?: "shelf-${shelf.key}-$index" },
                    contentType = { "tile" },
                ) { index ->
                    val card = cards[index]
                    if (card == null) {
                        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f))
                    } else {
                        TmdbTile(card, Modifier.fillMaxWidth(), inPlaylist = inPlaylist(card), compact = true) { onOpen(card) }
                    }
                }
            }
        }
    }
}

/** The top line of a full-page grid: name, count and the one way out. */
@Composable
private fun PageHeader(title: String, subtitle: String, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Txt(title, display(28.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp), maxLines = 1)
            Txt(subtitle, labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
        }
        BackButton(onClose)
    }
    Spacer(Modifier.height(TvLayout.contentTopGap))
}

@Composable
fun TmdbTile(
    card: TmdbCard,
    modifier: Modifier = Modifier.width(CardWidth),
    progress: Float? = null,
    note: String? = null,
    inPlaylist: Boolean = false,
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    PlainTile(
        title = card.title,
        // A rating poster service replaces the plain poster when the viewer has a key for one.
        image = ratingPoster(LocalIntegrationPrefs.current, card) ?: card.poster,
        badge = when {
            note != null -> note
            inPlaylist -> "PLAYLIST"
            else -> ""
        },
        rating = card.ratingLabel,
        modifier = modifier,
        progress = progress,
        compact = compact,
        onClick = onClick,
    )
}

@Composable
fun PlainTile(
    title: String,
    image: String?,
    badge: String,
    rating: String?,
    modifier: Modifier = Modifier.width(CardWidth),
    progress: Float? = null,
    /** Dense grid card: smaller type and one title line. */
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    Focusable(
        modifier = modifier,
        shape = RoundedCornerShape(Radii.md),
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.card,
        onClick = onClick,
    ) {
        Column {
            Box(
                Modifier.fillMaxWidth().aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(Radii.md))
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.35f)),
            ) {
                Txt(
                    monogram(title),
                    display(30.sp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                    modifier = Modifier.align(Alignment.Center),
                    maxLines = 1,
                )
                RemoteImage(image, title, Modifier.fillMaxSize(), ContentScale.Crop, maxPx = 380)
                if (badge.isNotBlank()) {
                    Box(
                        Modifier.align(Alignment.TopStart).padding(4.dp)
                            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.8f), RoundedCornerShape(Radii.xs))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    ) { Txt(badge, labelCaps(7.sp, MaterialTheme.colorScheme.primary, 1.2.sp), maxLines = 1) }
                }
                rating?.let {
                    Box(
                        Modifier.align(Alignment.TopEnd).padding(4.dp)
                            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.8f), RoundedCornerShape(Radii.xs))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    ) { RatingBadge(it, labelCaps(7.sp, MaterialTheme.colorScheme.onSurface, 1.sp), iconSize = 9.dp) }
                }
                if (progress != null && progress > 0f) {
                    Box(
                        Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp)
                            .background(MaterialTheme.colorScheme.outline),
                    ) {
                        Box(Modifier.fillMaxWidth(progress.coerceIn(0.03f, 1f)).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                    }
                }
            }
            Spacer(Modifier.height(if (compact) 4.dp else 6.dp))
            Txt(
                title,
                cond(if (compact) 11.sp else 13.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp),
                modifier = Modifier.padding(horizontal = if (compact) 1.dp else 2.dp),
                maxLines = if (compact) 1 else 2,
            )
        }
    }
}

/**
 * The title page: a full-screen cinema page with the backdrop, logo or name,
 * facts, synopsis, cast, then play, my list, trailer and sources. A show adds
 * its seasons and the whole episode list on the same page.
 */
@Composable
fun TmdbDetailDialog(
    card: TmdbCard,
    prefs: Prefs,
    store: OnDemandStore,
    playback: PlaybackStore,
    index: PlaylistMatch.Index?,
    onPlayMovie: (TmdbFull) -> Unit,
    onPlayEpisode: (TmdbFull, TmdbEpisode, List<TmdbEpisode>) -> Unit,
    onSources: (TmdbFull) -> Unit,
    onPerson: (Long) -> Unit = {},
    /** Plays the trailer in AUSSIE's own player when YouTube and a browser are both missing (L12). */
    onTrailer: (String) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var full by remember(card.key) { mutableStateOf<TmdbFull?>(null) }
    var error by remember(card.key) { mutableStateOf<String?>(null) }
    var reload by remember(card.key) { mutableIntStateOf(0) }
    var watchedTick by remember(card.key) { mutableIntStateOf(0) }
    LaunchedEffect(card.key, reload) {
        error = null
        attempt { TmdbShelves.full(prefs, card) }
            .onSuccess { full = it }
            .onFailure { error = it.message ?: "Title details didn't load." }
    }
    val info = full
    val recent = store.recent(card.key)
    val last = lastEpisodeOf(recent?.playKey)
    var season by remember(card.key) { mutableStateOf<Int?>(null) }
    // The season the viewer was actually watching. The Resume target comes from
    // it, never from whichever season is being browsed (H15).
    var resumeSeason by remember(card.key) { mutableStateOf<Int?>(null) }
    LaunchedEffect(info) {
        if (info != null && season == null) {
            val target = last?.first?.takeIf { it in info.seasons } ?: info.seasons.firstOrNull()
            season = target
            resumeSeason = target
        }
    }
    // Episodes loaded this visit, by season. The browsed season loads first, then
    // the one being resumed; while every episode of that one is watched the next
    // seasons load too, so a finished finale rolls over instead of replaying (H15).
    val seasonEps = remember(card.key) { androidx.compose.runtime.mutableStateMapOf<Int, List<TmdbEpisode>>() }
    var seasonError by remember(card.key) { mutableStateOf<String?>(null) }
    var seasonRetry by remember(card.key) { mutableStateOf(0) }
    val episodesFailed = stringResource(R.string.od_episodes_failed)
    LaunchedEffect(info, season, resumeSeason, seasonRetry) {
        if (info == null) return@LaunchedEffect
        fun watchedKey(ep: TmdbEpisode) = info.episodeKey(ep.season, ep.episode)
        suspend fun ensure(number: Int): Boolean {
            if (number in seasonEps) return true
            // Only cache non-empty or successful results; never pin emptyList() on transient errors.
            val result = attempt { TmdbShelves.season(prefs, card.id, number, info.imdbId ?: card.imdbId) }
            result.onSuccess { list ->
                seasonError = null
                seasonEps[number] = list
            }.onFailure { err ->
                seasonError = err.message ?: episodesFailed
            }
            return result.isSuccess
        }
        season?.let { ensure(it) }
        var cursor = resumeSeason?.let { info.seasons.indexOf(it) } ?: -1
        var rounds = 4
        while (cursor >= 0 && cursor < info.seasons.size && rounds-- > 0) {
            if (!ensure(info.seasons[cursor])) break
            val list = seasonEps[info.seasons[cursor]].orEmpty()
            // Empty season or something left to watch here: no need to look further.
            if (list.isEmpty() || list.any { !playback.watched(watchedKey(it)) }) break
            cursor++
        }
    }
    val episodes = season?.let { seasonEps[it] }
    val version = store.version
    val favourite = version >= 0 && store.isFavourite(card.key)
    val inPlaylist = index != null && if (card.type == "tv") index.show(card.title, card.year) != null
    else index.movie(card.title, card.year) != null

    PageFrame(onDismiss = onDismiss) {
        RemoteImage(
            info?.card?.backdrop ?: card.backdrop ?: card.poster,
            card.title,
            Modifier.matchParentSize(),
            ContentScale.Crop,
            maxPx = 1280,
        )
        Box(
            Modifier.matchParentSize().background(
                Brush.horizontalGradient(
                    listOf(MaterialTheme.colorScheme.background.copy(alpha = 0.97f), MaterialTheme.colorScheme.background.copy(alpha = 0.86f), MaterialTheme.colorScheme.background.copy(alpha = 0.42f)),
                ),
            ),
        )
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    listOf(MaterialTheme.colorScheme.background.copy(alpha = 0.45f), Color.Transparent, MaterialTheme.colorScheme.background.copy(alpha = 0.94f)),
                ),
            ),
        )
        LazyColumn(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(
                start = TvLayout.safeH,
                end = TvLayout.safeH,
                top = TvLayout.safeV,
                bottom = TvLayout.safeV,
            ),
        ) {
                item(key = "head") {
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        RemoteImage(
                            card.poster,
                            card.title,
                            Modifier.width(112.dp).aspectRatio(2f / 3f),
                            ContentScale.Crop,
                            maxPx = 420,
                        )
                        Column(Modifier.weight(1f)) {
                            Txt(card.title, display(32.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp), maxLines = 2)
                            Spacer(Modifier.height(4.dp))
                            val facts = listOfNotNull(
                                if (card.type == "tv") "TV SERIES" else "MOVIE",
                                card.year.ifBlank { null },
                                info?.runtimeMin?.takeIf { it > 0 }?.let { "$it MIN" },
                                info?.seasons?.size?.takeIf { card.type == "tv" && it > 0 }?.let { if (it == 1) "1 SEASON" else "$it SEASONS" },
                                card.ratingLabel?.let { "$it TMDB" },
                                if (inPlaylist) "IN YOUR PLAYLIST" else null,
                            ).joinToString("  -  ")
                            Txt(facts, labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
                            info?.genres?.takeIf { it.isNotEmpty() }?.let {
                                Spacer(Modifier.height(3.dp))
                                Txt(it.joinToString("  -  "), cond(12.sp, MaterialTheme.colorScheme.secondary, 1.2.sp), maxLines = 1)
                            }
                            Spacer(Modifier.height(8.dp))
                            Txt(
                                (info?.card?.overview ?: card.overview).ifBlank { "No synopsis yet." },
                                body(15.sp, MaterialTheme.colorScheme.onSurfaceVariant),
                                maxLines = if (card.type == "tv") 4 else 6,
                            )
                            val people = info?.castPeople.orEmpty()
                            if (people.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.xs, vertical = Space.xxs),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    people.take(10).forEach { person ->
                                        Focusable(
                                            modifier = Modifier,
                                            shape = RoundedCornerShape(Radii.sm),
                                            baseBorder = Color.Transparent,
                                            focusBorder = MaterialTheme.colorScheme.focus,
                                            background = Color.Transparent,
                                            scaleTo = FocusScale.chip,
                                            onClick = { onPerson(person.id) },
                                        ) {
                                            Row(
                                                Modifier.padding(horizontal = 2.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Txt(person.name, body(13.sp, MaterialTheme.colorScheme.onSurface), maxLines = 1)
                                                if (person.character.isNotBlank()) {
                                                    Txt("  ${person.character}", body(12.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                info?.cast?.takeIf { it.isNotEmpty() }?.let {
                                    Spacer(Modifier.height(4.dp))
                                    Txt(stringResource(R.string.od_cast_label, it.joinToString(", ")), body(13.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                                }
                            }
                            info?.director?.takeIf { it.isNotEmpty() }?.let {
                                Txt(
                                    (if (card.type == "tv") "CREATED BY " else "DIRECTED BY ") + it.joinToString(", "),
                                    body(13.sp, MaterialTheme.colorScheme.muted),
                                    maxLines = 1,
                                )
                            }
                            error?.let {
                                Spacer(Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Txt(it, body(14.sp, MaterialTheme.colorScheme.error), modifier = Modifier.weight(1f), maxLines = 1)
                                    GhostButton(stringResource(R.string.action_try_again), { reload++ }, glyph = Glyph.Refresh)
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.xs, vertical = Space.xxs),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (info != null && card.type == "movie") {
                                    // Same rule as everywhere else: the Resume setting, and
                                    // never inside the last 10 s of the film (M41).
                                    val key = info.playKey()
                                    val saved = playback.position(key)
                                    val total = playback.duration(key)
                                    val canResume = prefs.resumeEnabled && saved > 5_000L && !playback.watched(key) &&
                                        (total <= 0L || saved < total - 10_000L)
                                    PrimaryButton(
                                        if (canResume) "resume" else "play",
                                        {
                                            store.saveCard(card)
                                            onPlayMovie(info)
                                        },
                                        glyph = Glyph.Play,
                                    )
                                    if (canResume) {
                                        GhostButton(stringResource(R.string.od_start_over), glyph = Glyph.Restart, onClick = {
                                            playback.clearPosition(key)
                                            store.saveCard(card)
                                            onPlayMovie(info)
                                        })
                                    }
                                }
                                if (info != null && card.type == "tv") {
                                    // The target follows the season being watched, or the next season on rollover (H15).
                                    val next = nextEpisode(info, seasonEps, resumeSeason, last, playback)
                                    if (next != null) {
                                        val eps = seasonEps[next.season] ?: resumeSeason?.let { seasonEps[it] }.orEmpty()
                                        val started = last != null
                                        PrimaryButton(
                                            "${if (started) "resume" else "play"} ${next.label}",
                                            {
                                                store.saveCard(card)
                                                onPlayEpisode(info, next, eps)
                                            },
                                            glyph = Glyph.Play,
                                        )
                                    }
                                }
                                GhostButton(
                                    if (favourite) "in my list" else "add to my list",
                                    {
                                        store.saveCard(card)
                                        store.toggleFavourite(card.key)
                                    },
                                    glyph = if (favourite) Glyph.Heart else Glyph.Plus,
                                )
                                // The manual source list is one press away — works for direct HTTP addons even without Debrid (H16).
                                if (info != null) {
                                    GhostButton(stringResource(R.string.od_sources), { onSources(info) }, glyph = Glyph.Search)
                                }
                                if (info != null && card.type == "movie") {
                                    val key = info.playKey()
                                    // The playback store is not observable: reading watchedTick
                                    // re-evaluates the label when a toggle lands.
                                    val isWatched = version >= 0 && watchedTick >= 0 && playback.watched(key)
                                    GhostButton(
                                        stringResource(if (isWatched) R.string.od_mark_unwatched else R.string.od_mark_watched),
                                        {
                                            playback.markWatched(key, !isWatched)
                                            if (!isWatched) {
                                                playback.clearPosition(key)
                                                store.forget(card.key)
                                            } else {
                                                store.saveCard(card)
                                            }
                                            watchedTick++
                                        },
                                        glyph = Glyph.CheckCircle,
                                    )
                                }
                                if (store.recent(card.key) != null) {
                                    GhostButton(
                                        stringResource(R.string.od_remove_from_continue),
                                        {
                                            store.forget(card.key)
                                            info?.let { full ->
                                                playback.clearPosition(full.playKey())
                                                // Positions live per episode, not on the title key:
                                                // clear every loaded season too, or re-adding the show
                                                // would still resume mid-episode.
                                                seasonEps.values.flatten().forEach { ep ->
                                                    playback.clearPosition(full.episodeKey(ep.season, ep.episode))
                                                }
                                            }
                                        },
                                        glyph = Glyph.Close,
                                    )
                                }
                                if (trailerUrl(info?.trailer) != null || card.type == "movie") {
                                    GhostButton(
                                        stringResource(R.string.od_watch_trailer),
                                        {
                                            val explicit = info?.trailer
                                            if (trailerUrl(explicit) != null) {
                                                watchTrailer(context, explicit, onTrailer)
                                            } else {
                                                onTrailer("apple:${card.title}|${card.year}")
                                            }
                                        },
                                        glyph = Glyph.Broadcast,
                                    )
                                }
                                BackButton(onDismiss)
                            }
                        }
                    }
                }
                if (card.type == "tv" && info != null) {
                    item(key = "seasons") {
                        Column {
                            Spacer(Modifier.height(4.dp))
                            Txt(stringResource(R.string.od_episodes), labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.6.sp), maxLines = 1)
                            Spacer(Modifier.height(6.dp))
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(TvLayout.shelfCardGap),
                                contentPadding = PaddingValues(horizontal = Space.xs, vertical = Space.xxs),
                            ) {
                                items(info.seasons.distinct(), key = { it }, contentType = { "season" }) { number ->
                                    val active = number == season
                                    var focused by remember(number) { mutableStateOf(false) }
                                    Focusable(
                                        modifier = Modifier.height(40.dp),
                                        shape = RoundedCornerShape(Radii.xs),
                                        baseBorder = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.85f) else MaterialTheme.colorScheme.outlineVariant,
                                        focusBorder = MaterialTheme.colorScheme.focus,
                                        background = when {
                                            focused -> MaterialTheme.colorScheme.primary
                                            active -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                            else -> Color.Transparent
                                        },
                                        scaleTo = FocusScale.chip,
                                        onFocus = { focused = it },
                                        onClick = { season = number },
                                    ) {
                                        Box(
                                            Modifier.fillMaxHeight().padding(horizontal = 16.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Txt(
                                                "SEASON $number",
                                                cond(
                                                    12.sp,
                                                    when {
                                                        focused -> MaterialTheme.colorScheme.onPrimary
                                                        active -> MaterialTheme.colorScheme.primary
                                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                                    2.sp,
                                                ),
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val eps = episodes
                    when {
                        eps == null && seasonError != null -> item(key = "eps-error") {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Txt(seasonError ?: episodesFailed, body(15.sp, MaterialTheme.colorScheme.error), maxLines = 1)
                                GhostButton(stringResource(R.string.home_try_again), { seasonError = null; seasonRetry++ }, glyph = Glyph.Refresh)
                            }
                        }
                        eps == null -> item(key = "eps-loading") {
                            Txt(stringResource(R.string.episodes_loading), cond(12.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
                        }
                        eps.isEmpty() -> item(key = "eps-empty") {
                            Txt(stringResource(R.string.episodes_none), body(15.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 1)
                        }
                        else -> items(eps.distinctBy { it.label }, key = { it.label }) { ep ->
                            TmdbEpisodeRow(ep, playback, info.episodeKey(ep.season, ep.episode)) {
                                store.saveCard(card)
                                onPlayEpisode(info, ep, eps)
                            }
                        }
                    }
                }
            }
    }
}

private fun isAired(airDate: String): Boolean {
    if (airDate.length < 10) return true
    val today = java.time.LocalDate.now().toString()
    return airDate.take(10) <= today
}

/**
 * Half-watched episode, else the one after the last finished, else the first.
 * Excludes unaired future episodes and rolls into
 * the next season when a finale is finished (H15).
 */
private fun nextEpisode(
    info: TmdbFull,
    seasonEps: Map<Int, List<TmdbEpisode>>,
    from: Int?,
    last: Pair<Int, Int>?,
    playback: PlaybackStore,
): TmdbEpisode? {
    if (from == null) return null
    var index = info.seasons.indexOf(from)
    if (index < 0) return null
    var first = true
    while (index < info.seasons.size) {
        val raw = seasonEps[info.seasons[index]] ?: break
        val eps = raw.filter { isAired(it.airDate) }
        if (eps.isNotEmpty()) {
            eps.firstOrNull {
                val key = info.episodeKey(it.season, it.episode)
                playback.position(key) > 5_000 && !playback.watched(key)
            }?.let { return it }
            val lastDone = eps.indexOfLast { playback.watched(info.episodeKey(it.season, it.episode)) }
            if (lastDone >= 0) {
                eps.getOrNull(lastDone + 1)?.let { return it }
                // The finale is watched: the next season's first episode is next.
            } else {
                // Nothing watched in this season: where the viewer stopped, else the first.
                if (first && last != null) {
                    eps.firstOrNull { it.season == last.first && it.episode == last.second }?.let { return it }
                }
                return eps.first()
            }
        }
        first = false
        index++
    }
    // Nothing left to watch: the show can be started again from the beginning.
    return seasonEps[from]?.firstOrNull { isAired(it.airDate) }
}

@Composable
private fun TmdbEpisodeRow(ep: TmdbEpisode, playback: PlaybackStore, key: String, onClick: () -> Unit) {
    val watched = playback.watched(key)
    val progress = progressOf(playback, key)
    Focusable(
        modifier = Modifier.fillMaxWidth().height(70.dp),
        shape = RoundedCornerShape(Radii.sm),
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.row,
        onClick = onClick,
    ) {
        Row(Modifier.fillMaxSize().padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.fillMaxHeight().aspectRatio(16f / 9f).background(MaterialTheme.colorScheme.background.copy(alpha = 0.4f))) {
                Txt("E${ep.episode}", cond(15.sp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), 1.sp), modifier = Modifier.align(Alignment.Center), maxLines = 1)
                RemoteImage(ep.still, ep.name, Modifier.fillMaxSize(), ContentScale.Crop, maxPx = 300)
                if (progress != null) {
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(MaterialTheme.colorScheme.outline)) {
                        Box(Modifier.fillMaxWidth(progress.coerceIn(0.03f, 1f)).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Txt("${ep.label} - ${ep.name}", cond(15.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 1)
                if (ep.overview.isNotBlank()) Txt(ep.overview, body(13.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                Txt(
                    listOfNotNull(ep.airDate.ifBlank { null }, ep.runtimeMin.takeIf { it > 0 }?.let { "$it MIN" }).joinToString(" - "),
                    labelCaps(10.sp, MaterialTheme.colorScheme.muted, 1.4.sp),
                    maxLines = 1,
                )
            }
            if (watched) Txt(stringResource(R.string.od_watched), labelCaps(11.sp, MaterialTheme.colorScheme.secondary, 1.6.sp), maxLines = 1)
            Spacer(Modifier.width(6.dp))
        }
    }
}
