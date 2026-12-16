package com.aussie.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aussie.tv.R
import com.aussie.tv.data.PersonAward
import com.aussie.tv.data.PersonCredit
import com.aussie.tv.data.PersonDetail
import com.aussie.tv.data.PersonImage
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.TmdbCard
import com.aussie.tv.data.TmdbPeople
import com.aussie.tv.data.attempt

private enum class ActorTab(val label: String) {
    Overview("overview"),
    Filmography("filmography"),
    Awards("awards"),
    Media("media"),
    Similar("similar"),
}

/**
 * Cinematic actor page: portrait/backdrop hero, biography, and a filmography that
 * feels like a title shelf rather than a list. Data comes from TMDB; awards from
 * Wikidata (best effort, may be empty).
 */
@Composable
fun ActorDetailDialog(
    personId: Long,
    prefs: Prefs,
    onOpenTitle: (TmdbCard) -> Unit,
    onPerson: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var detail by remember(personId) { mutableStateOf<PersonDetail?>(null) }
    var error by remember(personId) { mutableStateOf<String?>(null) }
    var tab by remember(personId) { mutableStateOf(ActorTab.Overview) }
    var genre by remember(personId) { mutableStateOf("all") }
    var tagged by remember(personId) { mutableStateOf<List<PersonImage>>(emptyList()) }
    var similar by remember(personId) { mutableStateOf<List<com.aussie.tv.data.Collaborator>>(emptyList()) }

    LaunchedEffect(personId) {
        attempt { TmdbPeople.detail(prefs, personId) }
            .onSuccess { detail = it }
            .onFailure { error = it.message ?: "Could not load this person." }
    }
    LaunchedEffect(detail?.person?.id) {
        val d = detail ?: return@LaunchedEffect
        tagged = attempt { TmdbPeople.tagged(prefs, d.person.id) }.getOrDefault(emptyList())
        similar = attempt { TmdbPeople.collaborators(prefs, d) }.getOrDefault(emptyList())
    }

    val info = detail
    // A page of its own: the half-height dialog box clipped the tabs, the genre
    // chips and the poster rows on a 960 x 540 panel (H17).
    PageFrame(onDismiss = onDismiss) {
        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .pagePadding(),
        ) {
            if (info == null) {
                Txt(error ?: stringResource(R.string.actor_loading), cond(14.sp, if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, 2.sp), maxLines = 2)
                Spacer(Modifier.height(12.dp))
                BackButton(onDismiss)
            } else {
                // A header band of a fixed height, then the tabs and the content
                // with every dp left below them.
                Box(Modifier.fillMaxWidth().height(200.dp)) {
                    val hero = info.heroBackdrop ?: info.person.profile
                    RemoteImage(hero, info.person.name, Modifier.matchParentSize().alpha(0.30f), ContentScale.Crop, maxPx = 1200)
                    Box(
                        Modifier.matchParentSize().background(
                            Brush.horizontalGradient(
                                listOf(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.82f), MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.18f)),
                            ),
                        ),
                    )
                    Box(
                        Modifier.matchParentSize().background(
                            Brush.verticalGradient(listOf(Color.Transparent, MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f)), startY = 120f),
                        ),
                    )
                    Row(Modifier.fillMaxSize().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        Box(
                            Modifier.width(108.dp).aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(Radii.md))
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(Radii.md)),
                        ) {
                            RemoteImage(info.person.profile, info.person.name, Modifier.fillMaxSize(), ContentScale.Crop, maxPx = 700)
                        }
                        Column(Modifier.weight(1f)) {
                            Txt(info.person.name.uppercase(java.util.Locale.US), display(30.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp), maxLines = 1)
                            val facts = listOfNotNull(
                                info.person.knownFor,
                                info.yearsActive?.let { "ACTIVE $it" },
                                info.person.birthday?.let { "BORN ${formatDate(it)}" },
                                info.person.placeOfBirth?.let { "FROM $it" },
                            )
                            if (facts.isNotEmpty()) {
                                Txt(facts.joinToString("  -  "), labelCaps(11.sp, MaterialTheme.colorScheme.primary, 1.8.sp), maxLines = 1)
                            }
                            Spacer(Modifier.height(6.dp))
                            // Takes the band's spare height, and gives it up first when space is tight.
                            Txt(
                                info.person.biography.ifBlank { "No biography available." },
                                body(13.sp, MaterialTheme.colorScheme.onSurfaceVariant),
                                modifier = Modifier.weight(1f, fill = false),
                                maxLines = 4,
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                StatPill("${info.acting.size}", "acting")
                                StatPill("${info.awards.count { !it.nominated }}", "wins")
                                StatPill("${info.awards.count { it.nominated }}", "noms")
                            }
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            BackButton(onDismiss)
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(horizontal = Space.xs, vertical = Space.xxs),
                ) {
                    items(ActorTab.entries, key = { it.name }, contentType = { "tab" }) { t ->
                        val active = t == tab
                        var focused by remember(t) { mutableStateOf(false) }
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
                            onClick = { tab = t },
                        ) {
                            Box(Modifier.fillMaxHeight().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                                Txt(
                                    t.label.uppercase(java.util.Locale.US),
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

                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    when (tab) {
                        ActorTab.Overview -> OverviewTab(info, onOpenTitle)
                        ActorTab.Filmography -> FilmographyTab(info, genre, onGenre = { genre = it }, onOpenTitle = onOpenTitle)
                        ActorTab.Awards -> AwardsTab(info.awards)
                        ActorTab.Media -> MediaTab(info.portraits + tagged)
                        ActorTab.Similar -> SimilarTab(similar, onPerson)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatPill(value: String, label: String) {
    Column(
        Modifier
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(Radii.sm))
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.25f), RoundedCornerShape(Radii.sm))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Txt(value, display(20.sp, MaterialTheme.colorScheme.onSurface, 0.2.sp), maxLines = 1)
        Txt(label.uppercase(), cond(10.sp, MaterialTheme.colorScheme.muted, 1.6.sp), maxLines = 1)
    }
}

@Composable
private fun OverviewTab(info: PersonDetail, onOpenTitle: (TmdbCard) -> Unit) {
    val known = remember(info) { info.acting.sortedByDescending { it.weight }.distinctBy { it.key }.take(8) }
    Column(Modifier.fillMaxSize()) {
        Txt(stringResource(R.string.actor_known_for), cond(12.sp, MaterialTheme.colorScheme.primary, 2.sp), maxLines = 1)
        Spacer(Modifier.height(8.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(TvLayout.shelfCardGap),
            contentPadding = PaddingValues(horizontal = Space.xs, vertical = Space.xs),
        ) {
            items(known, key = { it.key }) { credit ->
                CreditPoster(credit, Modifier.width(150.dp), onOpenTitle)
            }
        }
    }
}

@Composable
private fun FilmographyTab(
    info: PersonDetail,
    selectedGenre: String,
    onGenre: (String) -> Unit,
    onOpenTitle: (TmdbCard) -> Unit,
) {
    val all = remember(info) { info.credits.sortedByDescending { it.year.take(4).toIntOrNull() ?: 0 } }
    val genres = remember(all) {
        listOf("all") + all.flatMap { creditGenres(it) }.distinct().sorted()
    }
    val filtered = remember(all, selectedGenre) {
        val base = if (selectedGenre == "all") all else all.filter { selectedGenre in creditGenres(it) }
        base.distinctBy { "${it.key}|${it.character}|${it.job}" }
    }
    Column(Modifier.fillMaxSize()) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = Space.xs, vertical = Space.xxs),
        ) {
            items(genres.take(18)) { g ->
                val active = g == selectedGenre
                var focused by remember(g) { mutableStateOf(false) }
                Focusable(
                    modifier = Modifier.height(34.dp),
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
                    onClick = { onGenre(g) },
                ) {
                    Box(Modifier.fillMaxHeight().padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                        Txt(
                            g.uppercase(java.util.Locale.US),
                            cond(
                                10.sp,
                                when {
                                    focused -> MaterialTheme.colorScheme.onPrimary
                                    active -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                1.6.sp,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 150.dp),
            horizontalArrangement = Arrangement.spacedBy(TvLayout.shelfDenseGap),
            verticalArrangement = Arrangement.spacedBy(TvLayout.shelfDenseGap),
            contentPadding = PaddingValues(start = Space.xs, end = Space.xs, top = Space.xs, bottom = TvLayout.shelfEndPadding),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(filtered, key = { "${it.key}|${it.character}|${it.job}" }) { credit ->
                CreditPoster(credit, Modifier.fillMaxWidth(), onOpenTitle)
            }
        }
    }
}

/** Type and department aren't genres, but they sort a long filmography usefully. */
private fun creditGenres(credit: PersonCredit): List<String> {
    val out = mutableListOf<String>()
    out += if (credit.type == "tv") "TV" else "Movies"
    // A crew credit carries its job in `character`, so a non-blank character is
    // not proof of acting: only a cast entry counts (M42).
    val job = credit.job.trim().lowercase(java.util.Locale.US)
    val acting = credit.character.isNotBlank() && (job.isBlank() || job == "actor" || job == "actress" || job == "self")
    out += if (acting) "Acting" else "Behind the camera"
    return out
}

@Composable
private fun CreditPoster(credit: PersonCredit, modifier: Modifier, onOpenTitle: (TmdbCard) -> Unit) {
    Focusable(
        modifier = modifier,
        shape = RoundedCornerShape(Radii.md),
        baseBorder = Color.Transparent,
        focusBorder = MaterialTheme.colorScheme.focus,
        background = Color.Transparent,
        scaleTo = FocusScale.card,
        onClick = { onOpenTitle(credit.card()) },
    ) {
        Column {
            Box(
                Modifier.fillMaxWidth().aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(Radii.md))
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.35f)),
            ) {
                RemoteImage(credit.poster, credit.title, Modifier.fillMaxSize(), ContentScale.Crop, maxPx = 500)
                if (credit.rating > 0.0) {
                    Box(
                        Modifier.align(Alignment.TopEnd).padding(8.dp)
                            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.55f), RoundedCornerShape(Radii.xs))
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                    ) {
                        RatingBadge(String.format(java.util.Locale.US, "%.1f", credit.rating), cond(10.sp, MaterialTheme.colorScheme.primary, 0.8.sp))
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Txt(credit.title, cond(13.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp), maxLines = 1)
            val meta = listOfNotNull(credit.year.ifBlank { null }, credit.character.ifBlank { null }).joinToString(" - ")
            if (meta.isNotBlank()) Txt(meta, body(11.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
        }
    }
}

@Composable
private fun AwardsTab(awards: List<PersonAward>) {
    if (awards.isEmpty()) {
        Txt(stringResource(R.string.person_no_awards), body(16.sp, MaterialTheme.colorScheme.muted), maxLines = 2)
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        awards.forEach { award ->
            // Focusable, so the remote scrolls a list longer than the page (H17).
            Focusable(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(Radii.sm),
                baseBorder = MaterialTheme.colorScheme.outlineVariant,
                focusBorder = MaterialTheme.colorScheme.focus,
                background = MaterialTheme.colorScheme.background.copy(alpha = 0.18f),
                scaleTo = FocusScale.none,
                onClick = {},
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Txt(
                        if (award.nominated) "NOM" else "WON",
                        cond(11.sp, if (award.nominated) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary, 1.6.sp),
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Txt(award.name, cond(14.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp), maxLines = 2)
                        val detail = listOfNotNull(award.forWork, award.year?.toString()).joinToString(" - ")
                        if (detail.isNotBlank()) Txt(detail, body(12.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaTab(images: List<PersonImage>) {
    if (images.isEmpty()) {
        Txt(stringResource(R.string.person_no_images), body(16.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 180.dp),
        horizontalArrangement = Arrangement.spacedBy(TvLayout.shelfDenseGap),
        verticalArrangement = Arrangement.spacedBy(TvLayout.shelfDenseGap),
        contentPadding = PaddingValues(start = Space.xs, end = Space.xs, top = Space.xs, bottom = TvLayout.shelfEndPadding),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(images.distinctBy { it.url }.take(30), key = { it.url }) { img ->
            // Focusable, so the remote scrolls a grid taller than the page (H17).
            Focusable(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(Radii.sm),
                baseBorder = Color.Transparent,
                focusBorder = MaterialTheme.colorScheme.focus,
                background = Color.Transparent,
                scaleTo = FocusScale.chip,
                onClick = {},
            ) {
                Column {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(if (img.wide) 16f / 9f else 2f / 3f)
                            .clip(RoundedCornerShape(Radii.sm))
                            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.35f)),
                    ) {
                        RemoteImage(img.url, img.label.ifBlank { "Photo" }, Modifier.fillMaxSize(), ContentScale.Crop, maxPx = 700)
                    }
                    if (img.label.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Txt(img.label, body(11.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun SimilarTab(people: List<com.aussie.tv.data.Collaborator>, onPerson: (Long) -> Unit) {
    if (people.isEmpty()) {
        Txt(stringResource(R.string.person_no_people), body(16.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
        return
    }
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(TvLayout.shelfCardGap),
        contentPadding = PaddingValues(horizontal = Space.xs, vertical = Space.xs),
    ) {
        items(people, key = { it.person.id }) { c ->
            Focusable(
                modifier = Modifier.width(150.dp),
                shape = RoundedCornerShape(Radii.md),
                baseBorder = Color.Transparent,
                focusBorder = MaterialTheme.colorScheme.focus,
                background = Color.Transparent,
                scaleTo = FocusScale.card,
                onClick = { onPerson(c.person.id) },
            ) {
                Column {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(2f / 3f)
                            .clip(RoundedCornerShape(Radii.md))
                            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.35f)),
                    ) {
                        RemoteImage(c.person.profile, c.person.name, Modifier.fillMaxSize(), ContentScale.Crop, maxPx = 400)
                    }
                    Spacer(Modifier.height(6.dp))
                    Txt(c.person.name, cond(13.sp, MaterialTheme.colorScheme.onSurface, 0.4.sp), maxLines = 1)
                    Txt("${c.shared} titles together", body(11.sp, MaterialTheme.colorScheme.muted), maxLines = 1)
                }
            }
        }
    }
}

private fun formatDate(raw: String): String {
    // TMDB gives YYYY-MM-DD; keep it readable without adding java.time formatting weight.
    val parts = raw.split("-")
    if (parts.size != 3) return raw
    val months = listOf("Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec")
    val m = parts[1].toIntOrNull()?.minus(1)?.let { months.getOrNull(it) } ?: return raw
    val d = parts[2].toIntOrNull()?.toString() ?: parts[2]
    return "$d $m ${parts[0]}"
}
