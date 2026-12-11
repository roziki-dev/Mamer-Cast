package com.mamercast.sender.domain.port

import com.mamercast.protocol.VideoConfigPayload
import com.mamercast.sender.domain.model.DiscoveredTv
import kotlinx.coroutines.flow.StateFlow

interface TvDiscoverySource {
    val devices: StateFlow<List<DiscoveredTv>>
    fun start()
    fun stop()
}

interface CastTransportListener {
    fun onRttMeasured(rttMs: Long)
    fun onNetworkPressure(queueRatio: Float, rttMs: Long?)
    fun onKeyframeRequested()
    fun onDisconnected(reason: String)
}

interface CastTransport {
    fun connect(host: String, port: Int, listener: CastTransportListener)
    fun sendVideoConfig(config: VideoConfigPayload)
    fun sendVideoFrame(data: ByteArray, ptsUs: Long, flags: Int)
    fun close(sendStop: Boolean = true)
}

interface VideoEncoderListener {
    fun onVideoConfigChanged(config: VideoConfigPayload)
    fun onVideoFrameEncoded(data: ByteArray, ptsUs: Long, flags: Int)
    fun onCaptureStopped()
}

interface VideoFrameEncoder {
    fun start(sourceWidth: Int, sourceHeight: Int, listener: VideoEncoderListener)
    fun updateBitrate(bitrateBps: Int)
    fun requestKeyFrame()
    fun stop()
}
