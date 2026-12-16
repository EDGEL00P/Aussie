package com.aussie.tv.data

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererConfiguration
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.IOException
import java.util.Arrays
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Memory-aware ExoPlayer buffer budgeting.
 * Caps heap usage on <2.5 GB devices while letting 3-4 GB boxes (e.g. Shield Pro)
 * hold a deeper 256 MB on-demand buffer for high-bitrate 4K remuxes.
 */
@OptIn(UnstableApi::class)
object BufferBudget {
    private const val SMALL_RAM_BYTES = 2_500L * 1024L * 1024L
    const val MAIN_PLAYER_BYTES = 64 * 1024 * 1024
    const val TEXTURE_PLAYER_BYTES = 32 * 1024 * 1024
    private const val ON_DEMAND_MAX_BYTES = 256L * 1024L * 1024L
    private const val MEDIA3_DEFAULT_BYTES = 144L * 1024L * 1024L

    @Volatile
    private var small: Boolean? = null

    /** A low-RAM flag or a total under 2.5 GB caps this box. Pure, for tests. */
    internal fun isSmallBox(lowRam: Boolean, totalMemBytes: Long): Boolean =
        lowRam || totalMemBytes < SMALL_RAM_BYTES

    /** Caps go on a small box always, and on any box that is explicitly capped. Pure, for tests. */
    internal fun shouldCap(isSmallBox: Boolean, alwaysCap: Boolean): Boolean = alwaysCap || isSmallBox

    /** Deeper on-demand buffer: half the heap, at most 256 MB, and never media3's own default. Pure, for tests. */
    internal fun onDemandBytesFor(isSmallBox: Boolean, maxMemoryBytes: Long): Long {
        if (isSmallBox) return 0L
        val bytes = min(ON_DEMAND_MAX_BYTES, maxMemoryBytes / 2L)
        return if (bytes > MEDIA3_DEFAULT_BYTES) bytes else 0L
    }

    fun isSmallDevice(context: Context): Boolean {
        small?.let { return it }
        synchronized(this) {
            small?.let { return it }
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val result = if (am != null) {
                val info = ActivityManager.MemoryInfo()
                am.getMemoryInfo(info)
                isSmallBox(am.isLowRamDevice, info.totalMem)
            } else {
                false
            }
            small = result
            return result
        }
    }

    fun onDemandBytes(context: Context): Long =
        onDemandBytesFor(isSmallDevice(context), Runtime.getRuntime().maxMemory())

    fun apply(context: Context, builder: DefaultLoadControl.Builder, bytes: Int, alwaysCap: Boolean = false) {
        if (!shouldCap(isSmallDevice(context), alwaysCap)) return
        builder.setTargetBufferBytes(bytes)
        builder.setPrioritizeTimeOverSizeThresholds(false)
    }
}

/**
 * Split Live / VOD LoadControl.
 * - Live keeps fast 500 ms zap start.
 * - VOD requires 5 s buffer on start/seek and 10 s after rebuffer (with byte-budget
 *   escape hatch so small devices never deadlock), and allows up to 256 MB on Shield Pro.
 */
