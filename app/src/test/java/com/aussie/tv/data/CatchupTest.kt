package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class CatchupTest {

    private val utc = TimeZone.getTimeZone("UTC")

    private fun at(text: String): Long = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        .apply { timeZone = utc }.parse(text)!!.time

    private val now = at("2026-12-09 08:47")

    private val channel = Channel(
        id = "2291",
        name = "BBC One HD",
        url = "http://panel.example/live/u/p/2291.ts",
        logo = null,
        group = "UK",
        archiveDays = 3,
        catchupTemplate = "http://panel.example/timeshift/u/p/{minutes}/{start}/2291.ts",
        catchupZone = "UTC",
    )

    private fun program(start: String, stop: String) =
        Program(title = "News", description = "", start = at(start), stop = at(stop))

    @Test
    fun replayStartsTwoMinutesEarlyInThePanelZoneAndPrefersHls() {
        val request = channel.catchupRequest(program("2026-12-09 06:00", "2026-12-09 06:30"), now)!!
        // 30 minutes of programme plus 10 of slack, from 05:58 server time.
        assertEquals("http://panel.example/timeshift/u/p/41/2026-12-09:05-57/2291.m3u8", request.url)
        assertEquals(listOf("http://panel.example/timeshift/u/p/41/2026-12-09:05-57/2291.ts"), request.alternates)
        assertFalse(request.isLive)
        assertEquals("2291", request.timeshiftOf)
    }

    @Test
    fun panelZoneIsUsedNotTheDeviceZone() {
        val sydney = channel.copy(catchupZone = "Australia/Sydney")
        val request = sydney.catchupRequest(program("2026-12-09 06:00", "2026-12-09 06:30"), now)!!
        // 05:57 UTC (with the lead-in minute) is 16:57 in Sydney (daylight time, UTC+11).
        assertTrue(request.url, request.url.contains("/2026-12-09:16-57/"))
    }

    @Test
    fun nothingOutsideTheArchiveWindowOrInTheFuture() {
        assertNull(channel.catchupRequest(program("2026-12-05 06:00", "2026-12-05 07:00"), now))
        assertNull(channel.catchupRequest(program("2026-12-09 10:00", "2026-12-09 11:00"), now))
        assertNull(channel.copy(catchupTemplate = null).catchupRequest(program("2026-12-09 06:00", "2026-12-09 07:00"), now))
        // A programme on now can be started over.
        assertTrue(channel.canReplay(program("2026-12-09 08:30", "2026-12-09 09:00"), now))
    }

    @Test
    fun timeshiftRunsFromThePauseAndCarriesItsStartInTheKey() {
        val paused = at("2026-12-09 08:37")
        val request = channel.timeshiftRequest(paused, now)!!
        // Ten minutes behind plus three hours of room past the present.
        assertEquals("http://panel.example/timeshift/u/p/191/2026-12-09:08-36/2291.m3u8", request.url)
        assertEquals("timeshift:2291:$paused", request.mediaKey)
        assertEquals(ARCHIVE_LEAD_MS + 500L, request.startPositionMs)
        assertNull(channel.copy(archiveDays = 0).timeshiftRequest(paused, now))
        assertNull(channel.timeshiftRequest(now - 4 * 86_400_000L, now))
    }

    @Test
    fun hlsFormOnlyRewritesTsLinks() {
        assertEquals("http://x/1.m3u8", hlsOf("http://x/1.ts"))
        assertEquals("http://x/1.mp4", hlsOf("http://x/1.mp4"))
    }
}
