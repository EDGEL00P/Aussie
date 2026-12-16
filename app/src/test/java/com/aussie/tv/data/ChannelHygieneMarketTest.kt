package com.aussie.tv.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unknown panel tags are not markets, and an untagged group is judged by its name. */
class ChannelHygieneMarketTest {

    private fun ch(name: String, group: String) =
        Channel(id = name, name = name, url = "http://x/$name", logo = null, group = group)

    /** 300 tagged US channels put the list on the worldwide path. */
    private fun worldwide(vararg extra: Channel): List<Channel> =
        (1..300).map { ch("US| LOCAL $it", "AM | USA LOCAL") } + extra

    private fun kept(vararg extra: Channel): List<String> =
        ChannelHygiene.englishMarket(worldwide(*extra)).map { it.name }

    @Test
    fun unknownPanelTagIsNotAForeignMarket() {
        assertTrue("CTV| News" in kept(ch("CTV| News", "News")))
        assertTrue("RTE| One" in kept(ch("RTE| One", "News")))
    }

    @Test
    fun knownForeignTagIsStillDropped() {
        assertFalse("TR| TRT 1 HD" in kept(ch("TR| TRT 1 HD", "EU | TURK")))
    }

    @Test
    fun untaggedForeignGroupIsDropped() {
        assertFalse("ATR HD" in kept(ch("ATR HD", "EU | UKRAINE")))
        assertFalse("ESPRESO TV" in kept(ch("ESPRESO TV", "EU | UKRAINE")))
    }

    @Test
    fun untaggedLocalGroupIsKept() {
        assertTrue("Discovery HD" in kept(ch("Discovery HD", "Documentaries")))
        assertTrue("BBC News" in kept(ch("BBC News", "News")))
    }
}
