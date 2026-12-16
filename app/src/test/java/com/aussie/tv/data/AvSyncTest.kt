package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** Delay ownership is per player session (decisions.md): instances never share values. */
class AvSyncTest {

    @Test
    fun `delays clamp to the renderer and sink limits`() {
        val sync = AvSync()
        sync.setSubtitleDelayMs(99_999)
        sync.setAudioDelayMs(-9_999)
        assertEquals(SubtitleDelayRenderer.MAX_MS, sync.subtitleDelayMs)
        assertEquals(-AudioDelaySink.MAX_MS, sync.audioDelayMs)
    }

    @Test
    fun `two sessions hold independent values`() {
        val parked = AvSync()
        val playing = AvSync()
        parked.setSubtitleDelayMs(3_000)
        parked.setAudioDelayMs(-1_000)
        assertEquals(0, playing.subtitleDelayMs)
        assertEquals(0, playing.audioDelayMs)
        assertEquals(3_000, parked.subtitleDelayMs)
        assertEquals(-1_000, parked.audioDelayMs)
    }

    @Test
    fun `reset returns to zero`() {
        val sync = AvSync()
        sync.setSubtitleDelayMs(2_500)
        sync.setSubtitleDelayMs(0)
        sync.setAudioDelayMs(-2_500)
        sync.setAudioDelayMs(0)
        assertEquals(0, sync.subtitleDelayMs)
        assertEquals(0, sync.audioDelayMs)
    }
}
