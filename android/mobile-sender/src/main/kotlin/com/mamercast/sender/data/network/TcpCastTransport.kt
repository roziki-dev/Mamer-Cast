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
    private var monitorJob: Job? = null

    private val frameQueue = ArrayBlockingQueue<MamerPacket>(MAX_QUEUED_FRAMES)
    @Volatile
    private var closed = false
    @Volatile
    private var waitingForKeyframe = false
    @Volatile
    private var lastKeyframeRequestMs = 0L
    @Volatile
    private var lastRttMs: Long? = null

    override fun connect(host: String, port: Int, listener: CastTransportListener) {
        this.listener = listener
        closed = false
        waitingForKeyframe = false

        val socket = Socket()
        socket.sendBufferSize = 256 * 1024
        socket.receiveBufferSize = 64 * 1024
        socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        val ch = PacketChannel(socket, readBufferBytes = 32 * 1024, writeBufferBytes = 256 * 1024)
        channel = ch

        val hello = HelloPayload(
            platform = "android",
            deviceName = deviceName.ifBlank { Build.MODEL.orEmpty().ifBlank { "Android" } },
            capabilities = Capabilities(
                videoCodecs = listOf(ProtocolConstants.CODEC_H264, ProtocolConstants.CODEC_HEVC),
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
                                val rtt = (System.currentTimeMillis() - sentTs).coerceAtLeast(0L)
                                lastRttMs = rtt
                                listener.onRttMeasured(rtt)
                            }
                            ControlPayload.ACTION_REQUEST_KEYFRAME -> requestKeyframeThrottled()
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

        monitorJob = scope.launch(Dispatchers.IO) {
            while (isActive && !closed) {
                delay(500L)
                val ratio = frameQueue.size.toFloat() / MAX_QUEUED_FRAMES.toFloat()
                listener.onNetworkPressure(ratio, lastRttMs)
            }
        }
    }

    override fun sendVideoConfig(config: VideoConfigPayload) {
        if (closed) return
        waitingForKeyframe = false
        frameQueue.clear()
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

        val isKeyframe = PacketFlags.has(flags, PacketFlags.KEYFRAME)

        // After dropping stale frames, wait cleanly for the next IDR so the TV decoder never sees broken P-frames
        if (waitingForKeyframe) {
            if (!isKeyframe) return
            waitingForKeyframe = false
        }

        if (!frameQueue.offer(packet)) {
            if (dropStaleFrames) {
                // Keep queue fresh without stalling for 2s waiting on a MediaTek keyframe
                frameQueue.clear()
                if (isKeyframe) {
                    frameQueue.offer(packet)
                } else {
                    requestKeyframeThrottled()
                    frameQueue.offer(packet)
                }
            } else {
                frameQueue.poll()
                frameQueue.offer(packet)
            }
        }
    }

    private fun requestKeyframeThrottled() {
        val now = System.currentTimeMillis()
        if (now - lastKeyframeRequestMs >= KEYFRAME_REQUEST_COOLDOWN_MS) {
            lastKeyframeRequestMs = now
            listener?.onKeyframeRequested()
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
        monitorJob?.cancel()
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
        private const val MAX_QUEUED_FRAMES = 30
        private const val KEYFRAME_REQUEST_COOLDOWN_MS = 1_500L
    }
}
