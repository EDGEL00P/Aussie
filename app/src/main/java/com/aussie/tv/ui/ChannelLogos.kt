package com.aussie.tv.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.aussie.tv.data.Channel

/**
 * Logo order: the viewer's own choice, then the playlist logo, then the icon
 * the guide publishes. A saved choice is a snapshot, so a playlist refresh
 * never takes it away.
 */
data class ChannelLogoSet(
    val overrides: Map<String, String> = emptyMap(),
    val guide: Map<String, String> = emptyMap(),
) {
    fun forChannel(channel: Channel): String? =
        overrides[channel.id] ?: channel.logo ?: channel.epgId?.let { guide[it] }
}

/**
 * The launcher owns one of these, the way it owns the palette. A logo change
 * recomposes every plate without passing settings through each screen.
 */
object ChannelLogoState {
    var current by mutableStateOf(ChannelLogoSet())
}

object ChannelLogoStore {
    /** "channelId<TAB>url" per line. A channel id never holds a tab. */
    fun parse(raw: String): Map<String, String> = raw.lineSequence().mapNotNull { line ->
        val tab = line.indexOf('\t')
        if (tab <= 0) null else line.substring(0, tab) to line.substring(tab + 1)
    }.toMap()

    fun encode(map: Map<String, String>): String =
        map.entries.joinToString("\n") { "${it.key}\t${it.value}" }
}
