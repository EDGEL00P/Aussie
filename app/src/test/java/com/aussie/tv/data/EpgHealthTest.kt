package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Settings line reports what the last guide load covered: the channels
 * that got listings, the rest per market, the size on disk, and whether the
 * programme ceiling left rows out.
 */
class EpgHealthTest {

    private fun channel(id: String, name: String) = Channel(
        id = id,
        name = name,
        url = "http://panel/live/$id.ts",
        logo = null,
        group = "Live",
    )

    private fun guide(channel: Channel, programs: Int) = ChannelGuide(
        channel = channel,
        programs = List(programs) { Program("Show", "", 0L, 1L) },
    )

    @Test
    fun countsFilledChannelsAndGapsPerMarket() {
        val espn = channel("x:1", "US| ESPN HD")
        val fs1 = channel("x:2", "US| FS1 HD")
        val sky = channel("x:3", "UK| Sky Sports Main Event HD")
        val health = EpgRepository.guideHealth(
            channels = listOf(espn, fs1, sky),
            guides = listOf(guide(espn, 3), guide(fs1, 0), guide(sky, 1)),
            sources = listOf("xtream", "free-us"),
            bytes = 60L * 1024 * 1024,
            loaded = 4,
            dropped = false,
        )
        assertEquals(2, health.filled)
        assertEquals(3, health.channels)
        assertEquals(mapOf("us" to 1), health.gaps)
        assertEquals(listOf("xtream", "free-us"), health.sources)
        assertEquals(60L * 1024 * 1024, health.bytes)
        assertEquals(4, health.loaded)
        assertFalse(health.dropped)
    }

    @Test
    fun eventSlotsAreNeverGaps() {
        val slot = channel("x:9", "US| ESPN+ 12 [NBA: Knicks at Magic]")
        val health = EpgRepository.guideHealth(
            channels = listOf(slot),
            guides = listOf(guide(slot, 0)),
            sources = emptyList(),
            bytes = 0L,
            loaded = 0,
            dropped = false,
        )
        assertTrue(health.gaps.isEmpty())
        assertEquals(0, health.filled)
    }

    @Test
    fun reportsTheLimitWhenRowsWereDropped() {
        val espn = channel("x:1", "US| ESPN HD")
        val health = EpgRepository.guideHealth(
            channels = listOf(espn),
            guides = listOf(guide(espn, 1)),
            sources = listOf("xtream"),
            bytes = 1L,
            loaded = EpgRepository.MAX_LOADED_PROGRAMMES,
            dropped = true,
        )
        assertTrue(health.dropped)
        assertEquals(EpgRepository.MAX_LOADED_PROGRAMMES, health.loaded)
    }
}
