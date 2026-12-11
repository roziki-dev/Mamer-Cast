package com.mamercast.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

class PacketCodecTest {

    @Test
    fun roundTripVideoFrameAndControlPackets() {
        val out = ByteArrayOutputStream()

        val hello = HelloPayload(platform = "android", deviceName = "Pixel 9")
        val videoConfig = VideoConfigPayload(width = 1080, height = 1920, rotation = 0, fps = 60)
        val nalBytes = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65, 0x11, 0x22, 0x33)
        val audioConfig = AudioConfigPayload(codec = ProtocolConstants.CODEC_AAC, sampleRate = 48_000, channels = 2)
        val ping = ControlPayload.ping(123_456_789L)

        val packets = listOf(
            MamerPacket(PacketType.HELLO, payload = PacketCodec.encodeJson(hello)),
            MamerPacket(PacketType.VIDEO_CONFIG, payload = PacketCodec.encodeJson(videoConfig)),
            MamerPacket(
                type = PacketType.VIDEO_FRAME,
                flags = PacketFlags.KEYFRAME or PacketFlags.CODEC_CONFIG,
                ptsUs = 987_654_321_000L,
                payload = nalBytes,
            ),
            MamerPacket(PacketType.AUDIO_CONFIG, payload = PacketCodec.encodeJson(audioConfig)),
            MamerPacket(PacketType.CONTROL, payload = PacketCodec.encodeJson(ping)),
        )

        packets.forEach { PacketCodec.writePacket(out, it) }

        val input = ByteArrayInputStream(out.toByteArray())
        val decoded = mutableListOf<MamerPacket>()
        while (true) {
            val pkt = PacketCodec.readPacket(input) ?: break
            decoded.add(pkt)
        }

        assertEquals(packets.size, decoded.size)
        assertEquals(hello, PacketCodec.decodeJson<HelloPayload>(decoded[0].payload))
        assertEquals(videoConfig, PacketCodec.decodeJson<VideoConfigPayload>(decoded[1].payload))
        assertTrue(PacketFlags.has(decoded[2].flags, PacketFlags.KEYFRAME))
        assertTrue(PacketFlags.has(decoded[2].flags, PacketFlags.CODEC_CONFIG))
        assertEquals(987_654_321_000L, decoded[2].ptsUs)
        assertArrayEquals(nalBytes, decoded[2].payload)
        assertEquals(audioConfig, PacketCodec.decodeJson<AudioConfigPayload>(decoded[3].payload))
        assertEquals(ping, PacketCodec.decodeJson<ControlPayload>(decoded[4].payload))
        assertNull(PacketCodec.readPacket(input))
    }

    @Test(expected = IOException::class)
    fun rejectsOversizedPayload() {
        val out = ByteArrayOutputStream()
        val oversized = ByteArray(ProtocolConstants.MAX_PAYLOAD_SIZE + 1)
        PacketCodec.writePacket(out, MamerPacket(PacketType.VIDEO_FRAME, payload = oversized))
    }
}