@OptIn(UnstableApi::class)
class OnDemandLoadControl(
    private val delegate: DefaultLoadControl,
    private val onDemand: Boolean,
    private val onDemandBytes: Long = 0L,
    private val minBufferUs: Long = 90_000_000L,
    private val liveReserveUs: Long = 0L,
) : LoadControl {

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        val reserveUs = reserveUs(onDemand, parameters.rebuffering, liveReserveUs)
        if (metReserve(parameters.bufferedDurationUs, parameters.playbackSpeed, reserveUs)) {
            return delegate.shouldStartPlayback(parameters)
        }
        return delegate.shouldStartPlayback(
            LoadControl.Parameters(
                parameters.playerId,
                parameters.timeline,
                parameters.mediaPeriodId,
                parameters.playbackPositionUs,
                0L,
                parameters.playbackSpeed,
                parameters.playWhenReady,
                parameters.rebuffering,
                C.TIME_UNSET,
                parameters.lastRebufferRealtimeMs,
            ),
        )
    }

    override fun onPrepared(playerId: PlayerId) = delegate.onPrepared(playerId)

    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>,
    ) = delegate.onTracksSelected(parameters, trackGroups, trackSelections)

    override fun onStopped(playerId: PlayerId) = delegate.onStopped(playerId)

    override fun onReleased(playerId: PlayerId) = delegate.onReleased(playerId)

    override fun getAllocator(playerId: PlayerId): Allocator = delegate.getAllocator(playerId)

    override fun getBackBufferDurationUs(playerId: PlayerId): Long =
        delegate.getBackBufferDurationUs(playerId)

    override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean =
        delegate.retainBackBufferFromKeyframe(playerId)

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        val go = delegate.shouldContinueLoading(parameters)
        val allocated = delegate.getAllocator(parameters.playerId).totalBytesAllocated
        return keepLoading(go, onDemand, onDemandBytes, parameters.bufferedDurationUs, allocated.toLong(), minBufferUs)
    }

    override fun shouldContinuePreloading(
        playerId: PlayerId,
        timeline: Timeline,
        mediaPeriodId: MediaSource.MediaPeriodId,
        bufferedDurationUs: Long,
    ): Boolean = delegate.shouldContinuePreloading(playerId, timeline, mediaPeriodId, bufferedDurationUs)

    internal companion object {
        /** Start reserve: 5 s on demand, 10 s when rebuffering, the live reserve otherwise. Pure, for tests. */
        fun reserveUs(onDemand: Boolean, rebuffering: Boolean, liveReserveUs: Long): Long = if (onDemand) {
            if (rebuffering) 10_000_000L else 5_000_000L
        } else {
            liveReserveUs
        }

        /** True when the buffer covers the reserve, measured at the playback speed. Pure, for tests. */
        fun metReserve(bufferedUs: Long, playbackSpeed: Float, reserveUs: Long): Boolean {
            if (reserveUs <= 0L) return true
            val speed = playbackSpeed.coerceAtLeast(0.25f)
            return (bufferedUs / speed).toLong() >= reserveUs
        }

        /** The delegate's answer, plus the byte-budget escape hatch that stops a small box deadlocking. */
        fun keepLoading(
            delegateGo: Boolean,
            onDemand: Boolean,
            budgetBytes: Long,
            bufferedUs: Long,
            allocatedBytes: Long,
            minBufferUs: Long,
        ): Boolean {
            if (delegateGo || !onDemand || budgetBytes <= 0L || bufferedUs >= minBufferUs) return delegateGo
            return allocatedBytes < budgetBytes
        }
    }
}

/**
 * Fixes ffmpeg/Lavf 60 MKVs whose first SeekHead only chains to a second SeekHead
 * at EOF that names the Cues.
 */
