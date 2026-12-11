package com.mamercast.sender.domain.model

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

data class CastSettings(
    val resolution: ResolutionPreset = ResolutionPreset.HD_720P,
    val fps: Int = 60,
    val bitrateMbps: Int = 4,
    val iFrameIntervalSec: Int = 2,
    val dropStaleFrames: Boolean = true,
    val deviceName: String = "",
) {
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

    fun summary(): String = "${resolution.label} • ${fps}fps • ${bitrateMbps} Mbps"
}
