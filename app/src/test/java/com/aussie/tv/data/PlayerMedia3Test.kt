package com.aussie.tv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the parts of the media3 block that need no device: the buffer byte caps, the on-demand
 * reserve rules, and the MKV second-SeekHead repair.
 */
class PlayerMedia3Test {

    private val mb = 1024L * 1024L

    // --- BufferBudget byte caps -----------------------------------------------------------------

    @Test
    fun lowRamOrASmallHeapCapsTheBuffer() {
        val twoAndAHalfGb = 2_500L * mb
        assertTrue(BufferBudget.isSmallBox(lowRam = true, totalMemBytes = 8L * 1024L * mb))
        assertTrue(BufferBudget.isSmallBox(lowRam = false, totalMemBytes = twoAndAHalfGb - 1))
        assertFalse(BufferBudget.isSmallBox(lowRam = false, totalMemBytes = twoAndAHalfGb))
        assertFalse(BufferBudget.isSmallBox(lowRam = false, totalMemBytes = 3L * 1024L * mb))
    }

    @Test
    fun byteCapAppliesOnASmallBoxOrWhenAsked() {
        assertFalse(BufferBudget.shouldCap(isSmallBox = false, alwaysCap = false))
        assertTrue(BufferBudget.shouldCap(isSmallBox = true, alwaysCap = false))
        assertTrue(BufferBudget.shouldCap(isSmallBox = false, alwaysCap = true))
    }

    @Test
    fun onDemandBudgetIsHalfTheHeapCappedAt256MB() {
        // A 4 GB box would allow 2 GB; the cap is 256 MB.
        assertEquals(256L * mb, BufferBudget.onDemandBytesFor(isSmallBox = false, maxMemoryBytes = 4L * 1024L * mb))
        // Half of 400 MB is 200 MB, above media3's 144 MB default, so it is used.
        assertEquals(200L * mb, BufferBudget.onDemandBytesFor(isSmallBox = false, maxMemoryBytes = 400L * mb))
        // Half of 288 MB is exactly the default: not deeper, so no override.
        assertEquals(0L, BufferBudget.onDemandBytesFor(isSmallBox = false, maxMemoryBytes = 288L * mb))
        // A small box never gets the deeper buffer, whatever it reports for the heap.
        assertEquals(0L, BufferBudget.onDemandBytesFor(isSmallBox = true, maxMemoryBytes = 8L * 1024L * mb))
    }

    // --- OnDemandLoadControl reserve rules ------------------------------------------------------

    @Test
    fun onDemandReserveIsFiveSecondsAndTenAfterARebuffer() {
        assertEquals(5_000_000L, OnDemandLoadControl.reserveUs(onDemand = true, rebuffering = false, liveReserveUs = 0L))
        assertEquals(10_000_000L, OnDemandLoadControl.reserveUs(onDemand = true, rebuffering = true, liveReserveUs = 0L))
        assertEquals(0L, OnDemandLoadControl.reserveUs(onDemand = false, rebuffering = false, liveReserveUs = 0L))
        assertEquals(2_000_000L, OnDemandLoadControl.reserveUs(onDemand = false, rebuffering = true, liveReserveUs = 2_000_000L))
    }

    @Test
    fun reserveIsMeasuredAtPlaybackSpeed() {
        assertTrue(OnDemandLoadControl.metReserve(bufferedUs = 5_000_000L, playbackSpeed = 1f, reserveUs = 5_000_000L))
        // At 2x the same buffer is only 2.5 s of viewing.
        assertFalse(OnDemandLoadControl.metReserve(bufferedUs = 5_000_000L, playbackSpeed = 2f, reserveUs = 5_000_000L))
        // At half speed it is 10 s.
        assertTrue(OnDemandLoadControl.metReserve(bufferedUs = 5_000_000L, playbackSpeed = 0.5f, reserveUs = 5_000_000L))
        // A speed under 0.25 is read as 0.25, so 0.5 s of buffer cannot look full at 1% speed.
        assertFalse(OnDemandLoadControl.metReserve(bufferedUs = 500_000L, playbackSpeed = 0.01f, reserveUs = 5_000_000L))
        // A live request with no reserve starts at once.
        assertTrue(OnDemandLoadControl.metReserve(bufferedUs = 0L, playbackSpeed = 1f, reserveUs = 0L))
    }

    @Test
    fun loadingContinuesOnlyWhileUnderTheByteBudget() {
        val budget = 256L * mb
        val minBuffer = 90_000_000L
        // The time rule says no, but the box is under its bytes: keep loading.
        assertTrue(
            OnDemandLoadControl.keepLoading(
                delegateGo = false, onDemand = true, budgetBytes = budget,
                bufferedUs = 10_000_000L, allocatedBytes = 100L * mb, minBufferUs = minBuffer,
            ),
        )
        // At the budget the escape hatch closes.
        assertFalse(
            OnDemandLoadControl.keepLoading(
                delegateGo = false, onDemand = true, budgetBytes = budget,
                bufferedUs = 10_000_000L, allocatedBytes = budget, minBufferUs = minBuffer,
            ),
        )
        // No budget, a live request, or a full reserve all fall back to the delegate.
        assertFalse(
            OnDemandLoadControl.keepLoading(
                delegateGo = false, onDemand = true, budgetBytes = 0L,
                bufferedUs = 10_000_000L, allocatedBytes = 0L, minBufferUs = minBuffer,
            ),
        )
        assertFalse(
            OnDemandLoadControl.keepLoading(
                delegateGo = false, onDemand = false, budgetBytes = budget,
                bufferedUs = 10_000_000L, allocatedBytes = 0L, minBufferUs = minBuffer,
            ),
        )
        assertFalse(
            OnDemandLoadControl.keepLoading(
                delegateGo = false, onDemand = true, budgetBytes = budget,
                bufferedUs = minBuffer, allocatedBytes = 0L, minBufferUs = minBuffer,
            ),
        )
        assertTrue(
            OnDemandLoadControl.keepLoading(
                delegateGo = true, onDemand = true, budgetBytes = budget,
                bufferedUs = 0L, allocatedBytes = budget, minBufferUs = minBuffer,
            ),
        )
    }