@OptIn(UnstableApi::class)
class MkvSeekHeadFixDataSource(
    private val upstream: DataSource,
    private val sideFactory: DataSource.Factory,
) : DataSource {

    private var head: ByteArray? = null
    private var headLength = 0
    private var headRead = 0

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        head = null
        headLength = 0
        headRead = 0
        val length = upstream.open(dataSpec)
        if (dataSpec.position != 0L || length == C.LENGTH_UNSET.toLong() || length < 64L) return length
        val buf = ByteArray(min(HEAD_BYTES.toLong(), length).toInt())
        var n = 0
        while (n < buf.size) {
            val r = upstream.read(buf, n, buf.size - n)
            if (r == C.RESULT_END_OF_INPUT) break
            n += r
        }
        head = buf
        headLength = n
        try {
            patch(dataSpec, buf, n, length)
        } catch (e: Exception) {
            Log.w(TAG, "second SeekHead skipped: ${e.message}")
        }
        return length
    }

    private fun patch(dataSpec: DataSpec, buf: ByteArray, n: Int, length: Long) {
        val chain = findChain(buf, n) ?: return
        val at = chain.segmentDataStart + chain.secondSeekHead
        if (at <= 0L || at >= length) return
        val want = min(TAIL_BYTES.toLong(), length - at).toInt()
        val tail = ByteArray(want)
        var got = 0
        val side = sideFactory.createDataSource()
        try {
            side.open(dataSpec.buildUpon().setPosition(at).setLength(want.toLong()).build())
            while (got < want) {
                val r = side.read(tail, got, want - got)
                if (r == C.RESULT_END_OF_INPUT) break
                got += r
            }
        } finally {
            runCatching { side.close() }
        }
        val cues = cuesIn(tail, got)
        if (cues < 0L) return
        apply(buf, chain, cues)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val h = head
        if (h != null && headRead < headLength) {
            val n = min(length, headLength - headRead)
            System.arraycopy(h, headRead, buffer, offset, n)
            headRead += n
            return n
        }
        return upstream.read(buffer, offset, length)
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        head = null
        upstream.close()
    }

    class Factory(private val upstreamFactory: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            MkvSeekHeadFixDataSource(upstreamFactory.createDataSource(), upstreamFactory)
    }

    internal data class Chain(
        val segmentDataStart: Long,
        val secondSeekHead: Long,
        val idAt: Int,
        val idLength: Int,
        val positionAt: Int,
        val positionLength: Int,
    )

    private class Element(
        val id: Long,
        val size: Long,
        val unknownSize: Boolean,
        val dataAt: Int,
    ) {
        fun end(): Int = min(Int.MAX_VALUE.toLong(), dataAt + size).toInt()

        companion object {
            fun at(b: ByteArray, p: Int, limit: Int): Element? {
                if (p < 0 || p >= limit) return null
                val idLength = vintLength(b[p])
                if (idLength !in 1..4 || p + idLength > limit) return null
                val id = readUnsigned(b, p, idLength)
                val sizeAt = p + idLength
                if (sizeAt >= limit) return null
                val sizeLength = vintLength(b[sizeAt])
                if (sizeLength !in 1..8 || sizeAt + sizeLength > limit) return null
                var size = (b[sizeAt].toInt() and (0xFF shr sizeLength)).toLong()
                var allOnes = size == (0xFF shr sizeLength).toLong()
                for (i in 1 until sizeLength) {
                    val v = b[sizeAt + i].toInt() and 0xFF
                    allOnes = allOnes && v == 0xFF
                    size = (size shl 8) or v.toLong()
                }
                return Element(id, size, allOnes, sizeAt + sizeLength)
            }

            private fun vintLength(first: Byte): Int {
                val v = first.toInt() and 0xFF
                for (n in 1..8) {
                    if ((v and (0x80 shr (n - 1))) != 0) return n
                }
                return 0
            }
        }
    }

    companion object {
        private const val TAG = "AussieMkvFix"
        const val HEAD_BYTES = 4096
        const val TAIL_BYTES = 4096
        private const val ID_EBML = 0x1A45DFA3L
        private const val ID_SEGMENT = 0x18538067L
        private const val ID_SEEK_HEAD = 0x114D9B74L
        private const val ID_SEEK = 0x4DBBL
        private const val ID_SEEK_ID = 0x53ABL
        private const val ID_SEEK_POSITION = 0x53ACL
        private const val ID_CUES = 0x1C53BB6BL

        internal fun findChain(b: ByteArray, n: Int): Chain? {
            val ebml = Element.at(b, 0, n) ?: return null
            if (ebml.id != ID_EBML || ebml.unknownSize) return null
            val segment = Element.at(b, ebml.end(), n) ?: return null
            if (segment.id != ID_SEGMENT) return null
            val seekHead = Element.at(b, segment.dataAt, n) ?: return null
            if (seekHead.id != ID_SEEK_HEAD || seekHead.unknownSize || seekHead.end() > n) return null
            var found: Chain? = null
            var p = seekHead.dataAt
            while (p < seekHead.end()) {
                val seek = Element.at(b, p, seekHead.end()) ?: return null
                if (seek.unknownSize) return null
                if (seek.id == ID_SEEK) {
                    var target = -1L
                    var position = -1L
                    var idAt = -1
                    var idLength = 0
                    var posAt = -1
                    var posLen = 0
                    var q = seek.dataAt
                    val seekEnd = min(seek.end(), seekHead.end())
                    while (q < seekEnd) {
                        val child = Element.at(b, q, seekEnd) ?: return null
                        if (child.unknownSize) return null
                        val childLen = child.size.toInt()
                        if (childLen !in 1..8 || child.dataAt + childLen > seekEnd) return null
                        when (child.id) {
                            ID_SEEK_ID -> {
                                target = readUnsigned(b, child.dataAt, childLen)
                                idAt = child.dataAt
                                idLength = childLen
                            }
                            ID_SEEK_POSITION -> {
                                position = readUnsigned(b, child.dataAt, childLen)
                                posAt = child.dataAt
                                posLen = childLen
                            }
                        }
                        q = child.end()
                    }
                    if (target == ID_CUES) return null
                    if (target == ID_SEEK_HEAD && position > 0L && idLength == 4 && posLen in 1..8 && found == null) {
                        found = Chain(segment.dataAt.toLong(), position, idAt, idLength, posAt, posLen)
                    }
                }
                p = seek.end()
            }
            return found
        }

        internal fun cuesIn(b: ByteArray, n: Int): Long {
            val seekHead = Element.at(b, 0, n) ?: return -1L
            if (seekHead.id != ID_SEEK_HEAD || seekHead.unknownSize) return -1L
            val end = min(seekHead.end(), n)
            var p = seekHead.dataAt
            while (p < end) {
                val seek = Element.at(b, p, end) ?: return -1L
                if (seek.unknownSize) return -1L
                if (seek.id == ID_SEEK) {
                    var target = -1L
                    var position = -1L
                    var q = seek.dataAt
                    val seekEnd = min(seek.end(), end)
                    while (q < seekEnd) {
                        val child = Element.at(b, q, seekEnd) ?: return -1L
                        if (child.unknownSize) return -1L
                        val childLen = child.size.toInt()
                        if (childLen !in 1..8 || child.dataAt + childLen > seekEnd) return -1L
                        if (child.id == ID_SEEK_ID) target = readUnsigned(b, child.dataAt, childLen)
                        if (child.id == ID_SEEK_POSITION) position = readUnsigned(b, child.dataAt, childLen)
                        q = child.end()
                    }
                    if (target == ID_CUES && position > 0L) return position
                }
                p = seek.end()
            }
            return -1L
        }

        internal fun apply(b: ByteArray, chain: Chain, cues: Long): Boolean {
            if (chain.positionLength < 8 && cues >= (1L shl (8 * chain.positionLength))) return false
            b[chain.idAt] = 0x1C
            b[chain.idAt + 1] = 0x53
            b[chain.idAt + 2] = 0xBB.toByte()
            b[chain.idAt + 3] = 0x6B
            for (i in 0 until chain.positionLength) {
                b[chain.positionAt + i] = (cues ushr (8 * (chain.positionLength - 1 - i))).toByte()
            }
            return true
        }

        private fun readUnsigned(b: ByteArray, at: Int, length: Int): Long {
            var v = 0L
            for (i in 0 until length) v = (v shl 8) or (b[at + i].toInt() and 0xFF).toLong()
            return v
        }
    }
}

