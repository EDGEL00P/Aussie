package com.aussie.tv.ui

/**
 * One theme's colour roles, as ARGB ints. Every [ThemePreset] carries a palette
 * hand-matched to its poster art, keeping night and panel tones dark enough that
 * cream text and the accent focus ring stay readable on the TV.
 */
data class ImagePalette(
    val night: Int,
    val panel: Int,
    val panelHi: Int,
    val accent: Int,
    val accentHi: Int,
    val secondary: Int,
)
