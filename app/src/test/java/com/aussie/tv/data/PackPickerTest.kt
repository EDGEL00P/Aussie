package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The file picker that stops a season pack from playing its biggest file. */
class PackPickerTest {

    private val pack = listOf(
        PackFile(0, DebridFile("1", "Show.S01E01.1080p.WEB-DL.mkv", 2_000_000_000)),
        PackFile(1, DebridFile("2", "Show.S01E02.1080p.WEB-DL.mkv", 2_100_000_000)),
        PackFile(2, DebridFile("3", "Show.S01/Sample/sample.mkv", 30_000_000)),
        PackFile(3, DebridFile("4", "Show.S01E02.en.srt", 40_000)),
    )

    private fun pick(season: Int?, episode: Int?, fileIdx: Int? = null, filename: String? = null) =
        DebridRepository.pickPackFile(pack, season, episode, fileIdx, filename)

    @Test
    fun episodeBeatsTheLargestFile() {
        assertEquals("Show.S01E02.1080p.WEB-DL.mkv", pick(1, 2)?.file?.name)
    }

    @Test
    fun addonFileNameWins() {
        assertEquals(
            "Show.S01E01.1080p.WEB-DL.mkv",
            pick(1, 2, filename = "Show.S01E01.1080p.WEB-DL.mkv")?.file?.name,
        )
    }

    @Test
    fun largestFallbackSkipsSamplesAndSubtitles() {
        assertEquals("Show.S01E02.1080p.WEB-DL.mkv", pick(null, null)?.file?.name)
    }

    @Test
    fun fileIndexIsUsedWhenNoNameMatches() {
        val unnamed = listOf(
            PackFile(0, DebridFile("1", "A/episode-one.mkv", 1_000)),
            PackFile(1, DebridFile("2", "A/episode-two.mkv", 2_000)),
        )
        assertEquals(
            "A/episode-two.mkv",
            DebridRepository.pickPackFile(unnamed, null, null, 1, null)?.file?.name,
        )
    }

    @Test
    fun anotherSeasonIsRefused() {
        assertNull(pick(2, 1))
    }
}
