package com.aussie.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aussie.tv.data.DebridRepository
import com.aussie.tv.data.PlaybackMeta
import com.aussie.tv.data.StreamQualityUtils
import com.aussie.tv.data.attempt
import com.aussie.tv.data.sizeGuess
import com.aussie.tv.data.PlayRequest
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.ScrapedStream
import androidx.compose.ui.res.stringResource
import com.aussie.tv.R
import com.aussie.tv.data.ScraperRepository
import com.aussie.tv.data.SearchText
import com.aussie.tv.data.bytesLabel
import com.aussie.tv.data.playabilityRank
import com.aussie.tv.data.qualityRank
import com.aussie.tv.data.resolutionRank
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Find Streams: asks every configured addon and public index at once, then
 * shows what came back. Cached releases sort first, but nothing is hidden:
 * direct links play as they are, magnets need a debrid key, and a series can
 * ask for one episode.
 */
@Composable
fun StreamFinder(
    prefs: Prefs,
    onDismiss: () -> Unit,
    onPlay: (PlayRequest) -> Unit,
    initialQuery: String = "",
    initialType: String = "movie",
    initialSeason: Int = 1,
    initialEpisode: Int = 1,
) {
    val fieldState = rememberTextFieldState(initialQuery)
    var results by remember { mutableStateOf<List<ScrapedStream>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var searched by remember { mutableStateOf(false) }
    var mediaType by remember { mutableStateOf(if (initialType == "series") "series" else "movie") }
    var season by remember { mutableStateOf(initialSeason.coerceIn(1, 60)) }
    var episode by remember { mutableStateOf(initialEpisode.coerceIn(1, 99)) }
    var resolving by remember { mutableStateOf<String?>(null) }
    // A failed pick is reported above the list, which stays so another source is one press away (H16).
    var pickError by remember { mutableStateOf<String?>(null) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var resolveJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val downFocus = remember { FocusRequester() }
    // Captured here because the lambdas below run outside composition.
    val providerErrorClip = stringResource(R.string.od_provider_error_clip)
    val needsDebrid = stringResource(R.string.od_need_debrid)
    val directTemplate = stringResource(R.string.streamfinder_direct, "\uFFFD")

    fun closeFinder() {
        searchJob?.cancel()
        resolveJob?.cancel()
        onDismiss()
    }

    DisposableEffect(Unit) {
        onDispose {
            searchJob?.cancel()
            resolveJob?.cancel()
        }
    }

    // The field takes focus for a blank entry only; an automatic search leaves
    // the results navigable straight away instead (H16).
    LaunchedEffect(Unit) {
        delay(120)
        if (initialQuery.isBlank()) runCatching { focus.requestFocus() }
    }

    LaunchedEffect(initialQuery) {
        if (initialQuery.isNotBlank() && fieldState.text.toString() != initialQuery) {
            fieldState.setTextAndPlaceCursorAtEnd(initialQuery)
        }
    }

    LaunchedEffect(initialType, initialSeason, initialEpisode) {
        mediaType = if (initialType == "series") "series" else "movie"
        season = initialSeason.coerceIn(1, 60)
        episode = initialEpisode.coerceIn(1, 99)
    }

    var searchToken by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    // Opened with a query (always the case from Films & Series metadata) means
    // "find streams for this": the search runs on entry and the form is never
    // shown, only the source list, like the player's Sources sheet (H16).
    val auto = remember { initialQuery.isNotBlank() }
    var autoRan by remember { androidx.compose.runtime.mutableStateOf(false) }

    fun search() {
        val raw = fieldState.text.toString().trim()
        if (raw.isBlank()) return
        val phrase = SearchText.searchPhrase(raw).ifBlank { raw }
        val imdbId = SearchText.imdbId(raw)
        // Captured now: a type changed mid-search must not mix two result sets.
        val type = mediaType
        val seasonNo = if (type == "series") season else null
        val episodeNo = if (type == "series") episode else null
        // A new search supersedes the one in flight, so results can never land out of order (H16).
        searchJob?.cancel()
        val myToken = ++searchToken
        loading = true
        error = null
        pickError = null
        searched = true
        results = emptyList()
        searchJob = scope.launch {
            try {
                attempt {
                    when {
                        type != "series" -> ScraperRepository.streamsForQuery(prefs, if (imdbId != null) imdbId else phrase, type)
                        imdbId != null && seasonNo != null && episodeNo != null ->
                            ScraperRepository.streamsForEpisode(prefs, imdbId, seasonNo, episodeNo)
                        // A series by name keeps its episode in the query, so single-episode
                        // releases surface beside the season packs (H16).
                        else -> coroutineScope {
                            val tag = "S${(seasonNo ?: 1).toString().padStart(2, '0')}E${(episodeNo ?: 1).toString().padStart(2, '0')}"
                            val packs = async { ScraperRepository.streamsForQuery(prefs, phrase, "series") }
                            val singles = async { ScraperRepository.streamsForQuery(prefs, "$phrase $tag", "series") }
                            (packs.await() + singles.await()).distinctBy { it.identity }
                        }
                    }
                }
                    .onSuccess { list ->
                        val sorted = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                            list
                                .filter { it.infoHash != null || it.url.startsWith("http") }
                                .filter { matchesEpisode(it, seasonNo, episodeNo) }
                                .distinctBy { it.identity }
                                .sortedWith(StreamQualityUtils.rankComparator())
                        }
                        if (searchToken == myToken) results = sorted
                    }
                    .onFailure { if (searchToken == myToken) error = it.message ?: "Sources aren't responding." }
            } finally {
                if (searchToken == myToken) loading = false
            }
        }
    }

    fun open(stream: ScrapedStream) {
        if (resolving != null) return
        val seasonNo = if (mediaType == "series") season else null
        val episodeNo = if (mediaType == "series") episode else null
        val imdbHint = SearchText.imdbId(fieldState.text.toString())
        if (StreamQualityUtils.isDirectHttp(stream)) {
            // Pre-resolve addon redirects once and reject provider error clips.
            resolving = stream.title
            pickError = null
            resolveJob?.cancel()
            resolveJob = scope.launch {
                try {
                    val resolved = StreamQualityUtils.resolveReal(stream)
                    if (resolved == null) {
                        pickError = providerErrorClip
                        return@launch
                    }
                    val base = PlayRequest(
                        title = stream.title,
                        subtitle = directTemplate.replace("\uFFFD", stream.addon),
                        url = resolved.url,
                        headers = resolved.headers,
                        imdbId = imdbHint,
                        mediaType = if (mediaType == "series") "show" else "movie",
                        season = seasonNo,
                        episode = episodeNo,
                    )
                    val enriched = attempt { PlaybackMeta.enrich(prefs, base, stream.filename ?: stream.title) }.getOrDefault(base)
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    onPlay(enriched)
                    closeFinder()
                } finally {
                    resolving = null
                }
            }
            return
        }
        if (!prefs.hasDebrid) {
            pickError = needsDebrid
            return
        }
        val magnet = stream.url.takeIf { it.startsWith("magnet:") }
            ?: "magnet:?xt=urn:btih:${stream.infoHash.orEmpty()}"
        resolving = stream.title
        pickError = null
        resolveJob?.cancel()
        resolveJob = scope.launch {
            try {
                attempt {
                    val resolved = DebridRepository.resolveMagnet(
                        prefs = prefs,
                        magnet = magnet,
                        title = stream.title,
                        season = seasonNo,
                        episode = episodeNo,
                        fileIdx = stream.fileIdx,
                        filename = stream.filename,
                        infoHash = stream.infoHash,
                    )
                    val withIds = resolved.copy(
                        imdbId = imdbHint ?: resolved.imdbId,
                        mediaType = if (mediaType == "series") "show" else resolved.mediaType ?: "movie",
                        season = seasonNo ?: resolved.season,
                        episode = episodeNo ?: resolved.episode,
                    )
                    attempt { PlaybackMeta.enrich(prefs, withIds, stream.filename ?: stream.title) }.getOrDefault(withIds)
                }
                    .onSuccess { play ->
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        onPlay(play)
                        closeFinder()
                    }
                    // The list stays on screen: another source is still one press away (H16).
                    .onFailure { pickError = it.message ?: "This source couldn't be prepared." }
            } finally {
                resolving = null
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!autoRan && auto) {
            autoRan = true
            search()
        }
    }
    val cachedCount = results.count { it.cached }

    // A page, not a top-aligned dialog: the half-screen cap left no room for the
    // source list under the field and the buttons on a 960 x 540 panel.
    PageFrame(onDismiss = ::closeFinder) {
        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .pagePadding(),
        ) {
            Txt(stringResource(R.string.streamfinder_title), display(30.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 1)
            Txt(
                if (auto) initialQuery else "All sources, with cached results shown first",
                labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.sp),
                maxLines = 1,
            )
            Spacer(Modifier.height(14.dp))
            if (!auto) {
                var fieldFocused by remember { mutableStateOf(false) }
                Box(
                Modifier
                    .fillMaxWidth()
                    .border(
                        if (fieldFocused) 2.dp else 1.dp,
                        if (fieldFocused) MaterialTheme.colorScheme.focus else MaterialTheme.colorScheme.outline,
                        RoundedCornerShape(Radii.sm),
                    )
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.4f), RoundedCornerShape(Radii.sm))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                if (fieldState.text.isEmpty()) {
                    Txt(stringResource(R.string.streamfinder_hint), body(17.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                }
                BasicTextField(
                    state = fieldState,
                    // DOWN leaves the field for the Search button: the field must not trap the remote (H16).
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .onFocusChanged { fieldFocused = it.isFocused }
                        .leaveFieldOnDown(downFocus),
                    textStyle = body(18.sp, MaterialTheme.colorScheme.onSurface),
                    lineLimits = TextFieldLineLimits.SingleLine,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    onKeyboardAction = { search() },
                )
            }
            }
            if (!auto) {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SegmentBar(listOf("MOVIE", "SERIES"), if (mediaType == "series") "SERIES" else "MOVIE") {
                        mediaType = if (it == "SERIES") "series" else "movie"
                    }
                    PrimaryButton(stringResource(R.string.streamfinder_search), { search() }, modifier = Modifier.focusRequester(downFocus), glyph = Glyph.Search)
                    BackButton(::closeFinder)
                }
                if (mediaType == "series") {
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Txt(stringResource(R.string.streamfinder_season), labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
                        GhostButton("", { if (season > 1) season-- }, glyph = Glyph.Minus)
                        Txt("$season", cond(17.sp, MaterialTheme.colorScheme.onSurface, 1.sp), maxLines = 1)
                        GhostButton("", { if (season < 60) season++ }, glyph = Glyph.Plus)
                        Spacer(Modifier.width(16.dp))
                        Txt(stringResource(R.string.streamfinder_episode), labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
                        GhostButton("", { if (episode > 1) episode-- }, glyph = Glyph.Minus)
                        Txt("$episode", cond(17.sp, MaterialTheme.colorScheme.onSurface, 1.sp), maxLines = 1)
                        GhostButton("", { if (episode < 99) episode++ }, glyph = Glyph.Plus)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            when {
                loading -> Txt(stringResource(R.string.streamfinder_searching), cond(13.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
                error != null -> Txt(error ?: "", body(18.sp, MaterialTheme.colorScheme.error), maxLines = 3)
                searched && results.isEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Txt(
                        stringResource(R.string.od_no_sources_hint),
                        body(18.sp, MaterialTheme.colorScheme.onSurfaceVariant),
                        maxLines = 3,
                    )
                    PrimaryButton(stringResource(R.string.od_search_again), { search() }, glyph = Glyph.Refresh)
                }
                // The list takes what is left under the field and the buttons and
                // scrolls inside that, so the header and Back never clip (H16).
                results.isNotEmpty() -> LazyColumn(
                    Modifier.fillMaxWidth().weight(1f, fill = false)
                        .padding(horizontal = Space.xs, vertical = Space.xxs),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // The list stays while a pick is prepared or after one fails, so
                    // another source is always one press away (H16).
                    item(key = "head") {
                        Txt(
                            if (resolving != null) "Opening ${resolving.orEmpty().take(42)}..." else "${results.size} SOURCES - $cachedCount CACHED",
                            labelCaps(11.sp, MaterialTheme.colorScheme.secondary, 1.6.sp),
                            maxLines = 1,
                        )
                    }
                    pickError?.let { message ->
                        item(key = "pickError") {
                            Spacer(Modifier.height(6.dp))
                            Txt(message, body(14.sp, MaterialTheme.colorScheme.error), maxLines = 3)
                        }
                    }
                    items(results.take(80), key = { it.identity }) { stream -> openRow(stream, prefs) { open(stream) } }
                }
            }
            if (auto) {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BackButton(::closeFinder)
                }
            }
        }
    }
}

/** One source row: release name, where it came from, and what it needs. */
@Composable
private fun openRow(stream: ScrapedStream, prefs: Prefs, onClick: () -> Unit) {
    val direct = stream.infoHash.isNullOrBlank() ||
        (stream.isDebrid && (stream.url.startsWith("http://", ignoreCase = true) || stream.url.startsWith("https://", ignoreCase = true)))
    val status = when {
        direct -> "DIRECT"
        stream.cached -> "CACHED"
        prefs.hasDebrid -> "DEBRID"
        else -> "KEY REQUIRED"
    }
    val statusColor = when {
        direct -> MaterialTheme.colorScheme.secondary
        stream.cached -> MaterialTheme.colorScheme.primary
        prefs.hasDebrid -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.muted
    }
    val badges = StreamQualityUtils.formatBadges(stream.filename ?: stream.title)
    val size = stream.sizeGuess()
    Focusable(
        modifier = Modifier.fillMaxWidth().height(58.dp),
        shape = RoundedCornerShape(Radii.sm),
        focusBorder = MaterialTheme.colorScheme.focus,
        scaleTo = FocusScale.row,
        onClick = onClick,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlyphIcon(Glyph.Play, 16.dp, if (stream.cached || direct) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.muted)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Txt(stream.title, cond(14.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 1)
                Txt(
                    listOfNotNull(
                        stream.addon,
                        badges.joinToString(" ").takeIf { it.isNotBlank() },
                        bytesLabel(size).takeIf { size > 0L },
                    ).joinToString(" \u00B7 "),
                    labelCaps(11.sp, MaterialTheme.colorScheme.muted, 1.sp),
                    maxLines = 1,
                )
            }
            Txt(status, labelCaps(11.sp, statusColor, 1.4.sp), maxLines = 1)
        }
    }
}

/**
 * The ranked source list for what is playing now. The player's "more sources"
 * button opens it, so a failed or refused stream is one press away from a
 * manual pick. Back never opens it: Back leaves the picture.
 */
@Composable
fun SourcesDialog(
    prefs: Prefs,
    title: String,
    sources: List<ScrapedStream>,
    busy: String?,
    onPlay: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    // One Back closes this list, over live playback too. Without it, Back reaches
    // the player handler behind the dialog and the list can only be closed with the button.
    BackHandler { onDismiss() }
    // It is the player's "more sources" sheet: it has to draw over the picture (H16).
    DialogFrame(onDismiss = onDismiss, width = 840.dp, allowOverPlayer = true) {
        Txt(stringResource(R.string.streamfinder_sources), display(30.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 1)
        Txt(title.uppercase(), labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
        Spacer(Modifier.height(12.dp))
        if (busy != null) {
            Txt(stringResource(R.string.streamfinder_opening, busy.take(42)), cond(12.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
            Spacer(Modifier.height(8.dp))
        }
        if (sources.isEmpty()) {
            Txt(stringResource(R.string.streamfinder_none), body(18.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 1)
        } else {
            // What is left under the header and the Back row: the list scrolls
            // inside it, so the buttons stay on screen on a 540 dp panel.
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false)
                    .padding(horizontal = Space.xs, vertical = Space.xxs),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(sources.take(20), key = { _, stream -> stream.identity }) { index, stream ->
                    openRow(stream, prefs) { onPlay(index) }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BackButton(onDismiss)
        }
    }
}

/** A release that names another episode must not be offered for this one. */
private fun matchesEpisode(stream: ScrapedStream, season: Int?, episode: Int?): Boolean {
    if (season == null || episode == null) return true
    val named = PlaybackMeta.episodeOf(stream.filename ?: stream.title) ?: return true
    return named.first == season && named.second == episode
}
