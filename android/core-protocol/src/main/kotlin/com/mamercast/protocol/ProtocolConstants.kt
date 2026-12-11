package com.mamercast.protocol

object ProtocolConstants {
    const val PROTOCOL_VERSION = 1
    const val MDNS_SERVICE_TYPE = "_mamercast._tcp."
    const val DEFAULT_PORT = 19500
    const val HEADER_SIZE_BYTES = 16
    const val MAX_PAYLOAD_SIZE = 8 * 1024 * 1024 // 8 MB sanity cap
    const val HEARTBEAT_INTERVAL_MS = 3_000L

    const val CODEC_H264 = "h264"
    const val CODEC_HEVC = "hevc"
    const val CODEC_AAC = "aac"
    const val CODEC_OPUS = "opus"

    const val MIME_H264 = "video/avc"
    const val MIME_HEVC = "video/hevc"
}

enum class PacketType(val code: Byte) {
    HELLO(0x01),
    VIDEO_CONFIG(0x02),
    VIDEO_FRAME(0x03),
    AUDIO_CONFIG(0x04),
    AUDIO_FRAME(0x05),
    CONTROL(0x06);

    companion object {
        fun fromCode(code: Byte): PacketType =
            entries.firstOrNull { it.code == code }
                ?: throw IllegalArgumentException("Unknown MamerCast packet type: 0x%02x".format(code))
    }
}

object PacketFlags {
    const val NONE: Int = 0x00
    const val KEYFRAME: Int = 0x01
    const val CODEC_CONFIG: Int = 0x02
    const val END_OF_STREAM: Int = 0x04

    fun has(flags: Int, mask: Int): Boolean = (flags and mask) != 0
}
