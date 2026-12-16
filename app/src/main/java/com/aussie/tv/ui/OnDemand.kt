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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.aussie.tv.data.AppsRepository
import com.aussie.tv.data.Channel
import com.aussie.tv.data.MovieDetail
import com.aussie.tv.data.OnDemandRepository
import com.aussie.tv.data.OnDemandStore
import com.aussie.tv.data.PlayRequest
import com.aussie.tv.data.PlaybackStore
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.SeriesDetail
import com.aussie.tv.data.SeriesEpisode
import com.aussie.tv.data.SeriesShow
import com.aussie.tv.data.attempt
import com.aussie.tv.data.durationLabel

/** One poster in an on-demand grid: a provider movie, a series or a Debrid item. */
data class OdCard(
    val id: String,
    val title: String,
    val image: String?,
    val group: String,
    val rating: String? = null,
    val added: Long = 0L,
    val badge: String,
)

internal fun trailerUrl(raw: String?): String? {
    val value = raw?.trim().orEmpty()
    if (value.isBlank()) return null
    return if (value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)) {
        value
    } else {
        "https://www.youtube.com/watch?v=$value"
    }
}

private val TRAILER_ID = Regex("""[A-Za-z0-9_-]{6,}""")
private val TRAILER_IN_URL = Regex("""(?:[?&]v=|youtu\.be/|/embed/|/shorts/|/live/|/v/)([A-Za-z0-9_-]{6,})""")

/** "abc123", "https://youtu.be/abc123" or "...watch?v=abc123" to the video id; null for any other site. */
internal fun trailerId(raw: String?): String? {
    val value = raw?.trim().orEmpty()
    if (value.isBlank()) return null
    if (!value.startsWith("http://", ignoreCase = true) && !value.startsWith("https://", ignoreCase = true)) {
        return value.takeIf { TRAILER_ID.matches(it) }
    }
    return TRAILER_IN_URL.find(value)?.groupValues?.get(1)
}

/** Plays in-app first when [onTrailer] is provided (keeps trailers transient and isolated), else YouTube app. */
internal fun watchTrailer(context: android.content.Context, trailer: String?, onTrailer: (String) -> Unit) {
    val url = trailerUrl(trailer) ?: return
    val id = trailerId(url)
    if (id != null) {
        onTrailer(id)
    } else {
        AppsRepository.openYouTube(context, url)
    }
}

private fun runtime(seconds: Long): String {
    if (seconds <= 0) return ""
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    return if (h > 0) "${h}H ${m}M" else "${m} MIN"
}

/** Builds the play request for a provider movie. The id doubles as the resume key. */
fun Channel.toMovieRequest(detail: MovieDetail? = null): PlayRequest = PlayRequest(
    title = name,
    subtitle = "MOVIE - $group",
    url = url,
    headers = headers,
    mediaKey = id,
    mediaType = "movie",
    tmdbId = detail?.tmdbId,
    artUrl = detail?.backdrop ?: detail?.poster ?: logo,
)

