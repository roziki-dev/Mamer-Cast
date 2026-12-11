package com.mamercast.protocol

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.net.Socket

/**
 * Reusable low-latency TCP packet channel shared by both Receiver and Sender.
 * Enforces TCP_NODELAY, thread-safe packet writes, and clean resource teardown.
 */
class PacketChannel(
    private val socket: Socket,
    readBufferBytes: Int = 128 * 1024,
    writeBufferBytes: Int = 128 * 1024,
) : Closeable {

    private val input: BufferedInputStream
    private val output: BufferedOutputStream
    private val writeLock = Any()

    @Volatile
    private var closed = false

    val remoteHost: String
        get() = socket.inetAddress?.hostAddress ?: "unknown"

    val isClosed: Boolean
        get() = closed || socket.isClosed

    init {
        socket.tcpNoDelay = true
        socket.keepAlive = true
        input = BufferedInputStream(socket.getInputStream(), readBufferBytes)
        output = BufferedOutputStream(socket.getOutputStream(), writeBufferBytes)
    }

    fun readPacket(): MamerPacket? = PacketCodec.readPacket(input)

    fun writePacket(packet: MamerPacket) {
        if (closed) return
        synchronized(writeLock) {
            if (!closed) {
                PacketCodec.writePacket(output, packet)
            }
        }
    }

    inline fun <reified T> writeJson(
        type: PacketType,
        payload: T,
        flags: Int = PacketFlags.NONE,
        ptsUs: Long = 0L,
    ) {
        writePacket(
            MamerPacket(
                type = type,
                flags = flags,
                ptsUs = ptsUs,
                payload = PacketCodec.encodeJson(payload),
            ),
        )
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { socket.close() }
    }
}