/**
 * Measures real video FPS from the first 16 rendered frame presentation timestamps
 * (rejecting dropped/repeated frames) and captures decoder output `KEY_COLOR_TRANSFER`
 * for HDR detection when container metadata omits color info.
 */
@OptIn(UnstableApi::class)
class FrameRateProbe : VideoFrameMetadataListener {
    private val times = LongArray(FRAMES)
    private var count = 0

    @Volatile
    var fps: Double = -1.0
        private set

    private class HdrSample(val input: Format, val hdr: String?)

    @Volatile
    private var hdrSample: HdrSample? = null

    fun decoderHdr(current: Format?): String? {
        val sample = hdrSample ?: return null
        if (current == null) return sample.hdr
        return if (sample.input == current) sample.hdr else null
    }

    override fun onVideoFrameAboutToBeRendered(
        presentationTimeUs: Long,
        releaseTimeNs: Long,
        format: Format,
        mediaFormat: MediaFormat?,
    ) {
        val hdr = decoderHdrFromMediaFormat(mediaFormat)
        val cur = hdrSample
        if (cur == null || cur.input !== format || cur.hdr != hdr) {
            hdrSample = HdrSample(format, hdr)
        }
        if (count >= FRAMES) return
        if (count > 0 && presentationTimeUs <= times[count - 1]) count = 0
        times[count++] = presentationTimeUs
        if (count == FRAMES) {
            fps = fromTimes(times)
        }
    }

    companion object {
        private const val FRAMES = 16

        fun decoderHdrFromMediaFormat(mediaFormat: MediaFormat?): String? {
            if (mediaFormat == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
            if (!mediaFormat.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) return null
            return when (mediaFormat.getInteger(MediaFormat.KEY_COLOR_TRANSFER)) {
                MediaFormat.COLOR_TRANSFER_ST2084 -> "HDR10"
                MediaFormat.COLOR_TRANSFER_HLG -> "HLG"
                else -> null
            }
        }

        internal fun fromTimes(t: LongArray): Double {
            if (t.size < 2) return -1.0
            val gaps = LongArray(t.size - 1) { i -> t[i + 1] - t[i] }
            val sorted = gaps.clone().also { Arrays.sort(it) }
            val median = sorted[sorted.size / 2]
            if (median <= 0L) return -1.0
            var sum = 0L
            var n = 0
            for (g in gaps) {
                if (g * 10L >= median * 6L && g * 10L <= median * 16L) {
                    sum += g
                    n++
                }
            }
            return if (n > 0 && sum > 0L) 1_000_000.0 * n / sum else -1.0
        }
    }
}

/**
 * Display refresh-rate & resolution picker.
 * Snaps measured PTS frame rates to standard broadcast/film rates, maps 25/30 fps to 50/60 Hz
 * to avoid TV flicker, and accepts up to 5x multiples (e.g. 120 Hz for 24p/60p).
 */
object DisplayModePicker {
    data class Mode(val id: Int, val width: Int, val height: Int, val refresh: Double)

