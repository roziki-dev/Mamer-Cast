package com.mamercast.sender.data.webrtc

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjection
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.mamercast.protocol.Capabilities
import com.mamercast.protocol.ControlPayload
import com.mamercast.protocol.HelloPayload
import com.mamercast.protocol.PacketChannel
import com.mamercast.protocol.PacketCodec
import com.mamercast.protocol.PacketType
import com.mamercast.protocol.ProtocolConstants
import com.mamercast.sender.data.audio.InternalAudioCapturer
import com.mamercast.sender.domain.model.CastSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpParameters
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList

/**
 * WebRTC LAN Sender Engine for Mamer Cast (Android Phone).
 * Uses TCP PacketChannel purely for local SDP/ICE signaling & RTT heartbeat,
 * while Video + Audio flow over low-latency UDP with WebRTC GCC + adaptive jitter buffer.
 */
class WebRtcSenderEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: CastSettings,
    private val onConnected: () -> Unit,
    private val onRttMs: (Long) -> Unit,
    private val onDisconnected: (String) -> Unit,
) {
    private val appContext = context.applicationContext
    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var videoCapturer: ProjectionVideoCapturer? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var audioDataChannel: DataChannel? = null
    private var internalAudioCapturer: InternalAudioCapturer? = null

    private var signalingChannel: PacketChannel? = null
    private var readerJob: Job? = null
    private var pingJob: Job? = null
    private val pendingRemoteIce = CopyOnWriteArrayList<IceCandidate>()

    @Volatile
    private var remoteAnswerSet = false
    @Volatile
    private var closed = false

    fun start(
        host: String,
        port: Int,
        mediaProjection: MediaProjection,
        sourceWidth: Int,
        sourceHeight: Int,
        densityDpi: Int,
        onProjectionStopped: () -> Unit,
    ) {
        closed = false
        remoteAnswerSet = false
        pendingRemoteIce.clear()

        // 1. Connect local TCP signaling channel
        val socket = Socket()
        socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        val channel = PacketChannel(socket, readBufferBytes = 64 * 1024, writeBufferBytes = 64 * 1024)
        signalingChannel = channel

        val deviceName = settings.deviceName.ifBlank { Build.MODEL.orEmpty().ifBlank { "Android" } }
        val hasAudioPermission = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        val enableAudio = settings.isAudioEnabled && hasAudioPermission

        channel.writeJson(
            PacketType.HELLO,
            HelloPayload(
                platform = "android",
                deviceName = deviceName,
                capabilities = Capabilities(
                    videoCodecs = listOf(ProtocolConstants.CODEC_H264, ProtocolConstants.CODEC_HEVC),
                    audio = enableAudio,
                ),
            ),
        )

        // 2. Initialize WebRTC PeerConnectionFactory
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(appContext)
                .setEnableInternalTracer(false)
                .createInitializationOptions(),
        )

        val egl = EglBase.create()
        eglBase = egl

        val encoderFactory = DefaultVideoEncoderFactory(egl.eglBaseContext, true, true)
        val decoderFactory = DefaultVideoDecoderFactory(egl.eglBaseContext)
        val pcf = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()
        factory = pcf

        // 3. Create PeerConnection (pure LAN host candidates, no STUN/TURN needed)
        val rtcConfig = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
        }

        val pc = pcf.createPeerConnection(
            rtcConfig,
            object : PeerConnection.Observer {
                override fun onIceCandidate(candidate: IceCandidate) {
                    if (closed) return
                    scope.launch(Dispatchers.IO) {
                        runCatching {
                            channel.writeJson(
                                PacketType.CONTROL,
                                ControlPayload.webrtcIce(
                                    sdpMid = candidate.sdpMid,
                                    sdpMLineIndex = candidate.sdpMLineIndex,
                                    candidate = candidate.sdp,
                                ),
                            )
                        }
                    }
                }

                override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                    Log.i(TAG, "Sender ICE state: $state")
                    when (state) {
                        PeerConnection.IceConnectionState.CONNECTED,
                        PeerConnection.IceConnectionState.COMPLETED -> onConnected()
                        PeerConnection.IceConnectionState.FAILED,
                        PeerConnection.IceConnectionState.DISCONNECTED -> {
                            handleDisconnect("WebRTC ICE $state")
                        }
                        else -> Unit
                    }
                }

                override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
                override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
                override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
                override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
                override fun onAddStream(stream: MediaStream) = Unit
                override fun onRemoveStream(stream: MediaStream) = Unit
                override fun onDataChannel(dc: DataChannel) = Unit
                override fun onRenegotiationNeeded() = Unit
                override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) = Unit
            },
        ) ?: throw IllegalStateException("Failed to create WebRTC PeerConnection")
        peerConnection = pc

        // 4. Attach Screen Video Track
        val helper = SurfaceTextureHelper.create("MamerCast-Capture", egl.eglBaseContext)
        surfaceTextureHelper = helper
        val vSource = pcf.createVideoSource(true)
        videoSource = vSource

        val capturer = ProjectionVideoCapturer(
            context = appContext,
            mediaProjection = mediaProjection,
            settings = settings,
            densityDpi = densityDpi,
            onProjectionStopped = onProjectionStopped,
        )
        videoCapturer = capturer
        capturer.initialize(helper, appContext, vSource.capturerObserver)
        capturer.startCapture(sourceWidth, sourceHeight, settings.fps)

        val vTrack = pcf.createVideoTrack("mamercast-video", vSource).apply { setEnabled(true) }
        videoTrack = vTrack
        val videoSender = pc.addTrack(vTrack, listOf("mamercast-stream"))

        // Configure WebRTC bitrate & MAINTAIN_FRAMERATE for YouTube-like smoothness on 2.4GHz Wi-Fi
        videoSender?.let { sender ->
            val params = sender.parameters
            params.degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
            params.encodings.forEach { enc ->
                enc.maxBitrateBps = settings.bitrateBps
                enc.minBitrateBps = 800_000
                enc.maxFramerate = settings.fps
            }
            sender.parameters = params
        }

        // 5. Attach Optional Internal App Audio over Low-Latency Unreliable UDP DataChannel (no mic noise)
        if (enableAudio && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val dcInit = DataChannel.Init().apply {
                ordered = false
                maxRetransmits = 0
            }
            val dc = pc.createDataChannel(InternalAudioCapturer.AUDIO_DATA_CHANNEL_LABEL, dcInit)
            audioDataChannel = dc

            val capturerAudio = InternalAudioCapturer(mediaProjection) { pcmBytes ->
                if (!closed && dc.state() == DataChannel.State.OPEN && dc.bufferedAmount() < 32_768L) {
                    dc.send(DataChannel.Buffer(ByteBuffer.wrap(pcmBytes), true))
                }
            }
            internalAudioCapturer = capturerAudio
            dc.registerObserver(
                object : DataChannel.Observer {
                    override fun onBufferedAmountChange(previousAmount: Long) = Unit
                    override fun onMessage(buffer: DataChannel.Buffer) = Unit
                    override fun onStateChange() {
                        if (dc.state() == DataChannel.State.OPEN && !closed) {
                            capturerAudio.start()
                        } else if (dc.state() == DataChannel.State.CLOSED) {
                            capturerAudio.stop()
                        }
                    }
                },
            )
        }

        // 6. Start Signaling Reader & Heartbeat Ping
        readerJob = scope.launch(Dispatchers.IO) {
            try {
                while (isActive && !closed) {
                    val packet = channel.readPacket() ?: break
                    if (packet.type == PacketType.CONTROL) {
                        val ctrl = PacketCodec.decodeJson<ControlPayload>(packet.payload)
                        when (ctrl.action) {
                            ControlPayload.ACTION_PONG -> {
                                val ts = ctrl.ts ?: continue
                                onRttMs((System.currentTimeMillis() - ts).coerceAtLeast(0L))
                            }
                            ControlPayload.ACTION_WEBRTC_ANSWER -> {
                                val sdp = ctrl.sdp ?: continue
                                pc.setRemoteDescription(
                                    SimpleSdpObserver("setRemoteAnswer") {
                                        remoteAnswerSet = true
                                        pendingRemoteIce.forEach { pc.addIceCandidate(it) }
                                        pendingRemoteIce.clear()
                                    },
                                    SessionDescription(SessionDescription.Type.ANSWER, sdp),
                                )
                            }
                            ControlPayload.ACTION_WEBRTC_ICE -> {
                                val mid = ctrl.sdpMid ?: continue
                                val idx = ctrl.sdpMLineIndex ?: continue
                                val cand = ctrl.candidate ?: continue
                                val ice = IceCandidate(mid, idx, cand)
                                if (remoteAnswerSet) {
                                    pc.addIceCandidate(ice)
                                } else {
                                    pendingRemoteIce.add(ice)
                                }
                            }
                            ControlPayload.ACTION_STOP -> {
                                handleDisconnect("Stopped by TV")
                                break
                            }
                        }
                    }
                }
                handleDisconnect("TV closed connection")
            } catch (e: Exception) {
                handleDisconnect("Signaling error: ${e.message}")
            }
        }

        pingJob = scope.launch(Dispatchers.IO) {
            while (isActive && !closed) {
                delay(ProtocolConstants.HEARTBEAT_INTERVAL_MS)
                runCatching { channel.writeJson(PacketType.CONTROL, ControlPayload.ping()) }
            }
        }

        // 7. Create & Send SDP Offer
        val offerConstraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"))
        }
        pc.createOffer(
            object : SdpObserver {
                override fun onCreateSuccess(offer: SessionDescription) {
                    val h264Sdp = preferCodec(offer.description, "H264")
                    val preferredOffer = SessionDescription(offer.type, h264Sdp)
                    pc.setLocalDescription(
                        SimpleSdpObserver("setLocalOffer") {
                            scope.launch(Dispatchers.IO) {
                                runCatching {
                                    channel.writeJson(
                                        PacketType.CONTROL,
                                        ControlPayload.webrtcOffer(preferredOffer.description),
                                    )
                                }
                            }
                        },
                        preferredOffer,
                    )
                }

                override fun onCreateFailure(error: String?) {
                    handleDisconnect("Failed to create WebRTC offer: $error")
                }

                override fun onSetSuccess() = Unit
                override fun onSetFailure(error: String?) = Unit
            },
            offerConstraints,
        )
    }

    fun close(sendStop: Boolean = true) {
        if (closed) return
        closed = true
        if (sendStop) {
            runCatching {
                signalingChannel?.writeJson(PacketType.CONTROL, ControlPayload.stop("user_stopped"))
            }
        }
        readerJob?.cancel()
        pingJob?.cancel()
        runCatching { signalingChannel?.close() }
        signalingChannel = null

        runCatching { internalAudioCapturer?.stop() }
        internalAudioCapturer = null
        runCatching { audioDataChannel?.close() }
        runCatching { audioDataChannel?.dispose() }
        audioDataChannel = null
        runCatching { videoCapturer?.dispose() }
        videoCapturer = null
        runCatching { videoTrack?.dispose() }
        videoTrack = null
        runCatching { videoSource?.dispose() }
        videoSource = null
        runCatching { surfaceTextureHelper?.dispose() }
        surfaceTextureHelper = null
        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        peerConnection = null
        runCatching { factory?.dispose() }
        factory = null
        runCatching { eglBase?.release() }
        eglBase = null
    }

    private fun handleDisconnect(reason: String) {
        if (closed) return
        Log.w(TAG, reason)
        close(sendStop = false)
        onDisconnected(reason)
    }

    private class SimpleSdpObserver(
        private val label: String,
        private val onSuccess: () -> Unit,
    ) : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) = Unit
        override fun onSetSuccess() = onSuccess()
        override fun onCreateFailure(error: String?) {
            Log.e(TAG, "$label createFailure: $error")
        }

        override fun onSetFailure(error: String?) {
            Log.e(TAG, "$label setFailure: $error")
        }
    }

    companion object {
        private const val TAG = "WebRtcSenderEngine"
        private const val CONNECT_TIMEOUT_MS = 5_000

        /**
         * Moves all payload types matching [codecName] (e.g. "H264") to the front of m=video
         * so WebRTC uses hardware H.264 instead of software/buggy VP8.
         */
        fun preferCodec(sdp: String, codecName: String): String {
            val lines = sdp.split("\r\n").toMutableList()
            val mVideoIdx = lines.indexOfFirst { it.startsWith("m=video ") }
            if (mVideoIdx < 0) return sdp

            val regex = Regex("^a=rtpmap:(\\d+)\\s+$codecName/\\d+", RegexOption.IGNORE_CASE)
            val preferredPayloads = lines.mapNotNull { line ->
                regex.find(line)?.groupValues?.getOrNull(1)
            }
            if (preferredPayloads.isEmpty()) return sdp

            val parts = lines[mVideoIdx].split(" ")
            if (parts.size <= 3) return sdp
            val header = parts.take(3)
            val payloads = parts.drop(3)
            val reordered = preferredPayloads.filter { it in payloads } + payloads.filterNot { it in preferredPayloads }
            lines[mVideoIdx] = (header + reordered).joinToString(" ")
            return lines.joinToString("\r\n")
        }
    }
}
