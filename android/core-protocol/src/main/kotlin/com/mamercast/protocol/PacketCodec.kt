package com.mamercast.protocol

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object PacketCodec {
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun writePacket(output: OutputStream, packet: MamerPacket) {
        val payloadSize = packet.payload.size
        if (payloadSize > ProtocolConstants.MAX_PAYLOAD_SIZE) {
            throw IOException("Payload too large: $payloadSize bytes")
        }

        val header = ByteBuffer.allocate(ProtocolConstants.HEADER_SIZE_BYTES)
            .order(ByteOrder.BIG_ENDIAN)
            .put(packet.type.code)
            .put((packet.flags and 0xFF).toByte())
            .putShort((packet.reserved and 0xFFFF).toShort())
            .putLong(packet.ptsUs)
            .putInt(payloadSize)
            .array()

        output.write(header)
        if (payloadSize > 0) {
            output.write(packet.payload)
        }
        output.flush()
    }

    /**
     * Reads the next [MamerPacket] from [input], or returns `null` if the stream closed cleanly
     * at a packet boundary.
     */
    fun readPacket(input: InputStream): MamerPacket? {
        val header = ByteArray(ProtocolConstants.HEADER_SIZE_BYTES)
        val firstRead = readFullyOrEof(input, header)
        if (!firstRead) return null

        val buf = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        val type = PacketType.fromCode(buf.get())
        val flags = buf.get().toInt() and 0xFF
        val reserved = buf.getShort().toInt() and 0xFFFF
        val ptsUs = buf.getLong()
        val payloadLength = buf.getInt()

        if (payloadLength < 0 || payloadLength > ProtocolConstants.MAX_PAYLOAD_SIZE) {
            throw IOException("Invalid payload length: $payloadLength")
        }

        val payload = ByteArray(payloadLength)
        if (payloadLength > 0) {
            readFully(input, payload)
        }

        return MamerPacket(
            type = type,
            flags = flags,
            ptsUs = ptsUs,
            payload = payload,
            reserved = reserved,
        )
    }

    inline fun <reified T> encodeJson(value: T): ByteArray =
        json.encodeToString(value).encodeToByteArray()

    inline fun <reified T> decodeJson(payload: ByteArray): T =
        json.decodeFromString(payload.decodeToString())

    private fun readFullyOrEof(input: InputStream, target: ByteArray): Boolean {
        var offset = 0
        while (offset < target.size) {
            val read = input.read(target, offset, target.size - offset)
            if (read < 0) {
                if (offset == 0) return false
                throw EOFException("Unexpected EOF while reading packet header ($offset/${target.size})")
            }
            offset += read
        }
        return true
    }

    private fun readFully(input: InputStream, target: ByteArray) {
        var offset = 0
        while (offset < target.size) {
            val read = input.read(target, offset, target.size - offset)
            if (read < 0) {
                throw EOFException("Unexpected EOF while reading packet payload ($offset/${target.size})")
            }
            offset += read
        }
    }
}
