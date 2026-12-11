package com.mamercast.sender.data.capture

import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import com.mamercast.protocol.PacketFlags
import com.mamercast.protocol.ProtocolConstants
import com.mamercast.protocol.VideoConfigPayload
import com.mamercast.sender.domain.model.CastSettings
import com.mamercast.sender.domain.port.VideoEncoderListener
import com.mamercast.sender.domain.port.VideoFrameEncoder

class MediaProjectionVideoEncoder(
    private val context: Context,
    private val mediaProjection: MediaProjection,
    private val settings: CastSettings,
    private val screenDensityDpi: Int,
) : VideoFrameEncoder {

    private val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var codec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var callbackThread: HandlerThread? = null
    private var callbackHandler: Handler? = null
    private var listener: VideoEncoderListener? = null

    private var currentWidth: Int = 0
    private var currentHeight: Int = 0
    @Volatile
    private var running = false

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit

        override fun onDisplayChanged(displayId: Int) {
            if (!running || displayId != Display.DEFAULT_DISPLAY) return
            val (realW, realH) = readCurrentDisplaySize()
            if (realW <= 0 || realH <= 0) return
            val (scaledW, scaledH) = settings.computeAlignedSize(realW, realH)
            if (scaledW != currentWidth || scaledH != currentHeight) {
                Log.i(TAG, "Display rotated/changed: ${realW}x$realH -> ${scaledW}x$scaledH")
                reconfigure(scaledW, scaledH)
            }
        }
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped by system")
            stop()
            listener?.onCaptureStopped()
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (!running || width <= 0 || height <= 0) return
            val (scaledW, scaledH) = settings.computeAlignedSize(width, height)
            if (scaledW != currentWidth || scaledH != currentHeight) {
                Log.i(TAG, "Captured content resized: ${scaledW}x$scaledH")
                reconfigure(scaledW, scaledH)
            }
        }
    }

    override fun start(sourceWidth: Int, sourceHeight: Int, listener: VideoEncoderListener) {
        if (running) return
        running = true
        this.listener = listener

        val thread = HandlerThread("MamerCast-Encoder").apply { start() }
        callbackThread = thread
        val handler = Handler(thread.looper)
        callbackHandler = handler

        mediaProjection.registerCallback(projectionCallback, handler)
        displayManager.registerDisplayListener(displayListener, handler)

        val (realW, realH) = readCurrentDisplaySize()
        val initialW = if (realW > 0) realW else sourceWidth
        val initialH = if (realH > 0) realH else sourceHeight
        val (w, h) = settings.computeAlignedSize(initialW, initialH)
        startPipeline(w, h, handler)
    }

    private fun readCurrentDisplaySize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            @Suppress("DEPRECATION")
            val point = Point().also { windowManager.defaultDisplay?.getRealSize(it) }
            point.x to point.y
        }
    }

    private fun reconfigure(newWidth: Int, newHeight: Int) {
        val handler = callbackHandler ?: return
        handler.post {
            if (!running) return@post
            releaseEncoderAndDisplay()
            startPipeline(newWidth, newHeight, handler)
        }
    }

    private fun startPipeline(width: Int, height: Int, handler: Handler) {
        currentWidth = width
        currentHeight = height

        val format = MediaFormat.createVideoFormat(ProtocolConstants.MIME_H264, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, settings.bitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, settings.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, settings.iFrameIntervalSec)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setInteger(MediaFormat.KEY_LATENCY, 1)
            }
        }

        val encoder = MediaCodec.createEncoderByType(ProtocolConstants.MIME_H264)
        encoder.setCallback(
            object : MediaCodec.Callback() {
                override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

                override fun onOutputBufferAvailable(
                    codec: MediaCodec,
                    index: Int,
                    info: MediaCodec.BufferInfo,
                ) {
                    if (!running) return
                    try {
                        val buffer = codec.getOutputBuffer(index)
                        if (buffer != null && info.size > 0) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val bytes = ByteArray(info.size)
                            buffer.get(bytes)

                            var flags = PacketFlags.NONE
                            if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                flags = flags or PacketFlags.CODEC_CONFIG
                            }
                            if ((info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0) {
                                flags = flags or PacketFlags.KEYFRAME
                            }
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                flags = flags or PacketFlags.END_OF_STREAM
                            }
                            listener?.onVideoFrameEncoded(bytes, info.presentationTimeUs, flags)
                        }
                    } finally {
                        runCatching { codec.releaseOutputBuffer(index, false) }
                    }
                }

                override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
                    Log.e(TAG, "Encoder error: ${e.message}", e)
                }

                override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = Unit
            },
            handler,
        )

        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = encoder.createInputSurface()
        encoder.start()

        codec = encoder
        inputSurface = surface

        listener?.onVideoConfigChanged(
            VideoConfigPayload(
                codec = ProtocolConstants.CODEC_H264,
                width = width,
                height = height,
                rotation = 0,
                fps = settings.fps,
                bitrate = settings.bitrateBps,
            ),
        )

        virtualDisplay = mediaProjection.createVirtualDisplay(
            "MamerCastDisplay",
            width,
            height,
            screenDensityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface,
            null,
            handler,
        )
    }

    override fun requestKeyFrame() {
        val encoder = codec ?: return
        runCatching {
            val params = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            }
            encoder.setParameters(params)
        }
    }

    override fun stop() {
        if (!running) return
        running = false
        runCatching { displayManager.unregisterDisplayListener(displayListener) }
        runCatching { mediaProjection.unregisterCallback(projectionCallback) }
        releaseEncoderAndDisplay()
        runCatching { mediaProjection.stop() }
        callbackThread?.quitSafely()
        callbackThread = null
        callbackHandler = null
    }

    private fun releaseEncoderAndDisplay() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        runCatching { inputSurface?.release() }
        inputSurface = null
    }

    companion object {
        private const val TAG = "MediaProjectionEncoder"
    }
}