    private val STANDARD_RATES = doubleArrayOf(23.976, 24.0, 25.0, 29.97, 30.0, 50.0, 59.94, 60.0)

    fun snap(fps: Double): Double? {
        if (fps <= 0.0 || !fps.isFinite()) return null
        val best = STANDARD_RATES.minByOrNull { abs(it - fps) } ?: return null
        return if (abs(best - fps) <= 1.0) best else null
    }

    fun pick(
        modes: List<Mode>,
        current: Mode,
        fps: Double,
        width: Int = 0,
        height: Int = 0,
        rate: Boolean = true,
        only5060: Boolean = false,
        resolution: Boolean = false,
    ): Int? {
        if (modes.isEmpty() || (!rate && !resolution)) return null
        val sizes = modes.map { it.width to it.height }.distinct()
            .filter { it.first >= 1920 && it.second >= 1080 }
            .ifEmpty { listOf(current.width to current.height) }
        val size = if (resolution && width > 0 && height > 0) {
            sizes.filter { it.first >= width * 0.95 && it.second >= height * 0.95 }
                .minByOrNull { it.first * it.second }
                ?: throw IllegalStateException("No suitable video size found")
        } else {
            current.width to current.height
        }
        val atSize = modes.filter { it.width == size.first && it.height == size.second }
        if (atSize.isEmpty()) return null
        val video = if (rate) snap(fps) else null
        val wanted: Double? = when {
            video == null -> null
            video == 25.0 || video == 50.0 -> 50.0
            video == 29.97 || video == 59.94 -> 59.94
            video == 30.0 || video == 60.0 -> 60.0
            only5060 -> null
            else -> video
        }
        val chosen = if (wanted == null) {
            atSize.minByOrNull { abs(it.refresh - current.refresh) }
        } else {
            atSize.filter { multipleOf(it.refresh, wanted) }
                .minWithOrNull(
                    compareBy<Mode> { (it.refresh / wanted).roundToInt() }
                        .thenBy { abs(it.refresh / (it.refresh / wanted).roundToInt() - wanted) },
                )
                ?: if (resolution) atSize.minByOrNull { abs(it.refresh - current.refresh) } else null
        }
        return chosen?.id
    }

    private fun multipleOf(refresh: Double, fps: Double): Boolean {
        val k = (refresh / fps).roundToInt()
        if (k !in 1..5) return false
        return abs(refresh / k - fps) <= fps * 0.002 + 0.06
    }

    @Suppress("DEPRECATION")
    fun apply(
        activity: Activity?,
        fps: Double?,
        width: Int = 0,
        height: Int = 0,
        enabled: Boolean = true,
        only5060: Boolean = false,
    ) {
        val act = activity ?: return
        if (act.isFinishing || act.isDestroyed) return
        runCatching {
            val window = act.window ?: return
            val attrs = window.attributes ?: return
            if (!enabled || fps == null || !fps.isFinite() || fps <= 0.0) {
                if (attrs.preferredDisplayModeId != 0) {
                    attrs.preferredDisplayModeId = 0
                    window.attributes = attrs
                }
                return
            }
            val display: Display = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                act.display
            } else {
                window.windowManager.defaultDisplay
            }) ?: return
            val modes = display.supportedModes ?: return
            val current = display.mode ?: return
            val target = pick(
                modes = modes.map { Mode(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate.toDouble()) },
                current = Mode(current.modeId, current.physicalWidth, current.physicalHeight, current.refreshRate.toDouble()),
                fps = fps,
                width = width,
                height = height,
                rate = true,
                only5060 = only5060,
                resolution = false,
            ) ?: return
            if (target != current.modeId && attrs.preferredDisplayModeId != target) {
                attrs.preferredDisplayModeId = target
                window.attributes = attrs
            }
        }
    }
}

