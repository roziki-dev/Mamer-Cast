package com.mamercast.sender.domain.model

import com.mamercast.protocol.ProtocolConstants
import kotlin.math.min
import kotlin.math.roundToInt

enum class ResolutionPreset(val label: String, val maxShortEdge: Int) {
    SD_480P("480p", 480),
    HD_720P("720p", 720),
    FHD_1080P("1080p", 1080);

    companion object {
        fun fromNameOrDefault(name: String?): ResolutionPreset =
            entries.firstOrNull { it.name == name } ?: HD_720P
    }
}

enum class VideoCodecOption(
    val shortLabel: String,
    val protocolCodec: String,
    val mimeType: String,
) {
    H264("H.264", ProtocolConstants.CODEC_H264, ProtocolConstants.MIME_H264),
    HEVC("HEVC", ProtocolConstants.CODEC_HEVC, ProtocolConstants.MIME_HEVC);

    companion object {
        fun fromNameOrDefault(name: String?): VideoCodecOption =
            entries.firstOrNull { it.name == name } ?: HEVC
    }
}

enum class AudioOutputMode(val shortLabel: String) {
    OFF("Off"),
    TV_ONLY("TV Only"),
    BOTH("Phone + TV");

    companion object {
        fun fromNameOrDefault(name: String?): AudioOutputMode =
            entries.firstOrNull { it.name == name } ?: BOTH
    }
}

data class CastSettings(
    val videoCodec: VideoCodecOption = VideoCodecOption.HEVC,
    val resolution: ResolutionPreset = ResolutionPreset.HD_720P,
    val fps: Int = 60,
    val bitrateMbps: Int = 4,
    val iFrameIntervalSec: Int = 2,
    val dropStaleFrames: Boolean = true,
    val adaptiveBitrate: Boolean = true,
    val audioMode: AudioOutputMode = AudioOutputMode.BOTH,
    val deviceName: String = "",
) {
    val isAudioEnabled: Boolean
        get() = audioMode != AudioOutputMode.OFF

    val bitrateBps: Int
        get() = bitrateMbps.coerceIn(1, 20) * 1_000_000

    fun computeAlignedSize(sourceWidth: Int, sourceHeight: Int): Pair<Int, Int> {
        val shortEdge = min(sourceWidth, sourceHeight).coerceAtLeast(1)
        val scale = if (shortEdge > resolution.maxShortEdge) {
            resolution.maxShortEdge.toFloat() / shortEdge
        } else {
            1f
        }
        val width = ((sourceWidth * scale).roundToInt() / 16).coerceAtLeast(1) * 16
        val height = ((sourceHeight * scale).roundToInt() / 16).coerceAtLeast(1) * 16
        return width to height
    }

    fun summary(): String {
        val audioTag = when (audioMode) {
            AudioOutputMode.OFF -> ""
            AudioOutputMode.TV_ONLY -> " • TV Audio"
            AudioOutputMode.BOTH -> " • Dual Audio"
        }
        return "WebRTC • ${resolution.label} • ${fps}fps • ${bitrateMbps} Mbps$audioTag"
    }
}