    // --- MKV second-SeekHead repair -------------------------------------------------------------

    private val idEbml = intArrayOf(0x1A, 0x45, 0xDF, 0xA3)
    private val idSegment = intArrayOf(0x18, 0x53, 0x80, 0x67)
    private val idSeekHead = intArrayOf(0x11, 0x4D, 0x9B, 0x74)
    private val idSeek = intArrayOf(0x4D, 0xBB)
    private val idSeekId = intArrayOf(0x53, 0xAB)
    private val idSeekPos = intArrayOf(0x53, 0xAC)
    private val idCues = intArrayOf(0x1C, 0x53, 0xBB, 0x6B)

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /** One EBML element with a one-byte size, which is all these fixtures need. */
    private fun elem(id: IntArray, payload: ByteArray): ByteArray {
        require(payload.size < 0x7F)
        return ByteArray(id.size) { id[it].toByte() } + byteArrayOf((0x80 or payload.size).toByte()) + payload
    }

    private fun seek(target: IntArray, position: ByteArray): ByteArray =
        elem(idSeek, elem(idSeekId, ByteArray(target.size) { target[it].toByte() }) + elem(idSeekPos, position))

    /** EBML header, then a Segment whose first child is a SeekHead that names a second SeekHead. */
    private fun headPointingAtSecondSeekHead(): ByteArray {
        val head = elem(idSeekHead, seek(idSeekHead, bytes(0x00, 0x40)))
        return elem(idEbml, bytes(1, 2, 3, 4)) + elem(idSegment, head)
    }

    @Test
    fun seekHeadChainIsFoundWhenTheFirstSeekHeadPointsAtASecond() {
        val buf = headPointingAtSecondSeekHead()
        val chain = MkvSeekHeadFixDataSource.findChain(buf, buf.size)
        assertNotNull(chain)
        assertEquals(64L, chain!!.secondSeekHead)
        assertEquals(4, chain.idLength)
        assertEquals(2, chain.positionLength)
        // The chain starts at the Segment payload, not at the file start: 9 bytes of EBML header, 5
        // for the Segment id and size.
        assertEquals(14L, chain.segmentDataStart)
    }

    @Test
    fun patchRewritesTheSeekIdAndPosition() {
        val buf = headPointingAtSecondSeekHead()
        val chain = MkvSeekHeadFixDataSource.findChain(buf, buf.size)!!
        assertTrue(MkvSeekHeadFixDataSource.apply(buf, chain, 0x1234L))
        assertEquals(0x1C, buf[chain.idAt].toInt() and 0xFF)
        assertEquals(0x53, buf[chain.idAt + 1].toInt() and 0xFF)
        assertEquals(0xBB, buf[chain.idAt + 2].toInt() and 0xFF)
        assertEquals(0x6B, buf[chain.idAt + 3].toInt() and 0xFF)
        assertEquals(0x12, buf[chain.positionAt].toInt() and 0xFF)
        assertEquals(0x34, buf[chain.positionAt + 1].toInt() and 0xFF)
        // The patch retargets the Seek at the Cues, so a second look finds no chain.
        assertNull(MkvSeekHeadFixDataSource.findChain(buf, buf.size))
    }

    @Test
    fun patchRefusesAPositionThatCannotFitItsField() {
        val buf = headPointingAtSecondSeekHead()
        val chain = MkvSeekHeadFixDataSource.findChain(buf, buf.size)!!
        // Two bytes hold up to 65535.
        assertFalse(MkvSeekHeadFixDataSource.apply(buf, chain, 0x10000L))
        // Nothing was written: the SeekId still holds the SeekHead id.
        idSeekHead.forEachIndexed { i, id ->
            assertEquals(id, buf[chain.idAt + i].toInt() and 0xFF)
        }
        assertEquals(0x00, buf[chain.positionAt].toInt() and 0xFF)
        assertEquals(0x40, buf[chain.positionAt + 1].toInt() and 0xFF)
    }

    @Test
    fun cuesAreNotReadFromASeekHeadThatDoesNotNameThem() {
        val second = elem(idSeekHead, seek(idCues, bytes(0x01, 0x00)))
        assertNull(MkvSeekHeadFixDataSource.findChain(second, second.size))
        assertEquals(256L, MkvSeekHeadFixDataSource.cuesIn(second, second.size))
        // A SeekHead whose only Seek names another SeekHead has no cue offset to read.
        val headOnly = elem(idSeekHead, seek(idSeekHead, bytes(0x00, 0x40)))
        assertEquals(-1L, MkvSeekHeadFixDataSource.cuesIn(headOnly, headOnly.size))
        assertNull(MkvSeekHeadFixDataSource.findChain(bytes(0x00, 0x01, 0x02), 3))
    }
}
