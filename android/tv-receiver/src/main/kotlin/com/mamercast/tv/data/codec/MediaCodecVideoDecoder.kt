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

class MediaCodecVideoDecoder : VideoSurfaceDecoder {
    private var codec: MediaCodec? = null
    private val bufferInfo = MediaCodec.BufferInfo()
    private val lock = Any()

    override fun configure(config: VideoConfigPayload, surface: Surface) {
        synchronized(lock) {
            releaseInternal()

            val mime = when (config.codec.lowercase()) {
                ProtocolConstants.CODEC_HEVC -> ProtocolConstants.MIME_HEVC
                else -> ProtocolConstants.MIME_H264
            }

            val format = MediaFormat.createVideoFormat(mime, config.width, config.height).apply {
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
            }

            try {
                val decoder = MediaCodec.createDecoderByType(mime)
                decoder.configure(format, surface, null, 0)
                decoder.start()
                codec = decoder
                Log.i(TAG, "Decoder started: $mime ${config.width}x${config.height}")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to configure MediaCodec decoder", e)
                releaseInternal()
            }
        }
    }

    override fun decodeFrame(data: ByteArray, ptsUs: Long, flags: Int) {
        synchronized(lock) {
            val decoder = codec ?: return
            try {
                val inputIndex = decoder.dequeueInputBuffer(INPUT_TIMEOUT_US)
                if (inputIndex >= 0) {
                    val inputBuffer = decoder.getInputBuffer(inputIndex)
                    if (inputBuffer != null) {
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
                }
                drainOutput(decoder)
            } catch (e: Exception) {
                Log.w(TAG, "Decoder error: ${e.message}")
            }
        }
    }

    private fun drainOutput(decoder: MediaCodec) {
        while (true) {
            val outputIndex = decoder.dequeueOutputBuffer(bufferInfo, 0L)
            when {
                outputIndex >= 0 -> decoder.releaseOutputBuffer(outputIndex, true)
                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    Log.d(TAG, "Output format changed: ${decoder.outputFormat}")
                }
                else -> break
            }
        }
    }

    override fun release() {
        synchronized(lock) {
            releaseInternal()
        }
    }

    private fun releaseInternal() {
        val decoder = codec ?: return
        codec = null
        runCatching { decoder.stop() }
        runCatching { decoder.release() }
    }

    companion object {
        private const val TAG = "MediaCodecVideoDecoder"
        private const val INPUT_TIMEOUT_US = 10_000L
    }
}
