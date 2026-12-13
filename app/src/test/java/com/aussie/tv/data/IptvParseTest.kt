package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verifies the M3U reader against tag shapes real playlists use. */
class IptvParseTest {

    private val playlist = """
        #EXTM3U url-tvg="https://guide.example/a.xml,https://guide.example/b.xml"
        #EXTINF:-1 tvg-id="bbc1.uk" tvg-name="BBC One" tvg-logo="https://img/bbc1.png" group-title="UK | Entertainment",BBC One HD
        #EXTVLCOPT:http-user-agent=PanelPlayer/2.0
        #EXTVLCOPT:http-referrer=https://panel.example/
        http://panel.example/live/1.ts
        #EXTINF:-1 tvg-id="" tvg-name="Sky Sports 1" group-title="", 
        #EXTGRP:Sport
        http://panel.example/live/2.m3u8
        #EXTINF:-1 tvg-id="film" group-title="Movies",The Matrix, 1999
        http://panel.example/movie/9.mp4
        #EXTINF:-1 group-title="News",Duplicate
        http://panel.example/live/1.ts
    """.trimIndent()

    @Test
    fun parsesTagsRealPlaylistsUse() {
        val data = IptvRepository.parseM3u(playlist, "test")
        assertEquals(listOf("Entertainment", "Sport"), data.groups)
        assertEquals(listOf("Movies"), data.movieGroups)
        assertEquals(2, data.channels.size)
        assertEquals(1, data.movies.size)

        val bbc = data.channels.first { it.name == "BBC One" }
        assertEquals("bbc1.uk", bbc.epgId)
        assertEquals("PanelPlayer/2.0", bbc.headers["User-Agent"])
        assertEquals("https://panel.example/", bbc.headers["Referer"])

        val sky = data.channels.first { it.name == "Sky Sports 1" }
        assertEquals("Sport", sky.group)

        assertEquals("https://guide.example/a.xml,https://guide.example/b.xml", data.epgUrl)
    }

    @Test
    fun displayNameKeepsCommas() {
        val data = IptvRepository.parseM3u(playlist, "test")
        assertEquals("The Matrix, 1999", data.movies.single().name)
    }

    @Test
    fun duplicateQualitiesMergeInPlaylist() {
        val mixed = """
            #EXTM3U
            #EXTINF:-1 group-title="USA | Sports",USA: ESPN HD
            http://panel.example/live/espn-hd.ts
            #EXTINF:-1 group-title="USA | Sports",USA: ESPN FHD
            http://panel.example/live/espn-fhd.ts
        """.trimIndent()
        val data = IptvRepository.parseM3u(mixed, "test")
        assertEquals(1, data.channels.size)
        assertEquals("ESPN", data.channels.single().name)
        assertEquals("http://panel.example/live/espn-fhd.ts", data.channels.single().url)
    }

    @Test
    fun keepsOnlyEnglishMarkets() {
        val mixed = """
            #EXTM3U
            #EXTINF:-1 group-title="USA | Sports",USA: ESPN
            http://panel.example/live/us.ts
            #EXTINF:-1 group-title="ARABIC | News",MBC 1
            http://panel.example/live/ar.ts
            #EXTINF:-1 group-title="News",BBC News
            http://panel.example/live/uk.ts
        """.trimIndent()
        val data = IptvRepository.parseM3u(mixed, "test")
        assertEquals(listOf("ESPN", "BBC News"), data.channels.map { it.name })
        assertEquals(1, data.hiddenChannels)
        assertEquals(1, data.unresolvedChannels)
    }

    @Test
    fun duplicateUrlsAreDropped() {
        val data = IptvRepository.parseM3u(playlist, "test")
        val urls = (data.channels + data.movies).map { it.url }
        assertEquals(urls.size, urls.distinct().size)
        assertTrue(data.channels.none { it.name == "Duplicate" })
    }
}
