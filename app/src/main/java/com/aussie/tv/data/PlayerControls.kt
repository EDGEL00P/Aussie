package com.aussie.tv.data

/**
 * Pure control maths behind the modern player features. No Android types, so
 * the JVM tests in PlayerControlsTest prove the rules directly.
 */
object PlayerControls {

    /** Forward scrubbing stops this short of wall-clock now; past it, we go live. */
    const val LIVE_TAIL_MS = 5_000L

    /**
     * DVR scrubbing target as a wall-clock time. The anchor is the live moment
     * the first press landed; offset accumulates the held seek ladder. A target
     * inside the tail clamps to the tail edge, where liveAtPresent hands over
     * to the live feed.
     */
    fun liveTargetMs(anchorMs: Long, offsetMs: Long, nowMs: Long, tailMs: Long = LIVE_TAIL_MS): Long =
        (anchorMs + offsetMs).coerceAtMost(nowMs - tailMs).coerceAtLeast(0L)

    /** True when a DVR target is close enough to now to simply go live. */
    fun liveAtPresent(targetMs: Long, nowMs: Long, tailMs: Long = LIVE_TAIL_MS): Boolean =
        nowMs - targetMs <= tailMs

    /** A-B loop: jump back to A the moment playback reaches or passes B. */
    fun abLoopJumpMs(aMs: Long?, bMs: Long?, posMs: Long): Long? =
        if (aMs != null && bMs != null && bMs > aMs && posMs >= bMs) aMs else null

    /** Trick-play ladder for a held Fast-Forward key: 2x, 4x, 8x, capped. */
    val TRICK_SPEEDS = floatArrayOf(2f, 4f, 8f)

    fun nextTrickSpeed(step: Int): Float =
        TRICK_SPEEDS[(step - 1).coerceIn(0, TRICK_SPEEDS.lastIndex)]

    /**
     * Chapter points from timed-text chapter cues: drop untitled or negative
     * cues, collapse sub-second duplicates, and only count as chapters when
     * there are at least two points.
     */
    fun normalizeChapters(cues: List<Pair<Long, String>>): List<Pair<Long, String>> {
        val cleaned = cues
            .filter { it.first >= 0L && it.second.isNotBlank() }
            .distinctBy { it.first / 1000L }
            .sortedBy { it.first }
        return if (cleaned.size >= 2) cleaned else emptyList()
    }
}
