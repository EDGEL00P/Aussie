package com.aussie.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aussie.tv.data.DebridRepository
import com.aussie.tv.data.PlaybackMeta
import com.aussie.tv.data.attempt
import com.aussie.tv.data.PlayRequest
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.ScrapedStream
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
) {
    val fieldState = rememberTextFieldState(initialQuery)
    var results by remember { mutableStateOf<List<ScrapedStream>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var searched by remember { mutableStateOf(false) }
    var mediaType by remember { mutableStateOf(if (initialType == "series") "series" else "movie") }
    var season by remember { mutableStateOf(1) }
    var episode by remember { mutableStateOf(1) }
    var resolving by remember { mutableStateOf<String?>(null) }
    // A failed pick is reported above the list, which stays so another source is one press away (H16).
    var pickError by remember { mutableStateOf<String?>(null) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val downFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        delay(120)
        runCatching { focus.requestFocus() }
    }

    LaunchedEffect(initialQuery) {
        if (initialQuery.isNotBlank() && fieldState.text.toString() != initialQuery) {
            fieldState.setTextAndPlaceCursorAtEnd(initialQuery)
        }
    }

    LaunchedEffect(initialType) {
        mediaType = if (initialType == "series") "series" else "movie"
    }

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
                        results = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                            list
                                .filter { it.infoHash != null || it.url.startsWith("http") }
                                .filter { matchesEpisode(it, seasonNo, episodeNo) }
                                .distinctBy { it.identity }
                                .sortedWith(
                                    compareByDescending<ScrapedStream> { it.cached }
                                        .thenByDescending { it.playabilityRank() }
                                        .thenByDescending { it.resolutionRank() }
                                        .thenByDescending { it.qualityRank() }
                                        .thenByDescending { it.relevance },
                                )
                        }
                    }
                    .onFailure { error = it.message ?: "Sources aren't responding." }
            } finally {
                loading = false
            }
        }
    }

    fun open(stream: ScrapedStream) {
        if (resolving != null) return
        val seasonNo = if (mediaType == "series") season else null
        val episodeNo = if (mediaType == "series") episode else null
        val hash = stream.infoHash
        if (hash.isNullOrBlank()) {
            // A direct link needs no account at all.
            onDismiss()
            onPlay(
                PlayRequest(
                    title = stream.title,
                    subtitle = "DIRECT - ${stream.addon}",
                    url = stream.url,
                ),
            )
            return
        }
        if (!prefs.hasDebrid) {
            pickError = "This source needs a debrid service. Add a TorBox or Real-Debrid key in Options."
            return
        }
        val magnet = stream.url.takeIf { it.startsWith("magnet:") }
            ?: "magnet:?xt=urn:btih:$hash"
        resolving = stream.title
        pickError = null
        scope.launch {
            try {
                attempt {
                    DebridRepository.resolveMagnet(
                        prefs = prefs,
                        magnet = magnet,
                        title = stream.title,
                        season = seasonNo,
                        episode = episodeNo,
                        fileIdx = stream.fileIdx,
                        filename = stream.filename,
                        infoHash = hash,
                    )
                }
                    .onSuccess { play ->
                        onDismiss()
                        onPlay(play)
                    }
                    // The list stays on screen: another source is still one press away (H16).
                    .onFailure { pickError = it.message ?: "This source couldn't be prepared." }
            } finally {
                resolving = null
            }
        }
    }

    val cachedCount = results.count { it.cached }

    DialogFrame(onDismiss = onDismiss, width = 840.dp) {
        Txt("Find Streams", display(30.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 1)
        Txt(
            "All sources, with cached results shown first",
            slab(11.sp, MaterialTheme.colorScheme.primary, 2.sp),
            maxLines = 1,
        )
        Spacer(Modifier.height(14.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), RoundedCornerShape(Radii.sm))
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.4f))
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            if (fieldState.text.isEmpty()) {
                Txt("Enter a title, release name, or IMDb ID (for example, tt1375666)", body(17.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
            }
            BasicTextField(
                state = fieldState,
                // DOWN leaves the field for the Search button: the field must not trap the remote (H16).
                modifier = Modifier.fillMaxWidth().focusRequester(focus).leaveFieldOnDown(downFocus),
                textStyle = body(18.sp, MaterialTheme.colorScheme.onSurface),
                lineLimits = TextFieldLineLimits.SingleLine,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                onKeyboardAction = { search() },
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SegmentBar(listOf("MOVIE", "SERIES"), if (mediaType == "series") "SERIES" else "MOVIE") {
                mediaType = if (it == "SERIES") "series" else "movie"
            }
            PrimaryButton("Search", { search() }, modifier = Modifier.focusRequester(downFocus), glyph = Glyph.Search)
            BackButton(onDismiss)
        }
        if (mediaType == "series") {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Txt("SEASON", slab(11.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
                GhostButton("", { if (season > 1) season-- }, glyph = Glyph.Minus)
                Txt("$season", cond(17.sp, MaterialTheme.colorScheme.onSurface, 1.sp), maxLines = 1)
                GhostButton("", { if (season < 60) season++ }, glyph = Glyph.Plus)
                Spacer(Modifier.width(16.dp))
                Txt("EPISODE", slab(11.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
                GhostButton("", { if (episode > 1) episode-- }, glyph = Glyph.Minus)
                Txt("$episode", cond(17.sp, MaterialTheme.colorScheme.onSurface, 1.sp), maxLines = 1)
                GhostButton("", { if (episode < 99) episode++ }, glyph = Glyph.Plus)
            }
        }
        Spacer(Modifier.height(14.dp))
        when {
            loading -> Txt("Searching sources...", cond(13.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
            error != null -> Txt(error ?: "", body(18.sp, MaterialTheme.colorScheme.error), maxLines = 3)
            searched && results.isEmpty() -> Txt(
                "No sources were found. Try a shorter title or an IMDb ID.",
                body(18.sp, MaterialTheme.colorScheme.onSurfaceVariant),
                maxLines = 3,
            )
            results.isNotEmpty() -> Column(
                Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // The list stays while a pick is prepared or after one fails, so
                // another source is always one press away (H16).
                Txt(
                    if (resolving != null) "Opening ${resolving.orEmpty().take(42)}..." else "${results.size} SOURCES - $cachedCount CACHED",
                    slab(11.sp, MaterialTheme.colorScheme.secondary, 1.6.sp),
                    maxLines = 1,
                )
                pickError?.let {
                    Spacer(Modifier.height(6.dp))
                    Txt(it, body(14.sp, MaterialTheme.colorScheme.error), maxLines = 3)
                }
                results.take(80).forEach { stream -> openRow(stream, prefs) { open(stream) } }
            }
        }
    }
}

/** One source row: release name, where it came from, and what it needs. */
@Composable
private fun openRow(stream: ScrapedStream, prefs: Prefs, onClick: () -> Unit) {
    val direct = stream.infoHash.isNullOrBlank()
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
    val quality = when (stream.resolutionRank()) {
        5 -> "4K"
        4 -> "1440P"
        3 -> "1080P"
        2 -> "720P"
        1 -> "SD"
        else -> ""
    }
    Focusable(
        modifier = Modifier.fillMaxWidth().height(58.dp),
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
                        quality.takeIf { it.isNotBlank() },
                        bytesLabel(stream.sizeBytes).takeIf { stream.sizeBytes > 0 },
                    ).joinToString(" - "),
                    slab(11.sp, MaterialTheme.colorScheme.muted, 1.sp),
                    maxLines = 1,
                )
            }
            Txt(status, slab(11.sp, statusColor, 1.4.sp), maxLines = 1)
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
        Txt("Sources", display(30.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 1)
        Txt(title.uppercase(), slab(11.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
        Spacer(Modifier.height(12.dp))
        if (busy != null) {
            Txt("Opening ${busy.take(42)}...", cond(12.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
            Spacer(Modifier.height(8.dp))
        }
        if (sources.isEmpty()) {
            Txt("No sources are available for this title.", body(18.sp, MaterialTheme.colorScheme.onSurfaceVariant), maxLines = 1)
        } else {
            Column(
                Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                sources.take(20).forEachIndexed { index, stream ->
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
