package com.mamercast.tv.data.codec

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import android.view.Surface
import com.mamercast.protocol.PacketFlags
import com.mamercast.protocol.ProtocolConstants
import com.mamercast.protocol.VideoConfigPayload
import com.mamercast.tv.domain.port.VideoSurfaceDecoder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware MediaCodec surface decoder with a dedicated output render thread
 * decoupled from TCP packet reading for smooth, stutter-free playback.
 */
class MediaCodecVideoDecoder : VideoSurfaceDecoder {
    @Volatile
    private var codec: MediaCodec? = null
    private val running = AtomicBoolean(false)
    private var renderThread: Thread? = null
    private val lifecycleLock = Any()

    override fun configure(config: VideoConfigPayload, surface: Surface) {
        synchronized(lifecycleLock) {
            releaseInternal()

            val mime = when (config.codec.lowercase()) {
                ProtocolConstants.CODEC_HEVC -> ProtocolConstants.MIME_HEVC
                else -> ProtocolConstants.MIME_H264
            }

            val format = MediaFormat.createVideoFormat(mime, config.width, config.height).apply {
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                setInteger(MediaFormat.KEY_OPERATING_RATE, config.fps.coerceAtLeast(30))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
            }

            try {
                val decoder = MediaCodec.createDecoderByType(mime)
                try {
                    decoder.configure(format, surface, null, 0)
                } catch (_: Exception) {
                    format.removeKey(MediaFormat.KEY_OPERATING_RATE)
                    decoder.configure(format, surface, null, 0)
                }
                decoder.start()
                codec = decoder
                running.set(true)
                startRenderLoop(decoder)
                Log.i(TAG, "Decoder started (async render thread): $mime ${config.width}x${config.height}")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to configure MediaCodec decoder", e)
                releaseInternal()
            }
        }
    }

    override fun decodeFrame(data: ByteArray, ptsUs: Long, flags: Int) {
        val decoder = codec ?: return
        if (!running.get()) return
        try {
            val inputIndex = decoder.dequeueInputBuffer(INPUT_TIMEOUT_US)
            if (inputIndex >= 0) {
                val inputBuffer = decoder.getInputBuffer(inputIndex) ?: return
                inputBuffer.clear()
                inputBuffer.put(data)
                var codecFlags = 0
                if (PacketFlags.has(flags, PacketFlags.CODEC_CONFIG)) {
                    codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_CODEC_CONFIG
                }
                if (PacketFlags.has(flags, PacketFlags.KEYFRAME)) {
                    codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                }
                if (PacketFlags.has(flags, PacketFlags.END_OF_STREAM)) {
                    codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_END_OF_STREAM
                }
                decoder.queueInputBuffer(inputIndex, 0, data.size, ptsUs, codecFlags)
            }
        } catch (e: Exception) {
            if (running.get()) {
                Log.w(TAG, "Decoder input error: ${e.message}")
            }
        }
    }

    private fun startRenderLoop(decoder: MediaCodec) {
        val thread = Thread({
            val info = MediaCodec.BufferInfo()
            while (running.get() && codec === decoder) {
                try {
                    val outIndex = decoder.dequeueOutputBuffer(info, OUTPUT_TIMEOUT_US)
                    when {
                        outIndex >= 0 -> decoder.releaseOutputBuffer(outIndex, true)
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            Log.d(TAG, "Output format changed: ${decoder.outputFormat}")
                        }
                    }
                } catch (e: Exception) {
                    if (running.get()) {
                        Log.w(TAG, "Render loop stopped: ${e.message}")
                    }
                    break
                }
            }
        }, "MamerCast-TV-Render")
        thread.priority = Thread.MAX_PRIORITY
        thread.start()
        renderThread = thread
    }

    override fun release() {
        synchronized(lifecycleLock) {
            releaseInternal()
        }
    }

    private fun releaseInternal() {
        running.set(false)
        val decoder = codec
        codec = null
        renderThread?.interrupt()
        renderThread?.let { runCatching { it.join(150L) } }
        renderThread = null
        if (decoder != null) {
            runCatching { decoder.stop() }
            runCatching { decoder.release() }
        }
    }

    companion object {
        private const val TAG = "MediaCodecVideoDecoder"
        private const val INPUT_TIMEOUT_US = 8_000L
        private const val OUTPUT_TIMEOUT_US = 16_000L
    }
}
