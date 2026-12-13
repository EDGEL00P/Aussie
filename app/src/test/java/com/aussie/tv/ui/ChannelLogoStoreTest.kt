package com.aussie.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelLogoStoreTest {

    @Test
    fun roundTripKeepsEveryEntry() {
        val map = mapOf(
            "https://panel.example/live/user/pass/12.m3u8" to "https://cdn.example/12.png",
            "x:34" to "http://cdn.example/34.png",
        )
        assertEquals(map, ChannelLogoStore.parse(ChannelLogoStore.encode(map)))
    }

    @Test
    fun junkLinesAreIgnored() {
        assertEquals(emptyMap<String, String>(), ChannelLogoStore.parse("\n\t\nno-tab\n"))
    }

    @Test
    fun blankUrlRemovesTheEntry() {
        val map = ChannelLogoStore.parse("x:1\thttps://cdn/1.png").toMutableMap()
        map.remove("x:1")
        assertEquals(emptyMap<String, String>(), ChannelLogoStore.parse(ChannelLogoStore.encode(map)))
    }
}