/**
 * Per-player A/V sync values (decisions.md: delay ownership is per player session,
 * never static or global). Created with the player, so a parked mini-player keeps
 * its own delays while another title plays with different ones.
 */
@OptIn(UnstableApi::class)
class AvSync internal constructor() {
    @Volatile internal var subtitleDelayUs: Long = 0L
        private set
    @Volatile internal var audioDelayUs: Long = 0L
        private set

    fun setSubtitleDelayMs(ms: Int) {
        subtitleDelayUs = ms.coerceIn(-SubtitleDelayRenderer.MAX_MS, SubtitleDelayRenderer.MAX_MS) * 1000L
    }

    fun setAudioDelayMs(ms: Int) {
        audioDelayUs = ms.coerceIn(-AudioDelaySink.MAX_MS, AudioDelaySink.MAX_MS) * 1000L
    }

    val subtitleDelayMs: Int get() = (subtitleDelayUs / 1000L).toInt()
    val audioDelayMs: Int get() = (audioDelayUs / 1000L).toInt()

    companion object {
        private val sessions =
            java.util.Collections.synchronizedMap(java.util.WeakHashMap<androidx.media3.exoplayer.ExoPlayer, AvSync>())

        /** The session for [player]; one is created on demand for players built elsewhere. */
        fun of(player: androidx.media3.exoplayer.ExoPlayer?): AvSync? = player?.let { p ->
            synchronized(sessions) { sessions.getOrPut(p) { AvSync() } }
        }

        internal fun attach(player: androidx.media3.exoplayer.ExoPlayer, avSync: AvSync) {
            synchronized(sessions) { sessions[player] = avSync }
        }
    }
}

/**
 * Live subtitle timing shift (±10 s).
 * Wraps Media3's `TextRenderer` and shifts positions by `-delayUs` on every render.
 */
@OptIn(UnstableApi::class)
class SubtitleDelayRenderer private constructor(
    renderer: Renderer,
    private val avSync: AvSync,
    private val shown: Shown,
) : ForwardingRenderer(renderer) {

    private var appliedUs = 0L
    private var streamOffsetUs = 0L
    private var timedCues = false

    private fun delayUs(): Long = avSync.subtitleDelayUs

    private fun shift(positionUs: Long): Long =
        if (positionUs == C.TIME_UNSET || positionUs == C.TIME_END_OF_SOURCE) positionUs else positionUs - appliedUs

    private fun noteStream(formats: Array<Format>, offsetUs: Long) {
        streamOffsetUs = offsetUs
        timedCues = formats.isNotEmpty() && formats[0].sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES
    }

    @Throws(ExoPlaybackException::class)
    override fun enable(
        configuration: RendererConfiguration,
        formats: Array<Format>,
        stream: SampleStream,
        positionUs: Long,
        joining: Boolean,
        mayRenderStartOfStream: Boolean,
        startPositionUs: Long,
        offsetUs: Long,
        mediaPeriodId: MediaSource.MediaPeriodId,
    ) {
        appliedUs = delayUs()
        noteStream(formats, offsetUs)
        super.enable(
            configuration,
            formats,
            stream,
            shift(positionUs),
            joining,
            mayRenderStartOfStream,
            shift(startPositionUs),
            offsetUs,
            mediaPeriodId,
        )
    }

    @Throws(ExoPlaybackException::class)
    override fun replaceStream(
        formats: Array<Format>,
        stream: SampleStream,
        startPositionUs: Long,
        offsetUs: Long,
        mediaPeriodId: MediaSource.MediaPeriodId,
    ) {
        noteStream(formats, offsetUs)
        super.replaceStream(formats, stream, startPositionUs, offsetUs, mediaPeriodId)
    }

    @Throws(ExoPlaybackException::class)
    override fun resetPosition(positionUs: Long, sampleStreamIsResetToKeyFrame: Boolean) {
        appliedUs = delayUs()
        super.resetPosition(shift(positionUs), sampleStreamIsResetToKeyFrame)
    }

    @Throws(ExoPlaybackException::class)
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        val now = delayUs()
        if (now != appliedUs) {
            val later = now > appliedUs
            appliedUs = now
            if (later && timedCues) shown.clearIfAfter(shift(positionUs) - streamOffsetUs)
        }
        super.render(shift(positionUs), elapsedRealtimeUs)
    }

    override fun getDurationToProgressUs(positionUs: Long, elapsedRealtimeUs: Long): Long =
        super.getDurationToProgressUs(shift(positionUs), elapsedRealtimeUs)

    private class Shown(private val output: TextOutput, looper: Looper?) : TextOutput {
        private val handler = looper?.let(::Handler)
        private var visible = false
        private var sinceUs = C.TIME_UNSET

        override fun onCues(cueGroup: CueGroup) {
            visible = cueGroup.cues.isNotEmpty()
            sinceUs = cueGroup.presentationTimeUs
            deliver(cueGroup)
        }

        fun clearIfAfter(periodPositionUs: Long) {
            if (!visible || sinceUs == C.TIME_UNSET || sinceUs <= periodPositionUs) return
            visible = false
            deliver(CueGroup(ImmutableList.of(), periodPositionUs))
        }

        private fun deliver(cueGroup: CueGroup) {
            if (handler == null) send(cueGroup) else handler.post { send(cueGroup) }
        }

        @Suppress("DEPRECATION")
        private fun send(cueGroup: CueGroup) {
            output.onCues(cueGroup.cues)
            output.onCues(cueGroup)
        }
    }

    companion object {
        const val MAX_MS = 10_000

        fun create(output: TextOutput, outputLooper: Looper?, avSync: AvSync): Renderer {
            val shown = Shown(output, outputLooper)
            return SubtitleDelayRenderer(TextRenderer(shown, null), avSync, shown)
        }
    }
}

