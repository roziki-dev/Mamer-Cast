package com.mamercast.sender.data.webrtc

import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.util.Log
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import com.mamercast.sender.domain.model.CastSettings
import org.webrtc.CapturerObserver
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer

/**
 * WebRTC VideoCapturer backed by an already-acquired MediaProjection so the same projection
 * token can be reused across Android 10–16 without double-consuming getMediaProjection().
 * Automatically resizes VirtualDisplay on Portrait <-> Landscape rotation.
 */
class ProjectionVideoCapturer(
    private val context: Context,
    private val mediaProjection: MediaProjection,
    private val settings: CastSettings,
    private val densityDpi: Int,
    private val onProjectionStopped: () -> Unit,
) : VideoCapturer {

    private val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var capturerObserver: CapturerObserver? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var virtualSurface: Surface? = null

    private var currentWidth: Int = 0
    private var currentHeight: Int = 0
    @Volatile
    private var disposed = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection stopped by system")
            stopCapture()
            onProjectionStopped()
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (disposed || width <= 0 || height <= 0) return
            val (scaledW, scaledH) = settings.computeAlignedSize(width, height)
            resizeCaptureIfNeeded(scaledW, scaledH)
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit

        override fun onDisplayChanged(displayId: Int) {
            if (disposed || displayId != Display.DEFAULT_DISPLAY) return
            val (realW, realH) = readCurrentDisplaySize()
            if (realW <= 0 || realH <= 0) return
            val (scaledW, scaledH) = settings.computeAlignedSize(realW, realH)
            resizeCaptureIfNeeded(scaledW, scaledH)
        }
    }

    override fun initialize(
        surfaceTextureHelper: SurfaceTextureHelper,
        applicationContext: Context,
        capturerObserver: CapturerObserver,
    ) {
        this.surfaceTextureHelper = surfaceTextureHelper
        this.capturerObserver = capturerObserver
    }

    override fun startCapture(width: Int, height: Int, framerate: Int) {
        val helper = surfaceTextureHelper ?: return
        val observer = capturerObserver ?: return
        val handler: Handler = helper.handler

        val (realW, realH) = readCurrentDisplaySize()
        val (targetW, targetH) = settings.computeAlignedSize(
            if (realW > 0) realW else width,
            if (realH > 0) realH else height,
        )
        currentWidth = targetW
        currentHeight = targetH

        mediaProjection.registerCallback(projectionCallback, handler)
        displayManager.registerDisplayListener(displayListener, handler)

        helper.setTextureSize(targetW, targetH)
        val surface = Surface(helper.surfaceTexture)
        virtualSurface = surface

        virtualDisplay = mediaProjection.createVirtualDisplay(
            "MamerCast-WebRTC",
            targetW,
            targetH,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface,
            null,
            handler,
        )

        observer.onCapturerStarted(true)
        helper.startListening { frame ->
            observer.onFrameCaptured(frame)
        }
        Log.i(TAG, "WebRTC screen capture started: ${targetW}x$targetH @ ${framerate}fps")
    }

    private fun resizeCaptureIfNeeded(newWidth: Int, newHeight: Int) {
        if (newWidth == currentWidth && newHeight == currentHeight) return
        val helper = surfaceTextureHelper ?: return
        currentWidth = newWidth
        currentHeight = newHeight

        helper.handler.post {
            if (disposed) return@post
            Log.i(TAG, "Recreating WebRTC VirtualDisplay -> ${newWidth}x$newHeight")
            runCatching { virtualDisplay?.release() }
            runCatching { virtualSurface?.release() }
            helper.setTextureSize(newWidth, newHeight)
            val surface = Surface(helper.surfaceTexture)
            virtualSurface = surface
            virtualDisplay = mediaProjection.createVirtualDisplay(
                "MamerCast-WebRTC",
                newWidth,
                newHeight,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                surface,
                null,
                helper.handler,
            )
        }
    }

    override fun stopCapture() {
        val helper = surfaceTextureHelper
        runCatching { displayManager.unregisterDisplayListener(displayListener) }
        runCatching { mediaProjection.unregisterCallback(projectionCallback) }
        helper?.stopListening()
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { virtualSurface?.release() }
        virtualSurface = null
        capturerObserver?.onCapturerStopped()
    }

    override fun changeCaptureFormat(width: Int, height: Int, framerate: Int) {
        val (scaledW, scaledH) = settings.computeAlignedSize(width, height)
        resizeCaptureIfNeeded(scaledW, scaledH)
    }

    override fun dispose() {
        if (disposed) return
        disposed = true
        stopCapture()
        runCatching { mediaProjection.stop() }
    }

    override fun isScreencast(): Boolean = true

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

    companion object {
        private const val TAG = "ProjectionVideoCapturer"
    }
}
