package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules behind the modern player controls: DVR scrub, A-B loop, trick play, chapters. */
class PlayerControlsTest {

    private val now = 1_000_000L // wall clock in ms

    // --- DVR rewind ---

    @org.junit.Test
    fun `dvr rewind steps back from the anchor`() {
        val target = PlayerControls.liveTargetMs(anchorMs = now, offsetMs = -30_000L, nowMs = now)
        assertEquals(now - 30_000L, target)
    }

    @org.junit.Test
    fun `dvr forward clamps to the live tail`() {
        val target = PlayerControls.liveTargetMs(anchorMs = now - 60_000L, offsetMs = 90_000L, nowMs = now)
        assertEquals(now - PlayerControls.LIVE_TAIL_MS, target)
        assertTrue(PlayerControls.liveAtPresent(target, now))
    }

    @org.junit.Test
    fun `a target well behind now is not the present`() {
        assertFalse(PlayerControls.liveAtPresent(now - 30_000L, now))
    }

    @org.junit.Test
    fun `dvr target never goes before the epoch`() {
        assertEquals(0L, PlayerControls.liveTargetMs(anchorMs = 10_000L, offsetMs = -60_000L, nowMs = now))
    }

    // --- A-B loop ---

    @org.junit.Test
    fun `ab loop jumps back when playback passes b`() {
        assertEquals(10_000L, PlayerControls.abLoopJumpMs(10_000L, 30_000L, 30_000L))
        assertEquals(10_000L, PlayerControls.abLoopJumpMs(10_000L, 30_000L, 45_000L))
    }

    @org.junit.Test
    fun `ab loop holds inside the range and before it`() {
        assertNull(PlayerControls.abLoopJumpMs(10_000L, 30_000L, 20_000L))
        assertNull(PlayerControls.abLoopJumpMs(10_000L, 30_000L, 5_000L))
    }

    @org.junit.Test
    fun `ab loop needs both marks and b after a`() {
        assertNull(PlayerControls.abLoopJumpMs(null, 30_000L, 40_000L))
        assertNull(PlayerControls.abLoopJumpMs(10_000L, null, 40_000L))
        assertNull(PlayerControls.abLoopJumpMs(30_000L, 10_000L, 40_000L))
        assertNull(PlayerControls.abLoopJumpMs(10_000L, 10_000L, 40_000L))
    }

    // --- Trick play ---

    @org.junit.Test
    fun `trick speed climbs the ladder and caps at 8x`() {
        assertEquals(2f, PlayerControls.nextTrickSpeed(1))
        assertEquals(4f, PlayerControls.nextTrickSpeed(2))
        assertEquals(8f, PlayerControls.nextTrickSpeed(3))
        assertEquals(8f, PlayerControls.nextTrickSpeed(7))
    }

    @org.junit.Test
    fun `trick step below one still starts at 2x`() {
        assertEquals(2f, PlayerControls.nextTrickSpeed(0))
        assertEquals(2f, PlayerControls.nextTrickSpeed(-3))
    }

    // --- Chapters ---

    @org.junit.Test
    fun `chapter cues sort dedupe and survive`() {
        val chapters = PlayerControls.normalizeChapters(
            listOf(
                90_000L to "Opening",
                500_000L to "The middle",
                500_000L to "The middle", // exact duplicate
                500_600L to "The middle", // sub-second duplicate
                1_500_000L to "Credits",
            ),
        )
        assertEquals(listOf(90_000L to "Opening", 500_000L to "The middle", 1_500_000L to "Credits"), chapters)
    }

    @org.junit.Test
    fun `untitled or single cues are not chapters`() {
        assertTrue(PlayerControls.normalizeChapters(listOf(0L to "Only one")).isEmpty())
        assertTrue(PlayerControls.normalizeChapters(listOf(0L to "", 60_000L to "  ")).isEmpty())
        assertTrue(PlayerControls.normalizeChapters(listOf(-1L to "Bad", 60_000L to "Good")).isEmpty())
    }
}