@Composable
fun MovieDetailDialog(
    movie: Channel,
    prefs: Prefs,
    store: OnDemandStore,
    playback: PlaybackStore,
    canFindStreams: Boolean,
    onPlay: (PlayRequest) -> Unit,
    onFindStreams: () -> Unit,
    /** Plays the trailer in AUSSIE's own player when YouTube and a browser are both missing (L12). */
    onTrailer: (String) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var detail by remember(movie.id) { mutableStateOf<MovieDetail?>(null) }
    var loading by remember(movie.id) { mutableStateOf(movie.id.startsWith("xv:")) }
    LaunchedEffect(movie.id) {
        detail = attempt { OnDemandRepository.movieDetail(prefs, movie) }.getOrNull()
        loading = false
    }
    val version = store.version
    val favourite = version >= 0 && store.isFavourite(movie.id)
    val saved = playback.position(movie.id)
    val total = playback.duration(movie.id)
    val canResume = prefs.resumeEnabled && saved > 5_000L && !playback.watched(movie.id) &&
        (total <= 0L || saved < total - 10_000L)
    val info = detail

    fun start(fromStart: Boolean) {
        if (fromStart) playback.clearPosition(movie.id)
        store.touch(movie.id, movie.id)
        onPlay(movie.toMovieRequest(info))
    }

    // A title opens as a page of its own, not a floating box: full backdrop,
    // the facts and actions on one line, and the poster at the side.
    PageFrame(onDismiss = onDismiss) {
        RemoteImage(
            info?.backdrop ?: movie.logo,
            movie.name,
            Modifier.fillMaxSize(),
            ContentScale.Crop,
            maxPx = 1280,
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(MaterialTheme.colorScheme.background.copy(alpha = 0.45f), MaterialTheme.colorScheme.background.copy(alpha = 0.78f), MaterialTheme.colorScheme.background.copy(alpha = 0.96f)),
                ),
            ),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    listOf(MaterialTheme.colorScheme.background.copy(alpha = 0.72f), MaterialTheme.colorScheme.background.copy(alpha = 0.30f), Color.Transparent),
                ),
            ),
        )
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .pagePadding(),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                RemoteImage(
                    info?.poster ?: movie.logo,
                    movie.name,
                    Modifier.width(190.dp).aspectRatio(2f / 3f),
                    ContentScale.Crop,
                    maxPx = 560,
                )
                Column(Modifier.weight(1f)) {
                    Txt(movie.name, display(28.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp), maxLines = 2)
                    Spacer(Modifier.height(6.dp))
                    val meta = listOfNotNull(
                        info?.year?.ifBlank { null },
                        info?.durationSec?.let { runtime(it) }?.ifBlank { null },
                        (info?.rating ?: movie.rating)?.let { "$it" },
                        movie.group.uppercase(),
                    ).joinToString(" - ")
                    Txt(meta, labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
                    info?.genre?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(4.dp))
                        Txt(it, cond(12.sp, MaterialTheme.colorScheme.secondary, 1.2.sp), maxLines = 1)
                    }
                    Spacer(Modifier.height(10.dp))
                    Txt(
                        when {
                            loading -> "Loading details..."
                            info?.plot.isNullOrBlank() -> "No synopsis available."
                            else -> info.plot.orEmpty()
                        },
                        body(17.sp, MaterialTheme.colorScheme.onSurfaceVariant),
                        maxLines = 5,
                    )
                    info?.cast?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(6.dp))
                        Txt(stringResource(R.string.od_cast, it), body(14.sp, MaterialTheme.colorScheme.muted), maxLines = 2)
                    }
                    info?.director?.takeIf { it.isNotBlank() }?.let {
                        Txt(stringResource(R.string.od_directed_by, it), body(14.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                    }
                    if (canResume) {
                        Spacer(Modifier.height(6.dp))
                        Txt(
                            "Resume from ${durationLabel(saved / 1000)}" +
                                (if (total > 0) " of ${durationLabel(total / 1000)}" else ""),
                            labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.sp),
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.xs, vertical = Space.xxs),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (canResume) {
                            PrimaryButton(stringResource(R.string.od_resume), { start(false) }, glyph = Glyph.Play)
                            GhostButton(stringResource(R.string.od_start_over), { start(true) }, glyph = Glyph.Restart)
                        } else {
                            PrimaryButton(stringResource(R.string.od_play), { start(false) }, glyph = Glyph.Play)
                        }
                        GhostButton(stringResource(R.string.od_favourite), { store.toggleFavourite(movie.id) }, glyph = if (favourite) Glyph.Heart else Glyph.HeartOutline)
                        // A provider title can also be played from the cloud (H16).
                        if (canFindStreams) GhostButton(stringResource(R.string.od_find_streams), onFindStreams, glyph = Glyph.Search)
                        if (trailerUrl(info?.trailer) != null) {
                            GhostButton(stringResource(R.string.od_watch_trailer), { watchTrailer(context, info?.trailer, onTrailer) }, glyph = Glyph.Broadcast)
                        }
                        BackButton(onDismiss)
                    }
                }
            }
        }
    }
}

fun SeriesEpisode.toRequest(show: SeriesShow): PlayRequest = PlayRequest(
    title = "${show.name} - $label",
    subtitle = "$label - ${title.uppercase()}",
    url = url,
    headers = headers,
    mediaKey = key,
    mediaType = "show",
    season = season,
    episode = episode,
    artUrl = image ?: show.backdrop ?: show.cover,
)

