package com.mamercast.sender.data.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Process
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Captures internal system/app/game playback audio on Android 10+ (API 29+)
 * using AudioPlaybackCaptureConfiguration attached to the active MediaProjection.
 * Emits 10ms (960-byte) 48kHz mono PCM16 frames for ultra-low-latency UDP delivery.
 */
class InternalAudioCapturer(
    private val mediaProjection: MediaProjection,
    private val onPcmFrame: (ByteArray) -> Unit,
) {
    private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null
    private val running = AtomicBoolean(false)

    @SuppressLint("MissingPermission")
    fun start() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            Log.w(TAG, "AudioPlaybackCapture requires Android 10+ (API 29)")
            return
        }
        if (!running.compareAndSet(false, true)) return

        try {
            val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE_HZ)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()

            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(FRAME_BYTES * 4)

            val record = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuf * 2)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord failed to initialize for internal audio")
                record.release()
                running.set(false)
                return
            }

            audioRecord = record
            record.startRecording()

            val thread = Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
                val chunk = ByteArray(FRAME_BYTES)
                while (running.get()) {
                    val read = record.read(chunk, 0, chunk.size)
                    if (read == chunk.size) {
                        onPcmFrame(chunk.copyOf())
                    } else if (read < 0) {
                        Log.w(TAG, "AudioRecord read error: $read")
                        break
                    }
                }
            }, "MamerCast-InternalAudio")
            thread.start()
            captureThread = thread
            Log.i(TAG, "Internal audio capture started (${SAMPLE_RATE_HZ}Hz mono PCM16)")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start internal audio capture: ${e.message}", e)
            stop()
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        captureThread?.interrupt()
        captureThread?.let { runCatching { it.join(150L) } }
        captureThread = null
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
    }

    companion object {
        private const val TAG = "InternalAudioCapturer"
        const val SAMPLE_RATE_HZ = 48_000
        const val FRAME_BYTES = 960 // 10ms @ 48kHz mono 16-bit (fits in 1 UDP packet)
        const val AUDIO_DATA_CHANNEL_LABEL = "mamercast-audio"
    }
}
