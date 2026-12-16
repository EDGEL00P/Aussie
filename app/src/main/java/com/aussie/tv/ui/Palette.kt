package com.aussie.tv.ui

/**
 * The AUSSIE colour roles, as ARGB ints. The palette is hand-matched to the
 * backdrop photograph, keeping night and panel tones dark enough that cream
 * text and the accent focus ring stay readable on the TV.
 */
data class ImagePalette(
    val night: Int,
    val panel: Int,
    val panelHi: Int,
    val accent: Int,
    val accentHi: Int,
    val secondary: Int,
)
