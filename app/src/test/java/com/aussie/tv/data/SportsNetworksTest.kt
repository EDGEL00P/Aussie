package com.aussie.tv.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Broadcast -> channel matching must keep alias expansions inside the
 * non-sports exclusion rules, so an alias never borrows a lookalike channel.
 */
class SportsNetworksTest {

    private fun channel(name: String) = Channel(id = name, name = name, url = "http://x/$name", logo = null, group = "Entertainment")

    @Test
    fun aliasExpansionInheritsNonSportsExclusions() {
        val index = SportsNetworks.Index(listOf(channel("USA Network"), channel("USA Today")))
        val matched = SportsNetworks.matchChannels(listOf("USA Network"), index)
        assertTrue("the broadcast's own channel must match", matched.any { it.name == "USA Network" })
        assertFalse(
            "the alias-expanded 'usa' must not pull in the excluded 'usa today' lookalike",
            matched.any { it.name == "USA Today" },
        )
    }

    @Test
    fun directNameMatchStillExcludesKnownCollisions() {
        val index = SportsNetworks.Index(listOf(channel("USA Network"), channel("USA Today")))
        val matched = SportsNetworks.matchChannels(listOf("USA"), index)
        assertTrue(matched.any { it.name == "USA Network" })
        assertFalse(matched.any { it.name == "USA Today" })
    }
}
