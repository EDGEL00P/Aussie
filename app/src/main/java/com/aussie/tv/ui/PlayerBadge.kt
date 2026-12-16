package com.aussie.tv.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.common.util.UnstableApi
import java.util.Locale
import kotlin.math.roundToInt

/**
 * What is actually playing, read from the player rather than the source's name.
 *
 * The video side comes from the selected video format and the decoder's current
 * frame size; the audio side from the selected audio track. Both change during
 * playback (adaptive switches, a language change), so [readPlaybackBadge] is
 * cheap and callers refresh it on the player's own events.
 */
internal data class PlaybackBadgeInfo(
    val quality: String? = null,
    val hdr: String? = null,
    val audio: String? = null,
    val channels: String? = null,
    val language: String? = null,
) {
    val isEmpty: Boolean
        get() = quality == null && hdr == null && audio == null && channels == null && language == null

    /** "Atmos 5.1", "AAC Stereo", or just one of the two. */
    val audioLine: String?
        get() = listOfNotNull(audio, channels).joinToString(" ").ifBlank { null }
}

@Suppress("DEPRECATION")
@OptIn(UnstableApi::class)
internal fun readPlaybackBadge(player: ExoPlayer, decoderHdr: String? = null): PlaybackBadgeInfo {
    val format = player.videoFormat
    val size = player.videoSize
    val rotated = size.unappliedRotationDegrees % 180 != 0
    val width = if (size.width > 0) (if (rotated) size.height else size.width) else format?.width ?: 0
    val height = if (size.height > 0) (if (rotated) size.width else size.height) else format?.height ?: 0
    val audio = selectedAudioFormat(player.currentTracks) ?: player.audioFormat
    return PlaybackBadgeInfo(
        quality = qualityLabel(width, height),
        hdr = hdrLabel(format, decoderHdr),
        audio = audioLabel(audio),
        channels = channelLabel(audio?.channelCount ?: 0),
        language = languageLabel(audio?.language),
    )
}

private fun selectedAudioFormat(tracks: Tracks?): Format? {
    if (tracks == null) return null
    for (group in tracks.groups) {
        if (group.type != C.TRACK_TYPE_AUDIO) continue
        for (index in 0 until group.length) {
            if (group.isTrackSelected(index)) return group.getTrackFormat(index)
        }
    }
    return null
}

/**
 * A scope film is 1920x800 but still sold as 1080p, so compare the picture
 * against a 16:9 frame instead of trusting the raw height.
 */
private fun qualityLabel(width: Int, height: Int): String? {
    if (width <= 0 || height <= 0) return null
    val nominal = if (width.toDouble() / height > 1.90) {
        (width * 9.0 / 16.0).roundToInt()
    } else {
        height
    }
    return when {
        width >= 3800 || nominal >= 2000 -> "4K"
        width >= 2500 || nominal >= 1400 -> "1440p"
        width >= 1800 || nominal >= 1000 -> "1080p"
        width >= 1200 || nominal >= 700 -> "720p"
        nominal >= 560 -> "576p"
        nominal >= 460 -> "480p"
        nominal >= 340 -> "360p"
        else -> "${nominal}p"
    }
}

private val DOLBY_VISION_CODECS = listOf("dvhe", "dvh1", "dav1", "dvav", "dva1")

/**
 * Dolby Vision is in the sample entry or codec string. HDR10 and HLG are in
 * the colour metadata or the decoder's reported output `KEY_COLOR_TRANSFER`
 * (Shield HEVC streams often omit container `colorInfo`).
 */
@OptIn(UnstableApi::class)
private fun hdrLabel(format: Format?, decoderHdr: String? = null): String? {
    if (format == null) return decoderHdr
    val codecs = format.codecs?.lowercase(Locale.US).orEmpty()
    if (format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION ||
        DOLBY_VISION_CODECS.any { codecs.startsWith(it) }
    ) {
        return "Dolby Vision"
    }
    val hint = listOfNotNull(format.codecs, format.label, format.id)
        .joinToString(" ").lowercase(Locale.US)
    val plus = "hdr10+" in hint || "hdr10plus" in hint || "hdr10 plus" in hint
    return when (format.colorInfo?.colorTransfer) {
        C.COLOR_TRANSFER_ST2084 -> if (plus) "HDR10+" else "HDR10"
        C.COLOR_TRANSFER_HLG -> "HLG"
        else -> when {
            plus -> "HDR10+"
            decoderHdr == "HDR10" -> "HDR10"
            decoderHdr == "HLG" -> "HLG"
            else -> null
        }
    }
}

