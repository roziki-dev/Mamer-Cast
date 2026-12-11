package com.mamercast.tv.domain.usecase

import android.view.Surface
import com.mamercast.protocol.AudioConfigPayload
import com.mamercast.protocol.CastQrPayload
import com.mamercast.protocol.ControlPayload
import com.mamercast.protocol.VideoConfigPayload
import com.mamercast.tv.domain.model.ReceiverState
import com.mamercast.tv.domain.port.AudioOutputSink
import com.mamercast.tv.domain.port.CastServerListener
import com.mamercast.tv.domain.port.CastServerSource
import com.mamercast.tv.domain.port.ServiceAdvertiser
import com.mamercast.tv.domain.port.VideoSurfaceDecoder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordinates the TV receiver lifecycle: server, mDNS advertiser, video decoder,
 * and future Phase 3 audio sink behind clean domain ports.
 */
class ReceiverSessionCoordinator(
    private val deviceName: String,
    private val displayWidth: Int,
    private val displayHeight: Int,
    private val localIpProvider: () -> String,
    private val server: CastServerSource,
    private val advertiser: ServiceAdvertiser,
    private val videoDecoder: VideoSurfaceDecoder,
    private val audioSink: AudioOutputSink? = null,
    private val onIncomingCast: (() -> Unit)? = null,
) : CastServerListener {

    private val _state = MutableStateFlow<ReceiverState>(
        ReceiverState.Standby(
            deviceName = deviceName,
            address = "Starting server...",
            statusMessage = "Initializing MamerCast TV...",
        ),
    )
    val state: StateFlow<ReceiverState> = _state.asStateFlow()

    @Volatile
    private var currentSurface: Surface? = null
    @Volatile
    private var pendingVideoConfig: VideoConfigPayload? = null

    private var boundPort: Int = 0
    private var activeSenderLabel: String = ""
    private var activeVideoWidth: Int = 0
    private var activeVideoHeight: Int = 0

    fun start() {
        server.start(this)
    }

    fun attachSurface(surface: Surface) {
        currentSurface = surface
        pendingVideoConfig?.let { config ->
            videoDecoder.configure(config, surface)
            server.requestKeyframe()
        }
    }

    fun detachSurface() {
        currentSurface = null
        videoDecoder.release()
    }

    fun stop() {
        advertiser.stop()
        server.stop()
        videoDecoder.release()
        audioSink?.release()
    }

    override fun onServerStarted(port: Int) {
        boundPort = port
        val ip = localIpProvider()
        advertiser.start(deviceName, port, displayWidth, displayHeight)
        _state.value = ReceiverState.Standby(
            deviceName = deviceName,
            address = "$ip:$port",
            statusMessage = "Scan QR or select this TV from MamerCast on the same Wi-Fi",
            qrPayload = CastQrPayload.encode(host = ip, port = port, name = deviceName),
        )
    }

    override fun onClientConnected(senderName: String, platform: String) {
        activeSenderLabel = "$senderName ($platform)"
        _state.value = ReceiverState.Streaming(
            senderLabel = activeSenderLabel,
            videoWidth = activeVideoWidth,
            videoHeight = activeVideoHeight,
            fps = 0,
        )
        onIncomingCast?.invoke()
    }

    override fun onVideoConfig(config: VideoConfigPayload) {
        pendingVideoConfig = config
        activeVideoWidth = config.width
        activeVideoHeight = config.height

        currentSurface?.let { surface ->
            videoDecoder.configure(config, surface)
        }

        _state.value = ReceiverState.Streaming(
            senderLabel = activeSenderLabel,
            videoWidth = config.width,
            videoHeight = config.height,
            fps = 0,
        )
    }

    override fun onVideoFrame(data: ByteArray, ptsUs: Long, flags: Int) {
        videoDecoder.decodeFrame(data, ptsUs, flags)
    }

    override fun onAudioConfig(config: AudioConfigPayload) {
        audioSink?.configure(config)
    }

    override fun onAudioFrame(data: ByteArray, ptsUs: Long, flags: Int) {
        audioSink?.writeAudioFrame(data, ptsUs, flags)
    }

    override fun onControlMessage(control: ControlPayload) = Unit

    override fun onFpsMeasured(fps: Int) {
        val current = _state.value
        if (current is ReceiverState.Streaming) {
            _state.value = current.copy(fps = fps)
        }
    }

    override fun onClientDisconnected(reason: String) {
        pendingVideoConfig = null
        activeVideoWidth = 0
        activeVideoHeight = 0
        videoDecoder.release()
        audioSink?.release()
        val ip = localIpProvider()
        _state.value = ReceiverState.Standby(
            deviceName = deviceName,
            address = "$ip:$boundPort",
            statusMessage = "$reason — Ready for next cast",
            qrPayload = CastQrPayload.encode(host = ip, port = boundPort, name = deviceName),
        )
    }
}
