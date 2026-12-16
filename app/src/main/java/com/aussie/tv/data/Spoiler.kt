package com.aussie.tv.data

/**
 * One switch behind every score surface (bugs, cards, results, play-by-play):
 * a hidden score keeps its cell so bug layout does not shift, it just shows
 * the placeholder instead of the number. "No score yet" (null) stays null.
 */
object Spoiler {
    const val PLACEHOLDER = "-"

    fun mask(score: String?, hide: Boolean): String? =
        if (hide && !score.isNullOrBlank()) PLACEHOLDER else score
}
