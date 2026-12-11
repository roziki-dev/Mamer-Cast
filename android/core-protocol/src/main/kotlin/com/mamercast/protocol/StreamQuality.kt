package com.mamercast.protocol

import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Reusable video quality presets and hardware-encoder dimension alignment helpers.
 */
enum class StreamQuality(
    val label: String,
    val maxShortEdge: Int,
    val fps: Int,
    val bitrateBps: Int,
) {
    HD_720P_60(label = "720p 60fps", maxShortEdge = 720, fps = 60, bitrateBps = 4_000_000),
    FHD_1080P_60(label = "1080p 60fps", maxShortEdge = 1080, fps = 60, bitrateBps = 7_000_000);

    fun computeAlignedSize(sourceWidth: Int, sourceHeight: Int): Pair<Int, Int> {
        val shortEdge = min(sourceWidth, sourceHeight).coerceAtLeast(1)
        val scale = if (shortEdge > maxShortEdge) maxShortEdge.toFloat() / shortEdge else 1f
        val width = ((sourceWidth * scale).roundToInt() / 16).coerceAtLeast(1) * 16
        val height = ((sourceHeight * scale).roundToInt() / 16).coerceAtLeast(1) * 16
        return width to height
    }

    companion object {
        fun fromNameOrDefault(name: String?): StreamQuality =
            entries.firstOrNull { it.name == name } ?: HD_720P_60
    }
}