/** The episode to offer first: half-watched, else the one after the last watched, else the first. */
private fun resumeEpisode(detail: SeriesDetail, playback: PlaybackStore): SeriesEpisode? {
    val all = detail.allEpisodes
    if (all.isEmpty()) return null
    all.firstOrNull { playback.position(it.key) > 5_000L && !playback.watched(it.key) }?.let { return it }
    val last = all.indexOfLast { playback.watched(it.key) }
    return if (last >= 0) all.getOrNull(last + 1) ?: all[last] else all.first()
}

@Composable
fun SeriesDetailDialog(
    show: SeriesShow,
    prefs: Prefs,
    store: OnDemandStore,
    playback: PlaybackStore,
    onPlay: (PlayRequest, List<PlayRequest>) -> Unit,
    /** Opens StreamFinder for this show (H16). */
    onFindStreams: (() -> Unit)? = null,
    /** Plays the trailer in AUSSIE's own player when YouTube and a browser are both missing (L12). */
    onTrailer: (String) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var detail by remember(show.id) { mutableStateOf<SeriesDetail?>(null) }
    var error by remember(show.id) { mutableStateOf<String?>(null) }
    var attempt by remember(show.id) { mutableStateOf(0) }
    var season by remember(show.id) { mutableStateOf<Int?>(null) }
    LaunchedEffect(show.id, attempt) {
        error = null
        com.aussie.tv.data.attempt { OnDemandRepository.seriesDetail(prefs, show) }
            .onSuccess { loaded ->
                detail = loaded
                if (season == null) {
                    season = resumeEpisode(loaded, playback)?.season ?: loaded.seasons.keys.firstOrNull()
                }
            }
            .onFailure { error = it.message ?: "The provider didn't respond." }
    }
    val version = store.version
    val favourite = version >= 0 && store.isFavourite(show.id)
    val loaded = detail
    val info = loaded?.show ?: show
    val next = loaded?.let { resumeEpisode(it, playback) }

    fun play(episode: SeriesEpisode) {
        val all = loaded?.allEpisodes.orEmpty()
        val index = all.indexOfFirst { it.key == episode.key }
        val upcoming = if (index < 0) emptyList() else all.drop(index + 1).take(30).map { it.toRequest(info) }
        store.touch(show.id, episode.key, "${episode.label} - ${episode.title}")
        onPlay(episode.toRequest(info), upcoming)
    }

    // Same page treatment for a provider series: backdrop, facts and actions, then
    // the season picker and the episode list, which takes the rest of the page.
    PageFrame(onDismiss = onDismiss) {
        RemoteImage(info.backdrop, info.name, Modifier.fillMaxSize(), ContentScale.Crop, maxPx = 1280)
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(MaterialTheme.colorScheme.background.copy(alpha = 0.45f), MaterialTheme.colorScheme.background.copy(alpha = 0.78f), MaterialTheme.colorScheme.background.copy(alpha = 0.96f)),
                ),
            ),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    listOf(MaterialTheme.colorScheme.background.copy(alpha = 0.72f), MaterialTheme.colorScheme.background.copy(alpha = 0.30f), Color.Transparent),
                ),
            ),
        )
        Column(Modifier.fillMaxSize().pagePadding()) {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    RemoteImage(info.cover, info.name, Modifier.width(112.dp).aspectRatio(2f / 3f), ContentScale.Crop, maxPx = 420)
                    Column(Modifier.weight(1f)) {
                        Txt(info.name, display(26.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp), maxLines = 1)
                        val meta = listOfNotNull(
                            info.year.ifBlank { null },
                            loaded?.seasons?.size?.takeIf { it > 0 }?.let { if (it == 1) "1 SEASON" else "$it SEASONS" },
                            loaded?.allEpisodes?.size?.takeIf { it > 0 }?.let { "$it EPISODES" },
                            info.rating?.let { "$it" },
                            info.group.uppercase(),
                        ).joinToString(" - ")
                        Txt(meta, labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
                        if (info.genre.isNotBlank()) Txt(info.genre, cond(12.sp, MaterialTheme.colorScheme.secondary, 1.2.sp), maxLines = 1)
                        Spacer(Modifier.height(4.dp))
                        Txt(info.plot.ifBlank { stringResource(R.string.od_no_synopsis) }, body(15.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 3)
                        if (info.cast.isNotBlank()) Txt(stringResource(R.string.od_cast_label, info.cast), body(13.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                        Spacer(Modifier.height(8.dp))
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.xs, vertical = Space.xxs),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (next != null) {
                                val started = playback.position(next.key) > 5_000L ||
                                    loaded.allEpisodes.orEmpty().any { playback.watched(it.key) }
                                PrimaryButton(
                                    "${if (started) "resume" else "play"} ${next.label}",
                                    { play(next) },
                                    glyph = Glyph.Play,
                                )
                            }
                            GhostButton(stringResource(R.string.od_favourite), { store.toggleFavourite(show.id) }, glyph = if (favourite) Glyph.Heart else Glyph.HeartOutline)
                            if (onFindStreams != null) {
                                GhostButton(stringResource(R.string.od_find_streams), onFindStreams, glyph = Glyph.Search)
                            }
                            if (trailerUrl(loaded?.trailer) != null) {
                                GhostButton(stringResource(R.string.od_watch_trailer), { watchTrailer(context, loaded?.trailer, onTrailer) }, glyph = Glyph.Broadcast)
                            }
                            BackButton(onDismiss)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                when {
                    error != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Txt(
                            "Episodes unavailable. $error",
                            body(16.sp, MaterialTheme.colorScheme.error),
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                        )
                        GhostButton(stringResource(R.string.action_try_again), { attempt++ }, glyph = Glyph.Refresh)
                    }
                    loaded == null -> Txt(stringResource(R.string.episodes_loading), cond(12.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
                    loaded.seasons.isEmpty() -> Txt(stringResource(R.string.episodes_none), body(16.sp, MaterialTheme.colorScheme.onSurfaceVariant))
                    else -> {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(horizontal = Space.xs, vertical = Space.xxs),
                        ) {
                            items(loaded.seasons.keys.toList(), key = { it }, contentType = { "season" }) { number ->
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
                                    Box(Modifier.fillMaxHeight().padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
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
                        Spacer(Modifier.height(6.dp))
                        val episodes = loaded.seasons[season] ?: loaded.seasons.values.first()
                        LazyColumn(
                            Modifier.fillMaxWidth().weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(horizontal = Space.xs, vertical = Space.xxs),
                        ) {
                            items(episodes.distinctBy { it.key }, key = { it.key }) { episode ->
                                EpisodeRow(episode, playback, isNext = episode.key == next?.key) { play(episode) }
                            }
                        }
                    }
                }
            }
    }
}

@Composable
private fun EpisodeRow(episode: SeriesEpisode, playback: PlaybackStore, isNext: Boolean, onClick: () -> Unit) {
    val watched = playback.watched(episode.key)
    val position = playback.position(episode.key)
    val total = playback.duration(episode.key).takeIf { it > 0 } ?: (episode.durationSec * 1000)
    Focusable(
        modifier = Modifier.fillMaxWidth().height(72.dp),
        shape = RoundedCornerShape(Radii.sm),
        baseBorder = if (isNext) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant,
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.row,
        onClick = onClick,
    ) {
        Row(Modifier.fillMaxSize().padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.fillMaxHeight().aspectRatio(16f / 9f).background(MaterialTheme.colorScheme.background.copy(alpha = 0.4f))) {
                Txt("E${episode.episode}", cond(16.sp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), 1.sp), modifier = Modifier.align(Alignment.Center), maxLines = 1)
                RemoteImage(episode.image, episode.title, Modifier.fillMaxSize(), ContentScale.Crop, maxPx = 320)
                if (position > 0 && total > 0 && !watched) {
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f))) {
                        Box(
                            Modifier.fillMaxWidth((position.toFloat() / total).coerceIn(0.02f, 1f))
                                .fillMaxHeight().background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Txt("${episode.label} - ${episode.title}", cond(15.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 1)
                if (episode.plot.isNotBlank()) Txt(episode.plot, body(13.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                if (episode.durationSec > 0) Txt(runtime(episode.durationSec), labelCaps(10.sp, MaterialTheme.colorScheme.muted, 1.4.sp), maxLines = 1)
            }
            Spacer(Modifier.width(10.dp))
            when {
                watched -> Txt(stringResource(R.string.od_watched), labelCaps(11.sp, MaterialTheme.colorScheme.secondary, 1.6.sp), maxLines = 1)
                isNext -> Txt(stringResource(R.string.od_up_next), labelCaps(11.sp, MaterialTheme.colorScheme.primary, 1.6.sp), maxLines = 1)
            }
            Spacer(Modifier.width(6.dp))
        }
    }
}
