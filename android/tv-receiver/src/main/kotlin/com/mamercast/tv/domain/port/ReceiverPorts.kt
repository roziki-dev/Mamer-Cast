package com.mamercast.tv.domain.port

import android.view.Surface
import com.mamercast.protocol.AudioConfigPayload
import com.mamercast.protocol.ControlPayload
import com.mamercast.protocol.VideoConfigPayload

interface VideoSurfaceDecoder {
    fun configure(config: VideoConfigPayload, surface: Surface)
    fun decodeFrame(data: ByteArray, ptsUs: Long, flags: Int)
    fun release()
}

/** Port reserved for Phase 3 audio playback + PTS sync. */
interface AudioOutputSink {
    fun configure(config: AudioConfigPayload)
    fun writeAudioFrame(data: ByteArray, ptsUs: Long, flags: Int)
    fun release()
}

interface ServiceAdvertiser {
    fun start(serviceName: String, port: Int, width: Int, height: Int)
    fun stop()
}

interface CastServerListener {
    fun onServerStarted(port: Int)
    fun onClientConnected(senderName: String, platform: String)
    fun onVideoConfig(config: VideoConfigPayload)
    fun onVideoFrame(data: ByteArray, ptsUs: Long, flags: Int)
    fun onAudioConfig(config: AudioConfigPayload)
    fun onAudioFrame(data: ByteArray, ptsUs: Long, flags: Int)
    fun onControlMessage(control: ControlPayload)
    fun onFpsMeasured(fps: Int)
    fun onClientDisconnected(reason: String)
}

interface CastServerSource {
    fun start(listener: CastServerListener)
    fun sendControl(control: ControlPayload)
    fun requestKeyframe()
    fun stop()
}
