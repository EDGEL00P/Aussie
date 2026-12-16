package com.aussie.tv.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins when an EPG download replaces the stored guide and stamps freshness (EpgRepository.epgCommit). */
class EpgCommitTest {

    @Test
    fun completeDownloadAlwaysReplacesAndStampsFreshness() {
        assertTrue(EpgRepository.epgCommit(programmes = 100, complete = true, previous = 500))
        assertTrue(EpgRepository.epgCommit(programmes = 100, complete = true, previous = 0))
    }

    @Test
    fun completeEmptyDocumentStampsFreshnessOverAnEmptyGuideOnly() {
        // A source whose rows all fall outside the window, or a channel-only guide,
        // must commit once so it is not re-downloaded on every refresh cycle.
        assertTrue(EpgRepository.epgCommit(programmes = 0, complete = true, previous = 0))
    }

    @Test
    fun completeEmptyDocumentNeverWipesAPopulatedGuide() {
        assertFalse(EpgRepository.epgCommit(programmes = 0, complete = true, previous = 500))
    }

    @Test
    fun partialDownloadCommitsOnlyIntoAnEmptyGuide() {
        assertTrue(EpgRepository.epgCommit(programmes = 100, complete = false, previous = 0))
        assertFalse(EpgRepository.epgCommit(programmes = 100, complete = false, previous = 50))
        assertFalse(EpgRepository.epgCommit(programmes = 0, complete = false, previous = 0))
    }
}