@Suppress("DEPRECATION")
@OptIn(UnstableApi::class)
internal fun audioLabel(format: Format?): String? {
    val mime = format?.sampleMimeType ?: return null
    val hint = listOfNotNull(format.codecs, format.label)
        .joinToString(" ").lowercase(Locale.US)
    fun atmos(base: String): String = if ("atmos" in hint || "joc" in hint) "Atmos" else base
    return when (mime) {
        MimeTypes.AUDIO_E_AC3_JOC -> "Atmos"
        MimeTypes.AUDIO_E_AC3 -> atmos("DD+")
        MimeTypes.AUDIO_AC3 -> atmos("DD")
        MimeTypes.AUDIO_TRUEHD -> atmos("TrueHD")
        MimeTypes.AUDIO_DTS_HD -> if ("dts:x" in hint || "dtsx" in hint) "DTS:X" else "DTS-HD"
        MimeTypes.AUDIO_DTS_X -> "DTS:X"
        MimeTypes.AUDIO_DTS -> "DTS"
        MimeTypes.AUDIO_DTS_EXPRESS -> "DTS Express"
        MimeTypes.AUDIO_DTS_UHD_P2 -> "DTS-UHD"
        MimeTypes.AUDIO_AC4 -> atmos("AC-4")
        MimeTypes.AUDIO_AAC -> "AAC"
        MimeTypes.AUDIO_OPUS -> "Opus"
        MimeTypes.AUDIO_VORBIS -> "Vorbis"
        MimeTypes.AUDIO_FLAC -> "FLAC"
        MimeTypes.AUDIO_ALAC -> "ALAC"
        MimeTypes.AUDIO_MPEG -> "MP3"
        MimeTypes.AUDIO_MPEG_L1 -> "MP1"
        MimeTypes.AUDIO_MPEG_L2 -> "MP2"
        MimeTypes.AUDIO_RAW -> "PCM"
        MimeTypes.AUDIO_IAMF -> "IAMF"
        MimeTypes.AUDIO_DSD -> "DSD"
        MimeTypes.AUDIO_UNKNOWN -> null
        else -> mime.substringAfter('/').substringBefore(';').uppercase(Locale.US).ifBlank { null }
    }
}

internal fun channelLabel(count: Int): String? = when (count) {
    1 -> "Mono"
    2 -> "Stereo"
    5 -> "5.0"
    6 -> "5.1"
    7 -> "6.1"
    8 -> "7.1"
    else -> null
}

private val NON_LANGUAGES = setOf("und", "unknown", "mul", "zxx", "mis", "none", "null")

/** ISO 639-2 codes media files usually carry ("eng", "fra") mapped to 639-1. */
private val ISO3_TO_2: Map<String, String> by lazy {
    Locale.getISOLanguages().mapNotNull { two ->
        val three = runCatching { Locale.forLanguageTag(two).getISO3Language() }.getOrNull()
            ?.lowercase(Locale.US)
            ?.takeIf { it.length == 3 }
        if (three == null) null else three to two
    }.toMap()
}

internal fun languageLabel(tag: String?): String? {
    val raw = tag?.trim()?.lowercase(Locale.US)?.substringBefore('-') ?: return null
    if (raw.isBlank() || raw in NON_LANGUAGES) return null
    val code = if (raw.length == 3) ISO3_TO_2[raw] ?: raw else raw
    val name = Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH)
    if (name.isBlank() || name.equals(code, ignoreCase = true) || name.length > 24) return null
    return name.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
}

private enum class BadgeTone { Solid, Accent, Quiet }

private data class BadgeTag(val text: String, val tone: BadgeTone)

/**
 * The technical strip beside a title, in the shape the streamers use: a solid
 * classification box for the quality, an accent tag for the HDR format, and
 * quiet outlined tags for the active audio and language.
 */
@Composable
internal fun PlaybackBadges(
    info: PlaybackBadgeInfo?,
    modifier: Modifier = Modifier,
    certification: String? = null,
) {
    val tags = buildList {
        certification?.trim()?.takeIf { it.isNotBlank() }?.let { add(BadgeTag(it, BadgeTone.Quiet)) }
        info?.quality?.let { add(BadgeTag(it, BadgeTone.Solid)) }
        info?.hdr?.let { add(BadgeTag(it, BadgeTone.Accent)) }
        info?.audioLine?.let { add(BadgeTag(it, BadgeTone.Quiet)) }
        info?.language?.let { add(BadgeTag(it, BadgeTone.Quiet)) }
    }
    if (tags.isEmpty()) return
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tags.forEach { PlaybackTag(it) }
    }
}

@Composable
private fun PlaybackTag(tag: BadgeTag) {
    val shape = RoundedCornerShape(Radii.xs)
    val fg = when (tag.tone) {
        BadgeTone.Solid -> PlayerInk
        BadgeTone.Accent -> MaterialTheme.colorScheme.accentStrong
        BadgeTone.Quiet -> PlayerPaper
    }
    val bg = if (tag.tone == BadgeTone.Solid) PlayerPaper else PlayerInk.copy(alpha = 0.44f)
    val line = when (tag.tone) {
        BadgeTone.Solid -> Color.Transparent
        BadgeTone.Accent -> MaterialTheme.colorScheme.accentStrong.copy(alpha = 0.70f)
        BadgeTone.Quiet -> MaterialTheme.colorScheme.outline
    }
    Box(
        Modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, line, shape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Txt(
            tag.text.uppercase(Locale.US),
            cond(11.sp, fg, 1.5.sp),
            maxLines = 1,
        )
    }
}
