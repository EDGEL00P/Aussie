package com.aussie.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.aussie.tv.R
import com.aussie.tv.data.AppState
import com.aussie.tv.data.Channel
import com.aussie.tv.data.EpgDatabase
import com.aussie.tv.data.Program
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.SearchAction
import com.aussie.tv.data.SearchKind
import com.aussie.tv.data.UniversalHit
import com.aussie.tv.data.UniversalSearch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * One entry point for every index the launcher knows about. Results arrive
 * from [UniversalSearch] already fused, so the list stays globally ranked
 * instead of being grouped into unrelated vertical sections.
 */
@Composable
fun UniversalSearchDialog(
    prefs: Prefs,
    state: AppState,
    onDismiss: () -> Unit,
    onAction: (SearchAction) -> Unit,
) {
    val fieldState = rememberTextFieldState()
    val query = fieldState.text.toString()
    var results by remember { mutableStateOf<List<UniversalHit>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var answer by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val downFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val context = LocalContext.current
    val livePrefs by androidx.compose.runtime.rememberUpdatedState(prefs)

    // Build the EPG channel lookup off Main so opening Search on a 200k playlist never stalls a frame.
    var guideLookup by remember { mutableStateOf<((String) -> List<Pair<Channel, Program>>)?>(null) }
    LaunchedEffect(state.epgMatches, state.iptv) {
        val matches = state.epgMatches
        val iptvChannels = state.iptv?.channels.orEmpty()
        guideLookup = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            if (matches.isEmpty() || iptvChannels.isEmpty()) return@withContext null
            val byId = iptvChannels.associateBy { it.id }
            val byEpg = HashMap<String, Channel>()
            matches.forEach { match ->
                val epg = match.epgId ?: return@forEach
                val channel = byId[match.channelId] ?: return@forEach
                byEpg.putIfAbsent(epg, channel)
            }
            if (byEpg.isEmpty()) null else { phrase: String ->
                val now = System.currentTimeMillis()
                val past = (byEpg.values.maxOfOrNull { it.archiveDays } ?: 0) * 86_400_000L
                EpgDatabase.get(context)
                    .searchTitles(phrase, byEpg.keys, from = now - past, now = now, limit = 24)
                    .mapNotNull { (epg, program) -> byEpg[epg]?.let { it to program } }
            }
        }
    }

    LaunchedEffect(Unit) {
        delay(120)
        runCatching { focus.requestFocus() }
    }

    val liveGuideLookup by androidx.compose.runtime.rememberUpdatedState(guideLookup)
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var submitTick by remember { androidx.compose.runtime.mutableIntStateOf(0) }

    // Remote-friendly typing pause (750 ms) so typing on a TV remote doesn't fan out
    // between arrow presses; pressing the keyboard Search key runs immediately.
    LaunchedEffect(fieldState) {
        var lastSubmitted = 0
        snapshotFlow { fieldState.text.toString() to submitTick }.collectLatest { (raw, tick) ->
            val immediate = tick != lastSubmitted
            lastSubmitted = tick
            val phrase = raw.trim()
            if (phrase.length < 2) {
                results = emptyList()
                answer = null
                loading = false
                error = null
                return@collectLatest
            }
            loading = true
            error = null
            answer = null
            if (!immediate) delay(750)
            com.aussie.tv.data.attempt {
                val p = livePrefs
                val live = state.iptv?.channels.orEmpty()
                val vod = state.iptv?.movies.orEmpty()
                val shows = state.iptv?.series.orEmpty()
                val combined = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    if (vod.isEmpty()) live else live + vod
                }
                UniversalSearch.query(
                    prefs = p,
                    apps = state.apps,
                    channels = combined,
                    placeName = p.placeName,
                    raw = phrase,
                    guide = liveGuideLookup,
                    series = shows,
                )
            }.onSuccess {
                results = it
                com.aussie.tv.data.attempt { listState.scrollToItem(0) }
            }
                .onFailure { error = it.message ?: "Search is unavailable. Try again." }
            loading = false
            // A second opinion in a few words, from the viewer's language model.
            answer = if (phrase.length >= 3) com.aussie.tv.data.attempt {
                com.aussie.tv.data.Integrations.ask(livePrefs, phrase)
            }.getOrNull() else null
        }
    }

    DialogFrame(onDismiss = onDismiss, width = 840.dp, topAligned = true) {
        // One title line, one field, then results. The old header carried a
        // category line and a whole row of buttons, which with the keyboard up
        // left room for barely one result.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt("SEARCH", display(24.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 1)
            Spacer(Modifier.weight(1f))
            // The count shares the title line: on its own line it cost the
            // height of a whole result above the keyboard.
            if (results.isNotEmpty()) {
                Txt("${results.size} RESULTS", labelCaps(10.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.5.sp), maxLines = 1)
                Spacer(Modifier.width(12.dp))
            }
            // Always drawn, never conditional: a button that vanishes under the
            // focus ring would lose the viewer's place.
            GhostButton("Clear", { fieldState.setTextAndPlaceCursorAtEnd("") }, glyph = Glyph.Close)
        }
        Spacer(Modifier.height(8.dp))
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
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            if (fieldState.text.isEmpty()) {
                Txt("Search apps, channels, titles or locations...", body(16.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
            }
            BasicTextField(
                state = fieldState,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .onFocusChanged { fieldFocused = it.isFocused }
                    .leaveFieldOnDown(downFocus),
                textStyle = body(16.sp, MaterialTheme.colorScheme.onSurface),
                lineLimits = TextFieldLineLimits.SingleLine,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                onKeyboardAction = {
                    submitTick++
                    keyboard?.hide()
                },
            )
        }
        Spacer(Modifier.height(8.dp))
        answer?.let { text ->
            Txt(stringResource(R.string.search_ai_answer), labelCaps(11.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
            Spacer(Modifier.height(4.dp))
            Txt(text, body(16.sp, MaterialTheme.colorScheme.onSurface), maxLines = 4)
            Spacer(Modifier.height(10.dp))
        }
        when {
            error != null -> Txt(error ?: "", body(18.sp, MaterialTheme.colorScheme.error), maxLines = 3)
            query.trim().length < 2 -> Txt(
                "Enter at least two characters to search.",
                body(18.sp, MaterialTheme.colorScheme.onSurfaceVariant),
                maxLines = 2,
            )
            loading && results.isEmpty() -> Txt("Searching...", cond(13.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
            results.isEmpty() -> Txt(
                "No matches found. Try a title, app, channel, or IMDb ID.",
                body(18.sp, MaterialTheme.colorScheme.onSurfaceVariant),
                maxLines = 2,
            )
            else -> androidx.compose.foundation.lazy.LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .heightIn(max = 280.dp),
                contentPadding = PaddingValues(horizontal = Space.xs, vertical = Space.xxs),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(results.size, key = { idx -> "${idx}:${results[idx].kind}:${results[idx].title}" }) { index ->
                    val hit = results[index]
                    Focusable(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            // DOWN from the field lands on the best match and closes the IME.
                            .then(if (index == 0) Modifier.focusRequester(downFocus) else Modifier),
                        shape = RoundedCornerShape(Radii.sm),
                        focusBorder = MaterialTheme.colorScheme.focus,
                        scaleTo = FocusScale.row,
                        onFocus = { if (it) keyboard?.hide() },
                        onClick = { keyboard?.hide(); onAction(hit.action) },
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GlyphIcon(glyphFor(hit.kind), 18.dp, MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Txt(hit.title, cond(14.sp, MaterialTheme.colorScheme.onSurface, 0.6.sp), maxLines = 1)
                                Txt(hit.subtitle, labelCaps(10.sp, MaterialTheme.colorScheme.onSurfaceVariant, 1.sp), maxLines = 1)
                            }
                            hit.badge?.let { badge ->
                                Txt(badge, labelCaps(10.sp, MaterialTheme.colorScheme.secondary, 1.4.sp), maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun glyphFor(kind: SearchKind): Glyph = when (kind) {
    SearchKind.APP -> Glyph.Apps
    SearchKind.CHANNEL -> Glyph.Live
    SearchKind.PROGRAMME -> Glyph.Timer
    SearchKind.MOVIE -> Glyph.Cinema
    SearchKind.SHOW -> Glyph.Trophy
    SearchKind.PLACE -> Glyph.Weather
    SearchKind.ACTION -> Glyph.Search
}
