package com.mamercast.tv.data.webrtc

import android.content.Context
import android.util.Log
import com.mamercast.tv.data.audio.TvAudioPlayer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RendererCommon
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.concurrent.CopyOnWriteArrayList

/**
 * WebRTC LAN Receiver Engine for Mamer Cast Hub (Android TV).
 * Decodes hardware-accelerated Video + Opus Audio with built-in adaptive jitter buffer
 * and A/V synchronization over local UDP (no internet/STUN/TURN required).
 */
class WebRtcReceiverEngine(
    context: Context,
    private val onStatsUpdate: (width: Int, height: Int, fps: Int) -> Unit,
) {
    private val appContext = context.applicationContext
    val eglBase: EglBase = EglBase.create()
    private val factory: PeerConnectionFactory
    private val audioDeviceModule: JavaAudioDeviceModule

    private var peerConnection: PeerConnection? = null
    private var remoteVideoTrack: VideoTrack? = null
    private var audioDataChannel: DataChannel? = null
    private val tvAudioPlayer = TvAudioPlayer()
    private val pendingIce = CopyOnWriteArrayList<IceCandidate>()

    @Volatile
    private var attachedRenderer: SurfaceViewRenderer? = null
    @Volatile
    private var remoteDescriptionSet = false

    private var frameCount = 0
    private var fpsWindowStart = System.currentTimeMillis()
    private var lastWidth = 0
    private var lastHeight = 0

    private val videoSink = VideoSink { frame: VideoFrame ->
        attachedRenderer?.onFrame(frame)
        val w = frame.rotatedWidth
        val h = frame.rotatedHeight
        frameCount++
        val now = System.currentTimeMillis()
        if (now - fpsWindowStart >= 1_000L || w != lastWidth || h != lastHeight) {
            val elapsed = (now - fpsWindowStart).coerceAtLeast(1L)
            val fps = if (now - fpsWindowStart >= 1_000L) {
                val measured = ((frameCount * 1_000L) / elapsed).toInt()
                frameCount = 0
                fpsWindowStart = now
                measured
            } else {
                0
            }
            lastWidth = w
            lastHeight = h
            onStatsUpdate(w, h, fps)
        }
    }

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(appContext)
                .setEnableInternalTracer(false)
                .createInitializationOptions(),
        )

        audioDeviceModule = JavaAudioDeviceModule.builder(appContext)
            .setUseHardwareAcousticEchoCanceler(false)
            .setUseHardwareNoiseSuppressor(false)
            .createAudioDeviceModule()

        val encoderFactory = DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true)
        val decoderFactory = DefaultVideoDecoderFactory(eglBase.eglBaseContext)

        factory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(audioDeviceModule)
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()
    }

    fun initRenderer(renderer: SurfaceViewRenderer) {
        renderer.init(eglBase.eglBaseContext, null)
        renderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
        renderer.setEnableHardwareScaler(false)
        renderer.setMirror(false)
    }

    fun attachRenderer(renderer: SurfaceViewRenderer) {
        attachedRenderer = renderer
    }

    fun detachRenderer(renderer: SurfaceViewRenderer) {
        if (attachedRenderer === renderer) {
            attachedRenderer = null
        }
    }

    fun handleOffer(
        sdp: String,
        onAnswerCreated: (String) -> Unit,
        onIceCandidateGenerated: (sdpMid: String, sdpMLineIndex: Int, candidate: String) -> Unit,
    ) {
        closeSession()

        val rtcConfig = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
        }

        val pc = factory.createPeerConnection(
            rtcConfig,
            object : PeerConnection.Observer {
                override fun onIceCandidate(candidate: IceCandidate) {
                    onIceCandidateGenerated(candidate.sdpMid, candidate.sdpMLineIndex, candidate.sdp)
                }

                override fun onTrack(transceiver: RtpTransceiver) {
                    val track = transceiver.receiver.track()
                    Log.i(TAG, "WebRTC track received: kind=${track?.kind()} id=${track?.id()}")
                    if (track is VideoTrack) {
                        remoteVideoTrack?.removeSink(videoSink)
                        remoteVideoTrack = track
                        track.setEnabled(true)
                        track.addSink(videoSink)
                    }
                }

                override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                    Log.i(TAG, "ICE connection state: $state")
                }

                override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
                override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
                override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
                override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
                override fun onAddStream(stream: MediaStream) = Unit
                override fun onRemoveStream(stream: MediaStream) = Unit
                override fun onDataChannel(dc: DataChannel) {
                    if (dc.label() != AUDIO_DATA_CHANNEL_LABEL) return
                    Log.i(TAG, "Internal audio DataChannel received on TV")
                    audioDataChannel = dc
                    tvAudioPlayer.start()
                    dc.registerObserver(
                        object : DataChannel.Observer {
                            override fun onBufferedAmountChange(previousAmount: Long) = Unit
                            override fun onStateChange() {
                                if (dc.state() == DataChannel.State.CLOSED) {
                                    tvAudioPlayer.release()
                                }
                            }

                            override fun onMessage(buffer: DataChannel.Buffer) {
                                val data = buffer.data
                                val bytes = ByteArray(data.remaining())
                                data.get(bytes)
                                tvAudioPlayer.writePcm(bytes)
                            }
                        },
                    )
                }
                override fun onRenegotiationNeeded() = Unit
                override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) = Unit
            },
        ) ?: run {
            Log.e(TAG, "Failed to create PeerConnection on TV")
            return
        }

        peerConnection = pc
        val offerDesc = SessionDescription(SessionDescription.Type.OFFER, sdp)
        pc.setRemoteDescription(
            SimpleSdpObserver("setRemoteOffer") {
                remoteDescriptionSet = true
                pendingIce.forEach { pc.addIceCandidate(it) }
                pendingIce.clear()

                pc.createAnswer(
                    object : SdpObserver {
                        override fun onCreateSuccess(answer: SessionDescription) {
                            pc.setLocalDescription(
                                SimpleSdpObserver("setLocalAnswer") {
                                    onAnswerCreated(answer.description)
                                },
                                answer,
                            )
                        }

                        override fun onCreateFailure(error: String?) {
                            Log.e(TAG, "createAnswer failed: $error")
                        }

                        override fun onSetSuccess() = Unit
                        override fun onSetFailure(error: String?) = Unit
                    },
                    MediaConstraints(),
                )
            },
            offerDesc,
        )
    }

    fun addRemoteIceCandidate(sdpMid: String, sdpMLineIndex: Int, candidate: String) {
        val ice = IceCandidate(sdpMid, sdpMLineIndex, candidate)
        val pc = peerConnection
        if (pc != null && remoteDescriptionSet) {
            pc.addIceCandidate(ice)
        } else {
            pendingIce.add(ice)
        }
    }

    fun closeSession() {
        remoteDescriptionSet = false
        pendingIce.clear()
        tvAudioPlayer.release()
        runCatching { audioDataChannel?.close() }
        runCatching { audioDataChannel?.dispose() }
        audioDataChannel = null
        remoteVideoTrack?.removeSink(videoSink)
        remoteVideoTrack = null
        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        peerConnection = null
        frameCount = 0
        lastWidth = 0
        lastHeight = 0
    }

    fun release() {
        closeSession()
        runCatching { factory.dispose() }
        runCatching { audioDeviceModule.release() }
        runCatching { eglBase.release() }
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
        private const val TAG = "WebRtcReceiverEngine"
        private const val AUDIO_DATA_CHANNEL_LABEL = "mamercast-audio"
    }
}
