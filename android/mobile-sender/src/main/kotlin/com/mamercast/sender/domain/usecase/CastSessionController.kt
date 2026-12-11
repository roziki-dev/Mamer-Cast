package com.mamercast.sender.domain.usecase

import com.mamercast.protocol.VideoConfigPayload
import com.mamercast.sender.domain.model.CastState
import com.mamercast.sender.domain.port.CastTransport
import com.mamercast.sender.domain.port.CastTransportListener
import com.mamercast.sender.domain.port.VideoEncoderListener
import com.mamercast.sender.domain.port.VideoFrameEncoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Pure domain session controller coordinating transport, video encoder lifecycle,
 * and real-time Adaptive Bitrate (ABR) adjustments.
 */
class CastSessionController(
    private val scope: CoroutineScope,
    private val onSessionEnded: () -> Unit,
) {
    private var transport: CastTransport? = null
    private var encoder: VideoFrameEncoder? = null

    private var targetBitrateBps: Int = 4_000_000
    private var currentBitrateBps: Int = 4_000_000
    private var abrEnabled: Boolean = true
    private var lastAbrAdjustMs: Long = 0L
    private var calmTicks: Int = 0

    fun startSession(
        host: String,
        port: Int,
        targetName: String,
        sourceWidth: Int,
        sourceHeight: Int,
        initialBitrateBps: Int,
        adaptiveBitrate: Boolean,
        castTransport: CastTransport,
        videoEncoder: VideoFrameEncoder,
    ) {
        stopInternal()
        transport = castTransport
        encoder = videoEncoder
        targetBitrateBps = initialBitrateBps
        currentBitrateBps = initialBitrateBps
        abrEnabled = adaptiveBitrate
        lastAbrAdjustMs = 0L
        calmTicks = 0
        _state.value = CastState.Connecting(targetName)

        scope.launch(Dispatchers.IO) {
            try {
                castTransport.connect(
                    host = host,
                    port = port,
                    listener = object : CastTransportListener {
                        override fun onRttMeasured(rttMs: Long) {
                            _state.value = CastState.Streaming(targetName, rttMs)
                        }

                        override fun onNetworkPressure(queueRatio: Float, rttMs: Long?) {
                            if (!abrEnabled) return
                            adjustBitrateForPressure(queueRatio, rttMs)
                        }

                        override fun onKeyframeRequested() {
                            encoder?.requestKeyFrame()
                        }

                        override fun onDisconnected(reason: String) {
                            _state.value = CastState.Error(reason)
                            stop(resetToIdle = false)
                        }
                    },
                )

                videoEncoder.start(
                    sourceWidth = sourceWidth,
                    sourceHeight = sourceHeight,
                    listener = object : VideoEncoderListener {
                        override fun onVideoConfigChanged(config: VideoConfigPayload) {
                            castTransport.sendVideoConfig(config)
                        }

                        override fun onVideoFrameEncoded(data: ByteArray, ptsUs: Long, flags: Int) {
                            castTransport.sendVideoFrame(data, ptsUs, flags)
                        }

                        override fun onCaptureStopped() {
                            stop(resetToIdle = true)
                        }
                    },
                )
                _state.value = CastState.Streaming(targetName, null)
            } catch (e: Exception) {
                _state.value = CastState.Error("Failed to connect: ${e.message}")
                stop(resetToIdle = false)
            }
        }
    }

    private fun adjustBitrateForPressure(queueRatio: Float, rttMs: Long?) {
        val now = System.currentTimeMillis()
        if (now - lastAbrAdjustMs < ABR_COOLDOWN_MS) return

        val congested = queueRatio >= 0.35f || (rttMs != null && rttMs >= 130L)
        if (congested) {
            calmTicks = 0
            val next = (currentBitrateBps * 0.75f).toInt().coerceAtLeast(MIN_ABR_BITRATE_BPS)
            if (next < currentBitrateBps) {
                currentBitrateBps = next
                lastAbrAdjustMs = now
                encoder?.updateBitrate(currentBitrateBps)
            }
        } else if (queueRatio <= 0.10f && (rttMs == null || rttMs < 70L)) {
            calmTicks++
            if (calmTicks >= 6 && currentBitrateBps < targetBitrateBps) {
                calmTicks = 0
                val next = (currentBitrateBps * 1.15f).toInt().coerceAtMost(targetBitrateBps)
                if (next > currentBitrateBps) {
                    currentBitrateBps = next
                    lastAbrAdjustMs = now
                    encoder?.updateBitrate(currentBitrateBps)
                }
            }
        } else {
            calmTicks = 0
        }
    }

    fun stop(resetToIdle: Boolean = true) {
        stopInternal()
        if (resetToIdle) {
            _state.value = CastState.Idle
        }
        onSessionEnded()
    }

    private fun stopInternal() {
        encoder?.stop()
        encoder = null
        transport?.close(sendStop = true)
        transport = null
    }

    companion object {
        private const val MIN_ABR_BITRATE_BPS = 1_000_000 // 1 Mbps floor
        private const val ABR_COOLDOWN_MS = 1_200L

        private val _state = MutableStateFlow<CastState>(CastState.Idle)
        val state: StateFlow<CastState> = _state.asStateFlow()

        fun updateState(newState: CastState) {
            _state.value = newState
        }
    }
}
