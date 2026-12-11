package com.mamercast.tv.data.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.util.Log

/**
 * Low-latency streaming PCM16 audio player on Android TV for internal audio received
 * over the WebRTC DataChannel.
 */
class TvAudioPlayer {
    private var audioTrack: AudioTrack? = null
    private val lock = Any()

    fun start() {
        synchronized(lock) {
            if (audioTrack != null) return
            try {
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(3_840)

                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()

                val format = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE_HZ)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()

                val builder = AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                }

                val track = builder.build()
                track.play()
                audioTrack = track
                Log.i(TAG, "TvAudioPlayer started (${SAMPLE_RATE_HZ}Hz mono PCM16)")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start TvAudioPlayer: ${e.message}", e)
                releaseInternal()
            }
        }
    }

    fun writePcm(pcmBytes: ByteArray) {
        val track = audioTrack ?: return
        runCatching {
            track.write(pcmBytes, 0, pcmBytes.size, AudioTrack.WRITE_NON_BLOCKING)
        }
    }

    fun release() {
        synchronized(lock) {
            releaseInternal()
        }
    }

    private fun releaseInternal() {
        val track = audioTrack ?: return
        audioTrack = null
        runCatching { track.stop() }
        runCatching { track.release() }
    }

    companion object {
        private const val TAG = "TvAudioPlayer"
        private const val SAMPLE_RATE_HZ = 48_000
    }
}
