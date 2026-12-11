package com.mamercast.protocol

import kotlinx.serialization.Serializable

data class MamerPacket(
    val type: PacketType,
    val flags: Int = PacketFlags.NONE,
    val ptsUs: Long = 0L,
    val payload: ByteArray = ByteArray(0),
    val reserved: Int = 0,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MamerPacket) return false
        return type == other.type &&
            flags == other.flags &&
            ptsUs == other.ptsUs &&
            reserved == other.reserved &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = type.hashCode()
        result = 31 * result + flags
        result = 31 * result + ptsUs.hashCode()
        result = 31 * result + reserved
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

@Serializable
data class Capabilities(
    val videoCodecs: List<String> = listOf(ProtocolConstants.CODEC_H264),
    val audio: Boolean = false,
)

@Serializable
data class HelloPayload(
    val version: Int = ProtocolConstants.PROTOCOL_VERSION,
    val platform: String,
    val deviceName: String,
    val capabilities: Capabilities = Capabilities(),
)

@Serializable
data class VideoConfigPayload(
    val codec: String = ProtocolConstants.CODEC_H264,
    val width: Int,
    val height: Int,
    val rotation: Int = 0,
    val fps: Int = 60,
    val bitrate: Int = 6_000_000,
)

/** Reserved for Phase 3 audio support. */
@Serializable
data class AudioConfigPayload(
    val codec: String = ProtocolConstants.CODEC_AAC,
    val sampleRate: Int = 48_000,
    val channels: Int = 2,
    val bitrate: Int = 128_000,
)

@Serializable
data class ControlPayload(
    val action: String,
    val ts: Long? = null,
    val rotation: Int? = null,
    val width: Int? = null,
    val height: Int? = null,
    val reason: String? = null,
    val sdp: String? = null,
    val sdpMid: String? = null,
    val sdpMLineIndex: Int? = null,
    val candidate: String? = null,
) {
    companion object {
        const val ACTION_PING = "PING"
        const val ACTION_PONG = "PONG"
        const val ACTION_REQUEST_KEYFRAME = "REQUEST_KEYFRAME"
        const val ACTION_ROTATION_CHANGED = "ROTATION_CHANGED"
        const val ACTION_STOP = "STOP"
        const val ACTION_WEBRTC_OFFER = "WEBRTC_OFFER"
        const val ACTION_WEBRTC_ANSWER = "WEBRTC_ANSWER"
        const val ACTION_WEBRTC_ICE = "WEBRTC_ICE"

        fun ping(ts: Long = System.currentTimeMillis()) = ControlPayload(action = ACTION_PING, ts = ts)
        fun pong(ts: Long) = ControlPayload(action = ACTION_PONG, ts = ts)
        fun requestKeyframe() = ControlPayload(action = ACTION_REQUEST_KEYFRAME)
        fun rotationChanged(rotation: Int, width: Int, height: Int) =
            ControlPayload(action = ACTION_ROTATION_CHANGED, rotation = rotation, width = width, height = height)
        fun stop(reason: String = "user_stopped") = ControlPayload(action = ACTION_STOP, reason = reason)
        fun webrtcOffer(sdp: String) = ControlPayload(action = ACTION_WEBRTC_OFFER, sdp = sdp)
        fun webrtcAnswer(sdp: String) = ControlPayload(action = ACTION_WEBRTC_ANSWER, sdp = sdp)
        fun webrtcIce(sdpMid: String, sdpMLineIndex: Int, candidate: String) =
            ControlPayload(
                action = ACTION_WEBRTC_ICE,
                sdpMid = sdpMid,
                sdpMLineIndex = sdpMLineIndex,
                candidate = candidate,
            )
    }
}
