package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** Panel durations: "1:35" is a film, "42:10" is an episode. */
class OnDemandClockTest {

    @Test
    fun twoPartDurationsUseTheRightUnit() {
        assertEquals(5_700L, OnDemandRepository.parseClock("1:35"))
        assertEquals(2_530L, OnDemandRepository.parseClock("42:10"))
    }

    @Test
    fun threePartAndPlainMinutes() {
        assertEquals(6_130L, OnDemandRepository.parseClock("01:42:10"))
        assertEquals(6_130L, OnDemandRepository.parseClock("01:42:10.500"))
        assertEquals(5_700L, OnDemandRepository.parseClock("95"))
    }

    @Test
    fun emptyIsZero() {
        assertEquals(0L, OnDemandRepository.parseClock(""))
        assertEquals(0L, OnDemandRepository.parseClock(null))
    }
}
