package com.aussie.tv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

data class CollectionItem(
    val id: String,
    val mediaType: String,
    val title: String,
    val posterUrl: String?,
    val backdropUrl: String?,
    val source: String,
    val tmdbId: Long? = null,
)

data class CollectionRow(
    val key: String,
    val title: String,
    val items: List<CollectionItem>,
)

object Holiday {
    /** Seasonal genre that should be promoted to the top rail. */
    fun promotedGenreId(month: Int): Int? = when (month) {
        10 -> 27   // Horror
        12 -> 10751 // Family
        2 -> 10749 // Romance
        else -> null
    }

    fun promotedGenreName(month: Int): String = when (month) {
        10 -> "Horror season"
        12 -> "Holiday family favourites"
        2 -> "Valentine's"
        else -> "Seasonal"
    }
}

object CollectionsRepository {

    /** Curated genre rails shown on the collections page. */
    private val GENRE_RAILS = listOf(
        28 to "Action",
        878 to "Sci-Fi",
        27 to "Horror",
        35 to "Comedy",
        18 to "Drama",
        16 to "Animation",
        53 to "Thriller",
        10749 to "Romance",
        99 to "Documentary",
        12 to "Adventure",
    )

    /**
     * A rail previews at most this many titles per media type — one full mosaic
     * page at [com.aussie.tv.ui.DenseColumns] columns. Deep sources (a 5000-item
     * debrid account) must not bury the tab; the wall is a curated head, not the
     * whole library.
     */
    internal const val ROW_CAP = 42

    suspend fun build(prefs: Prefs, debrid: List<DebridItem>, iptv: IptvData?): List<CollectionRow> =
        withContext(Dispatchers.IO) {
            val rows = ArrayList<CollectionRow>()
            if (!prefs.collectionsEnabled) return@withContext rows

            // Trending
            if (prefs.hasMetadata) {
                attempt {
                    val items = MetadataRepository.trending(prefs, "all").map { it.toItem("tmdb") }
                    if (items.isNotEmpty()) rows.add(CollectionRow("trending", "Trending now", items))
                }
            }

            // Watchlist + recommendations + calendar (Trakt). Opening a Trakt
            // row means finding its title in TMDB, so it needs a metadata key.
            if (prefs.hasTrakt && prefs.hasMetadata) {
                attempt {
                    val items = TraktSession.call(prefs) { p ->
                        TraktRepository.watchlistMovies(p) + TraktRepository.watchlistShows(p)
                    }
                        .map { it.toCollectionItem() }
                        .take(ROW_CAP)
                    if (items.isNotEmpty()) rows.add(CollectionRow("watchlist", "Your watchlist", items))
                }
                attempt {
                    val items = TraktSession.call(prefs) { p ->
                        TraktRepository.recommendationsMovies(p) + TraktRepository.recommendationsShows(p)
                    }
                        .map { it.toCollectionItem() }
                        .take(ROW_CAP)
                    if (items.isNotEmpty()) rows.add(CollectionRow("recommended", "Picked for you", items))
                }
                attempt {
                    val entries = TraktSession.call(prefs) { p -> TraktRepository.calendarShows(p, 14) }
                    val items = entries.map {
                        CollectionItem("trakt:${it.title}:${it.episode}", "tv", it.title, null, null, "trakt")
                    }
                    if (items.isNotEmpty()) rows.add(CollectionRow("calendar", "Airing soon", items))
                }
            }

            // Debrid cloud library. An account can hold thousands of releases, so
            // the row previews the newest ROW_CAP; everything else still plays
            // from MY LIST and CONTINUE WATCHING.
            if (debrid.isNotEmpty()) {
                // A cloud release can be a film or a show: its detail page decides.
                val items = debrid.take(ROW_CAP).map { d ->
                    CollectionItem(d.key, "cloud", d.title, null, null, "debrid")
                }
                rows.add(CollectionRow("cloud", "Your library", items))
            }

            // Live sports
            iptv?.let { data ->
                val sports = Sports.channels(data)
                if (sports.isNotEmpty()) {
                    val items = sports.take(ROW_CAP).map { c ->
                        CollectionItem(c.id, "live", c.name, c.logo, null, "iptv")
                    }
                    rows.add(CollectionRow("sports", "Live sports", items))
                }
            }

            // Genre rails (parallel). Each rail asks TMDB once per media type so the
            // TV tab gets genre browsing too; the tab filter splits the row, and each
            // half is capped so every wall is the same visual weight.
            if (prefs.hasMetadata) {
                val promoted = Holiday.promotedGenreId(java.time.LocalDate.now().monthValue)
                val ordered = if (promoted != null) listOf(promoted to Holiday.promotedGenreName(java.time.LocalDate.now().monthValue)) + GENRE_RAILS.filter { it.first != promoted } else GENRE_RAILS
                coroutineScope {
                    val jobs = ordered.map { (id, name) ->
                        async {
                            attempt {
                                val films = MetadataRepository.discover(prefs, "movie", id).map { it.toItem("tmdb") }
                                val shows = MetadataRepository.discover(prefs, "tv", id).map { it.toItem("tmdb") }
                                val items = films.take(ROW_CAP) + shows.take(ROW_CAP)
                                if (items.isNotEmpty()) CollectionRow("genre_$id", name, items) else null
                            }.getOrNull()
                        }
                    }
                    jobs.awaitAll().filterNotNull().forEach { rows.add(it) }
                }
            }

            rows
        }

    private fun TmdbTitle.toItem(source: String) = CollectionItem(
        id = "$mediaType:$id",
        mediaType = mediaType,
        title = title,
        posterUrl = posterUrl,
        backdropUrl = backdropUrl,
        source = source,
        tmdbId = id,
    )

}

/**
 * A Trakt row opens by its own TMDB id when it has one, else by name. The id
 * carries the media type: Trakt numbers movies and shows in separate
 * sequences, and the merged row's key must stay unique across both.
 */
internal fun TraktItem.toCollectionItem() = CollectionItem(
    id = "$mediaType:$id",
    mediaType = if (mediaType == "movie") "movie" else "tv",
    title = title,
    posterUrl = thumb,
    backdropUrl = null,
    source = "trakt",
    tmdbId = tmdbId?.toLong(),
)