/**
 * Live audio delay / A/V sync (±5 s).
 * Shifts `AudioSink.getCurrentPositionUs` so video moves relative to sound immediately.
 */
@OptIn(UnstableApi::class)
class AudioDelaySink private constructor(
    sink: AudioSink,
    private val avSync: AvSync,
) : ForwardingAudioSink(sink) {

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val position = super.getCurrentPositionUs(sourceEnded)
        if (position == AudioSink.CURRENT_POSITION_NOT_SET) return position
        return max(0L, position + avSync.audioDelayUs)
    }

    companion object {
        const val MAX_MS = 5_000

        fun wrap(sink: AudioSink, avSync: AvSync): AudioSink = AudioDelaySink(sink, avSync)
    }
}

/**
 * Remote hold-accelerating seek step ladder.
 * A tap moves by `tapSec`; holding scales `10s -> 30s -> 1m -> 2m -> 5m` capped at 5 steps/sec.
 */
class ScrubSteps(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private var holdStartMs: Long? = null
    private var lastStepMs: Long? = null
    private var lastPressMs: Long? = null

    fun nextMs(tapSec: Int, repeat: Boolean? = null): Long? {
        val now = clockMs()
        val last = lastPressMs
        lastPressMs = now
        val held = repeat ?: (last != null && now - last < REPEAT_GAP_MS)
        val baseSec = tapSec.coerceAtLeast(5)
        if (!held || holdStartMs == null) {
            holdStartMs = now
            lastStepMs = now
            return baseSec * 1000L
        }
        val prevStep = lastStepMs ?: 0L
        if (now - prevStep < MIN_GAP_MS) return null
        lastStepMs = now
        val heldFor = now - (holdStartMs ?: now)
        val ladderSec = when {
            heldFor < 1500L -> 10
            heldFor < 3000L -> 30
            heldFor < 4500L -> 60
            heldFor < 6500L -> 120
            else -> 300
        }
        return max(baseSec, ladderSec) * 1000L
    }

    fun reset() {
        holdStartMs = null
        lastStepMs = null
        lastPressMs = null
    }

    companion object {
        const val MIN_GAP_MS = 200L
        const val REPEAT_GAP_MS = 350L
        const val COMMIT_DELAY_MS = 700L
    }
}

/**
 * 7-mode persisted picture fit.
 */
enum class VideoFit(val id: String, val label: String) {
    FIT("fit", "Fit"),
    STRETCH("stretch", "Stretched"),
    CROP("crop", "Crop"),
    FIT_HEIGHT("fitHeight", "Fit height"),
    FIT_WIDTH("fitWidth", "Fit width"),
    ZOOM("zoom", "Slight zoom"),
    CINEMA("cinema", "Cinema zoom");

    fun next(): VideoFit = entries[(ordinal + 1) % entries.size]

    companion object {
        const val ZOOM_FACTOR = 1.12f
        const val CINEMA_SCALE = 1.34f // 2.39:1 burned into 16:9 (2.39 / 1.778)

        fun byId(id: String?): VideoFit = entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: FIT
    }
}

