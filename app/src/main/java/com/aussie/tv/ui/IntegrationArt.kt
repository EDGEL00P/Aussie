package com.aussie.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import com.aussie.tv.data.Integrations
import com.aussie.tv.data.Prefs
import com.aussie.tv.data.TmdbCard

/** The viewer's settings, for the artwork helpers. Provided once at the root. */
val LocalIntegrationPrefs = compositionLocalOf<Prefs?> { null }

/** A title's poster, swapped for a rating poster when the viewer has a key for one. */
@Composable
internal fun ratingPoster(prefs: Prefs?, card: TmdbCard): String? =
    if (prefs == null) null
    else Integrations.ratingPoster(prefs, card.type, card.id, card.imdbId, card.poster)
