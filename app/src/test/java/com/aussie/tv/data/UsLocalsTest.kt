package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The US locals guide is stored by callsign only: `KQTV.us_locals1` is a local
 * affiliate, `ESPN.us` is a network, and `K24CH-D` is a low-power translator.
 */
class UsLocalsTest {

    private fun panel(name: String) = Channel(
        id = "x:1",
        name = name,
        url = "http://panel/live/1.ts",
        logo = null,
        group = "US | Networks",
    )

    @Test
    fun callsignIdsAreLocals() {
        assertTrue(EpgExact.isCallsignId("KQTV.us_locals1"))
        assertTrue(EpgExact.isCallsignId("WSPA.us_locals1"))
        assertTrue(EpgExact.isCallsignId("WDEM-CD.us_locals1"))
        assertTrue(EpgExact.isCallsignId("KFSM-DT.us_locals1"))
    }

    @Test
    fun networksAndTranslatorsAreNotLocals() {
        assertFalse(EpgExact.isCallsignId("ESPN.us"))
        assertFalse(EpgExact.isCallsignId("rtrussia.us"))
        assertFalse(EpgExact.isCallsignId("K24CH-D.us_locals1"))
        assertFalse(EpgExact.isCallsignId(""))
        assertFalse(EpgExact.isCallsignId("KQ"))
    }

    @Test
    fun thePanelIdWithNoRowsGivesWayToTheFilledCallsignRow() {
        // The panel matches its own id first, and that row has no schedule.
        val channel = panel("US| CBS 05 (KFSM) FORT SMITH").copy(epgId = "cbs5kfsm.us")
        val empty = EpgMatch.Entry("cbs5kfsm.us", listOf("US| CBS 05 (KFSM) FORT SMITH"), "xtream", 0)
        val filled = EpgMatch.Entry("KFSM.us_locals1", listOf("KFSM.us_locals1"), "free-us-locals", 9)
        val first = EpgRepository.preciseMatch(listOf(channel), listOf(empty, filled)) { null }
        assertEquals("cbs5kfsm.us", first[channel.id]?.epgId)
        val out = EpgRepository.preferFilled(
            channels = listOf(channel),
            matches = first,
            catalogue = listOf(empty, filled),
            filled = setOf("KFSM.us_locals1"),
        )
        assertEquals("KFSM.us_locals1", out[channel.id]?.epgId)
        assertEquals("callsign", out[channel.id]?.type)
    }

    @Test
    fun aCallsignInThePanelNameFindsTheLocalsRow() {
        val channel = panel("US| CBS 05 (KFSM) FORT SMITH")
        val locals = EpgMatch.Entry("KFSM.us_locals1", listOf("KFSM.us_locals1"), "free-us-locals", 9)
        val out = EpgRepository.preciseMatch(listOf(channel), listOf(locals)) { "us" }
        assertEquals("KFSM.us_locals1", out[channel.id]?.epgId)
    }
}
