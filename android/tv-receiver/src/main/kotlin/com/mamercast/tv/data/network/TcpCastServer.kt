package com.mamercast.tv.data.network

import android.util.Log
import com.mamercast.protocol.AudioConfigPayload
import com.mamercast.protocol.Capabilities
import com.mamercast.protocol.ControlPayload
import com.mamercast.protocol.HelloPayload
import com.mamercast.protocol.PacketChannel
import com.mamercast.protocol.PacketCodec
import com.mamercast.protocol.PacketType
import com.mamercast.protocol.ProtocolConstants
import com.mamercast.protocol.VideoConfigPayload
import com.mamercast.tv.domain.port.CastServerListener
import com.mamercast.tv.domain.port.CastServerSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.InetSocketAddress
import java.net.ServerSocket

class TcpCastServer(
    private val scope: CoroutineScope,
    private val deviceName: String,
) : CastServerSource {

    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    @Volatile
    private var activeChannel: PacketChannel? = null

    override fun start(listener: CastServerListener) {
        stop()
        acceptJob = scope.launch(Dispatchers.IO) {
            val server = try {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(ProtocolConstants.DEFAULT_PORT))
                }
            } catch (_: Exception) {
                ServerSocket(0)
            }
            serverSocket = server
            listener.onServerStarted(server.localPort)
            Log.i(TAG, "Listening on port ${server.localPort}")

            while (isActive && !server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                runCatching { socket.receiveBufferSize = 512 * 1024 }
                handleClient(PacketChannel(socket, readBufferBytes = 512 * 1024, writeBufferBytes = 64 * 1024), listener)
            }
        }
    }

    private fun handleClient(channel: PacketChannel, listener: CastServerListener) {
        activeChannel?.close()
        activeChannel = channel

        var senderName = channel.remoteHost
        var frameCount = 0
        var fpsWindowStart = System.currentTimeMillis()

        try {
            while (!channel.isClosed) {
                val packet = channel.readPacket() ?: break
                when (packet.type) {
                    PacketType.HELLO -> {
                        val hello = PacketCodec.decodeJson<HelloPayload>(packet.payload)
                        senderName = hello.deviceName
                        listener.onClientConnected(hello.deviceName, hello.platform)

                        val reply = HelloPayload(
                            platform = "android-tv",
                            deviceName = deviceName,
                            capabilities = Capabilities(
                                videoCodecs = listOf(ProtocolConstants.CODEC_H264, ProtocolConstants.CODEC_HEVC),
                                audio = true,
                            ),
                        )
                        channel.writeJson(PacketType.HELLO, reply)
                    }

                    PacketType.VIDEO_CONFIG -> {
                        listener.onVideoConfig(PacketCodec.decodeJson<VideoConfigPayload>(packet.payload))
                    }

                    PacketType.VIDEO_FRAME -> {
                        listener.onVideoFrame(packet.payload, packet.ptsUs, packet.flags)
                        frameCount++
                        val now = System.currentTimeMillis()
                        if (now - fpsWindowStart >= 1_000L) {
                            listener.onFpsMeasured(frameCount)
                            frameCount = 0
                            fpsWindowStart = now
                        }
                    }

                    PacketType.AUDIO_CONFIG -> {
                        listener.onAudioConfig(PacketCodec.decodeJson<AudioConfigPayload>(packet.payload))
                    }

                    PacketType.AUDIO_FRAME -> {
                        listener.onAudioFrame(packet.payload, packet.ptsUs, packet.flags)
                    }

                    PacketType.CONTROL -> {
                        val ctrl = PacketCodec.decodeJson<ControlPayload>(packet.payload)
                        when (ctrl.action) {
                            ControlPayload.ACTION_PING -> {
                                channel.writeJson(
                                    PacketType.CONTROL,
                                    ControlPayload.pong(ctrl.ts ?: System.currentTimeMillis()),
                                )
                            }
                            ControlPayload.ACTION_STOP -> break
                            else -> listener.onControlMessage(ctrl)
                        }
                    }
                }
            }
            listener.onClientDisconnected("Disconnected ($senderName)")
        } catch (e: Exception) {
            Log.w(TAG, "Client session ended: ${e.message}")
            listener.onClientDisconnected("Connection closed")
        } finally {
            channel.close()
            if (activeChannel === channel) activeChannel = null
        }
    }

    override fun sendControl(control: ControlPayload) {
        val channel = activeChannel ?: return
        scope.launch(Dispatchers.IO) {
            runCatching {
                channel.writeJson(PacketType.CONTROL, control)
            }
        }
    }

    override fun requestKeyframe() {
        sendControl(ControlPayload.requestKeyframe())
    }

    override fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        activeChannel?.close()
        activeChannel = null
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    companion object {
        private const val TAG = "TcpCastServer"
    }
}
