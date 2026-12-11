package com.mamercast.sender.data.network

import android.os.Build
import android.util.Log
import com.mamercast.protocol.Capabilities
import com.mamercast.protocol.ControlPayload
import com.mamercast.protocol.HelloPayload
import com.mamercast.protocol.MamerPacket
import com.mamercast.protocol.PacketChannel
import com.mamercast.protocol.PacketCodec
import com.mamercast.protocol.PacketFlags
import com.mamercast.protocol.PacketType
import com.mamercast.protocol.ProtocolConstants
import com.mamercast.protocol.VideoConfigPayload
import com.mamercast.sender.domain.port.CastTransport
import com.mamercast.sender.domain.port.CastTransportListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

class TcpCastTransport(
    private val scope: CoroutineScope,
    private val deviceName: String = Build.MODEL.orEmpty().ifBlank { "Android" },
    private val dropStaleFrames: Boolean = true,
) : CastTransport {

    private var channel: PacketChannel? = null
    private var listener: CastTransportListener? = null
    private var writerJob: Job? = null
    private var readerJob: Job? = null
    private var pingJob: Job? = null

    private val frameQueue = ArrayBlockingQueue<MamerPacket>(MAX_QUEUED_FRAMES)
    @Volatile
    private var closed = false

    override fun connect(host: String, port: Int, listener: CastTransportListener) {
        this.listener = listener
        closed = false

        val socket = Socket()
        socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        val ch = PacketChannel(socket, readBufferBytes = 32 * 1024, writeBufferBytes = 128 * 1024)
        channel = ch

        val hello = HelloPayload(
            platform = "android",
            deviceName = deviceName.ifBlank { Build.MODEL.orEmpty().ifBlank { "Android" } },
            capabilities = Capabilities(
                videoCodecs = listOf(ProtocolConstants.CODEC_H264),
                audio = false,
            ),
        )
        ch.writeJson(PacketType.HELLO, hello)

        writerJob = scope.launch(Dispatchers.IO) {
            try {
                while (isActive && !closed) {
                    val packet = frameQueue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                    ch.writePacket(packet)
                }
            } catch (e: Exception) {
                handleDisconnect("Write error: ${e.message}")
            }
        }

        readerJob = scope.launch(Dispatchers.IO) {
            try {
                while (isActive && !closed) {
                    val packet = ch.readPacket() ?: break
                    if (packet.type == PacketType.CONTROL) {
                        val ctrl = PacketCodec.decodeJson<ControlPayload>(packet.payload)
                        when (ctrl.action) {
                            ControlPayload.ACTION_PONG -> {
                                val sentTs = ctrl.ts ?: continue
                                listener.onRttMeasured((System.currentTimeMillis() - sentTs).coerceAtLeast(0L))
                            }
                            ControlPayload.ACTION_REQUEST_KEYFRAME -> listener.onKeyframeRequested()
                            ControlPayload.ACTION_STOP -> {
                                handleDisconnect("Stopped by TV")
                                break
                            }
                        }
                    }
                }
                handleDisconnect("TV closed connection")
            } catch (e: Exception) {
                handleDisconnect("Read error: ${e.message}")
            }
        }

        pingJob = scope.launch(Dispatchers.IO) {
            while (isActive && !closed) {
                delay(ProtocolConstants.HEARTBEAT_INTERVAL_MS)
                runCatching { ch.writeJson(PacketType.CONTROL, ControlPayload.ping()) }
            }
        }
    }

    override fun sendVideoConfig(config: VideoConfigPayload) {
        if (closed) return
        runCatching { channel?.writeJson(PacketType.VIDEO_CONFIG, config) }
    }

    override fun sendVideoFrame(data: ByteArray, ptsUs: Long, flags: Int) {
        if (closed) return
        val packet = MamerPacket(
            type = PacketType.VIDEO_FRAME,
            flags = flags,
            ptsUs = ptsUs,
            payload = data,
        )

        if (PacketFlags.has(flags, PacketFlags.CODEC_CONFIG)) {
            runCatching { channel?.writePacket(packet) }
            return
        }

        if (!frameQueue.offer(packet)) {
            if (dropStaleFrames) {
                frameQueue.clear()
                if (PacketFlags.has(flags, PacketFlags.KEYFRAME)) {
                    frameQueue.offer(packet)
                } else {
                    listener?.onKeyframeRequested()
                }
            } else {
                frameQueue.poll()
                frameQueue.offer(packet)
            }
        }
    }

    override fun close(sendStop: Boolean) {
        if (closed) return
        closed = true
        if (sendStop) {
            runCatching { channel?.writeJson(PacketType.CONTROL, ControlPayload.stop("user_stopped")) }
        }
        writerJob?.cancel()
        readerJob?.cancel()
        pingJob?.cancel()
        frameQueue.clear()
        channel?.close()
        channel = null
    }

    private fun handleDisconnect(reason: String) {
        if (closed) return
        Log.w(TAG, reason)
        close(sendStop = false)
        listener?.onDisconnected(reason)
    }

    companion object {
        private const val TAG = "TcpCastTransport"
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val MAX_QUEUED_FRAMES = 3
    }
}
