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
 * Pure domain session controller coordinating transport and video encoder lifecycle.
 */
class CastSessionController(
    private val scope: CoroutineScope,
    private val onSessionEnded: () -> Unit,
) {
    private var transport: CastTransport? = null
    private var encoder: VideoFrameEncoder? = null

    fun startSession(
        host: String,
        port: Int,
        targetName: String,
        sourceWidth: Int,
        sourceHeight: Int,
        castTransport: CastTransport,
        videoEncoder: VideoFrameEncoder,
    ) {
        stopInternal()
        transport = castTransport
        encoder = videoEncoder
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
        private val _state = MutableStateFlow<CastState>(CastState.Idle)
        val state: StateFlow<CastState> = _state.asStateFlow()
    }
}
