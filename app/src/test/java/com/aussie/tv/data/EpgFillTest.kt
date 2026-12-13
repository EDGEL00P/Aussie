package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A guide channel with no programmes cannot fill a row, so a channel moves to
 * another guide channel that has them, under the same name only.
 */
class EpgFillTest {

    private fun channel(name: String) = Channel(
        id = "x:1",
        name = name,
        url = "http://panel/live/1.ts",
        logo = null,
        group = "UK | Entertainment",
    )

    private fun entry(id: String, name: String, rank: Int = 0) =
        EpgMatch.Entry(id = id, names = listOf(name), source = "guide", rank = rank)

    private fun match(channel: Channel, epgId: String) = EpgMatch.Result(
        channelId = channel.id,
        channelName = channel.name,
        epgId = epgId,
        epgName = epgId,
        source = "panel",
        score = 100,
        type = "id",
    )

    @Test
    fun takesTheGuideThatHasProgrammes() {
        val ch = channel("RTE TWO HD")
        val panel = entry("rtetwo.ie", "RTE TWO")
        val free = entry("rte2.mjh", "RTE TWO HD", rank = 1)
        val out = EpgRepository.preferFilled(
            channels = listOf(ch),
            matches = mapOf(ch.id to match(ch, "rtetwo.ie")),
            catalogue = listOf(panel, free),
            filled = setOf("rte2.mjh"),
        )
        assertEquals("rte2.mjh", out[ch.id]?.epgId)
        assertEquals(98, out[ch.id]?.score)
    }

    @Test
    fun keepsAMatchThatHasProgrammes() {
        val ch = channel("BBC One HD")
        val panel = entry("bbcone.uk", "BBC One")
        val free = entry("bbc1.mjh", "BBC One", rank = 1)
        val out = EpgRepository.preferFilled(
            channels = listOf(ch),
            matches = mapOf(ch.id to match(ch, "bbcone.uk")),
            catalogue = listOf(panel, free),
            filled = setOf("bbcone.uk", "bbc1.mjh"),
        )
        assertEquals("bbcone.uk", out[ch.id]?.epgId)
    }

    @Test
    fun leavesAnAmbiguousNameAlone() {
        val ch = channel("7 News")
        val a = entry("7news-syd.mjh", "7 News", rank = 1)
        val b = entry("7news-mel.mjh", "7 News", rank = 2)
        val out = EpgRepository.preferFilled(
            channels = listOf(ch),
            matches = emptyMap(),
            catalogue = listOf(a, b),
            filled = setOf("7news-syd.mjh", "7news-mel.mjh"),
        )
        assertNull(out[ch.id])
    }

    @Test
    fun linksAChannelThatMatchedNothing() {
        val ch = channel("BBC One HD")
        val free = entry("bbc1.mjh", "BBC One", rank = 1)
        val out = EpgRepository.preferFilled(
            channels = listOf(ch),
            matches = emptyMap(),
            catalogue = listOf(free),
            filled = setOf("bbc1.mjh"),
        )
        assertEquals("bbc1.mjh", out[ch.id]?.epgId)
    }

    @Test
    fun fillsFromAnotherMarketWhenThePanelIdPointsAtTheWrongOne() {
        // The panel files a UK channel under an AU id and publishes nothing for it.
        val ch = channel("UK| FOX SPORTS 505 HD")
        val wrong = entry("foxsports505hd.au", "UK| FOX SPORTS 505 HD")
        val right = entry("FoxSports505.au", "Fox Sports 505", rank = 1)
        val out = EpgRepository.preferFilled(
            channels = listOf(ch),
            matches = mapOf(ch.id to match(ch, "foxsports505hd.au")),
            catalogue = listOf(wrong, right),
            filled = setOf("FoxSports505.au"),
        )
        assertEquals("FoxSports505.au", out[ch.id]?.epgId)
    }

    @Test
    fun realPanelNamesKeyTheSameAsTheFilledGuideNames() {
        // Names taken from the pulled guide: the panel's UK/IE names, and the
        // guide names that carry programmes in another market.
        assertEquals(EpgExact.key("UK| FOX SPORTS 505 HD"), EpgExact.key("Fox Sports 505"))
        assertEquals(EpgExact.key("IE| PREMIER SPORTS 1 HD"), EpgExact.key("UK| PREMIER SPORTS 1 SD [BK]"))
        assertEquals(EpgExact.key("IE| PREMIER SPORTS 1 HD"), EpgExact.key("Premier Sports 1 HD"))
        // ESPN 1 has no guide channel of that name: ESPN and ESPN2 must not take it.
        assertFalse(EpgExact.key("AU| ESPN 1 HD") == EpgExact.key("ESPN"))
        assertFalse(EpgExact.key("AU| ESPN 1 HD") == EpgExact.key("ESPN2"))
    }

    @Test
    fun ignoresEventSlots() {
        val ch = channel("ESPN+ 176 [NBA: Knicks at Magic (2026-12-10 19:00)]")
        val free = entry("espn.us", "ESPN", rank = 1)
        val out = EpgRepository.preferFilled(
            channels = listOf(ch),
            matches = emptyMap(),
            catalogue = listOf(free),
            filled = setOf("espn.us"),
        )
        assertNull(out[ch.id])
    }
}
