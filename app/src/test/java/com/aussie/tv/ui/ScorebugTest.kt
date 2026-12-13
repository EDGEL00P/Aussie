package com.aussie.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScorebugTest {
    private fun card(
        key: String = "m1",
        state: HomeScoreCard.State = HomeScoreCard.State.LIVE,
        away: String? = "Carlton",
        homeScore: String? = "54",
        clock: String = "12:40",
        phase: String = "2ND QUARTER",
        channelIds: List<String> = listOf("ch1"),
    ) = HomeScoreCard(
        key = key, league = "AFL", home = "Richmond", away = away,
        homeScore = homeScore, awayScore = homeScore?.let { "48" }, state = state,
        clock = clock, phase = phase, channel = null, channelCount = channelIds.size,
        start = 0L, stop = null, channelIds = channelIds,
    )

    @Test fun abbreviations() {
        assertEquals("RIC", teamAbbr("Richmond"))
        assertEquals("WCE", teamAbbr("West Coast Eagles"))
        assertEquals("GS", teamAbbr("Golden State"))
    }

    @Test fun periodShortensQuartersAndDropsClock() {
        assertEquals("Q2", bugPeriod(card(phase = "12:40 - 2ND QUARTER")))
        assertEquals("2H", bugPeriod(card(clock = "67'", phase = "SECOND HALF")))
        assertEquals("FINAL", bugPeriod(card(state = HomeScoreCard.State.DONE)))
    }

    @Test fun guideOnlyLiveCardShowsLiveWithoutClock() {
        val c = card(homeScore = null, clock = "ON AIR", phase = "UNTIL 21:00")
        assertEquals("LIVE", bugPeriod(c))
        assertEquals("", bugClock(c))
    }

    @Test fun mapKeysEveryChannelAndPrefersScoredCard() {
        val guideOnly = card(key = "g", homeScore = null, channelIds = listOf("ch1", "ch2"))
        val scored = card(key = "s", channelIds = listOf("ch1"))
        val map = liveBugMap(listOf(guideOnly, scored))
        assertEquals("s", map["ch1"]?.key)
        assertEquals("g", map["ch2"]?.key)
    }

    @Test fun mapSkipsFinishedAndNonMatches() {
        val map = liveBugMap(
            listOf(
                card(key = "done", state = HomeScoreCard.State.DONE, channelIds = listOf("a")),
                card(key = "race", away = null, channelIds = listOf("b")),
            ),
        )
        assertFalse("a" in map)
        assertFalse("b" in map)
        assertTrue(map.isEmpty())
    }
}