/**
 * Keyless community intro/recap/outro segments from IntroDB (`https://api.introdb.app`).
 */
object IntroDb {
    private val IMDB_PATTERN = Regex("^tt\\d+$")
    private val cache = ConcurrentHashMap<String, List<SkipSegment>>()
    private val tmdbToImdb = ConcurrentHashMap<Int, String>()

    suspend fun fetch(
        prefs: Prefs,
        imdbId: String?,
        tmdbId: Int?,
        season: Int?,
        episode: Int?,
    ): List<SkipSegment> {
        val s = season ?: return emptyList()
        val e = episode ?: return emptyList()
        if (s < 0 || e <= 0) return emptyList()
        var imdb = imdbId?.takeIf { IMDB_PATTERN.matches(it) }
        if (imdb == null && tmdbId != null && tmdbId > 0 && prefs.hasMetadata) {
            imdb = tmdbToImdb[tmdbId] ?: resolveShowImdb(prefs, tmdbId)?.also { tmdbToImdb[tmdbId] = it }
        }
        val id = imdb ?: return emptyList()
        val key = "$id:$s:$e"
        cache[key]?.let { return it }
        val url = "https://api.introdb.app/segments?imdb_id=$id&season=$s&episode=$e"
        val found = attempt {
            val body = Net.get(url, timeoutMs = 8_000)
            parse(JSONObject(body))
        }.getOrDefault(emptyList())
        if (cache.size > 200) cache.clear()
        cache[key] = found
        return found
    }

    private suspend fun resolveShowImdb(prefs: Prefs, tmdbId: Int): String? {
        val url = "https://api.themoviedb.org/3/tv/$tmdbId/external_ids" +
            if (prefs.tmdbToken.isBlank()) "?api_key=${prefs.tmdbKey}" else ""
        val headers = if (prefs.tmdbToken.isNotBlank()) {
            mapOf("Authorization" to "Bearer ${prefs.tmdbToken}")
        } else {
            emptyMap()
        }
        return attempt {
            val json = JSONObject(Net.get(url, headers = headers, timeoutMs = 8_000))
            json.strOrNull("imdb_id")?.takeIf { IMDB_PATTERN.matches(it) }
        }.getOrNull()
    }

    internal fun parse(body: JSONObject): List<SkipSegment> {
        val out = mutableListOf<SkipSegment>()
        listOf("intro" to "intro", "recap" to "recap", "outro" to "outro").forEach { (field, type) ->
            val obj = body.optJSONObject(field) ?: return@forEach
            val start = readMs(obj, "start_sec", "start_ms") ?: return@forEach
            val end = readMs(obj, "end_sec", "end_ms") ?: return@forEach
            val len = end - start
            if (start < 0L || len < 3_000L || len > 600_000L) return@forEach
            out += SkipSegment(type = type, startMs = start, endMs = end, source = "introdb")
        }
        return out.sortedBy { it.startMs }
    }

    private fun readMs(obj: JSONObject, secKey: String, msKey: String): Long? {
        if (obj.has(secKey) && !obj.isNull(secKey)) {
            val sec = obj.optDouble(secKey, Double.NaN)
            if (sec.isFinite()) return (sec * 1000.0).toLong()
        }
        if (obj.has(msKey) && !obj.isNull(msKey)) {
            val ms = obj.optDouble(msKey, Double.NaN)
            if (ms.isFinite()) return ms.toLong()
        }
        return null
    }
}

/**
 * App-wide sleep timer surviving episode auto-advance and live channel reconnects.
 */
object AppSleepTimer {
    private val _endAtMs = MutableStateFlow(0L)
    val endAtMs: StateFlow<Long> = _endAtMs

    private val _selectedMinutes = MutableStateFlow(0)
    val selectedMinutes: StateFlow<Int> = _selectedMinutes

    fun setMinutes(minutes: Int) {
        if (minutes <= 0) {
            clear()
        } else {
            _selectedMinutes.value = minutes
            _endAtMs.value = System.currentTimeMillis() + minutes * 60_000L
        }
    }

    fun clear() {
        _selectedMinutes.value = 0
        _endAtMs.value = 0L
    }

    fun remainingMs(nowMs: Long = System.currentTimeMillis()): Long {
        val end = _endAtMs.value
        if (end <= 0L) return 0L
        return (end - nowMs).coerceAtLeast(0L)
    }

    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean {
        val end = _endAtMs.value
        return end > 0L && nowMs >= end
    }
}
