package com.mamercast.tv.presentation

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.mamercast.tv.R
import com.mamercast.tv.data.qr.QrCodeBitmapGenerator
import com.mamercast.tv.data.settings.SharedPrefsTvSettingsRepository
import com.mamercast.tv.domain.model.ReceiverState
import com.mamercast.tv.domain.model.TvSettings
import com.mamercast.tv.domain.port.TvSettingsRepository
import com.mamercast.tv.service.CastReceiverService
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity(), SurfaceHolder.Callback {

    private lateinit var rootContainer: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var standbyOverlay: View
    private lateinit var qrContainer: FrameLayout
    private lateinit var ivQrCode: ImageView
    private lateinit var tvDeviceName: TextView
    private lateinit var tvAddress: TextView
    private lateinit var tvStatus: TextView
    private lateinit var hudOverlay: TextView
    private lateinit var btnToggleAutoStart: TextView
    private lateinit var btnToggleBackground: TextView

    private lateinit var settingsRepository: TvSettingsRepository
    private var tvSettings = TvSettings()

    private var lastAppliedW = 0
    private var lastAppliedH = 0
    private var lastQrPayload: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        rootContainer = findViewById(R.id.rootContainer)
        surfaceView = findViewById(R.id.videoSurfaceView)
        standbyOverlay = findViewById(R.id.standbyOverlay)
        qrContainer = findViewById(R.id.qrContainer)
        ivQrCode = findViewById(R.id.ivQrCode)
        tvDeviceName = findViewById(R.id.tvDeviceName)
        tvAddress = findViewById(R.id.tvAddress)
        tvStatus = findViewById(R.id.tvStatus)
        hudOverlay = findViewById(R.id.hudOverlay)
        btnToggleAutoStart = findViewById(R.id.btnToggleAutoStart)
        btnToggleBackground = findViewById(R.id.btnToggleBackground)

        settingsRepository = SharedPrefsTvSettingsRepository(this)
        tvSettings = settingsRepository.load()
        renderToggles()

        btnToggleAutoStart.setOnClickListener {
            tvSettings = tvSettings.copy(autoStartOnBoot = !tvSettings.autoStartOnBoot)
            settingsRepository.save(tvSettings)
            renderToggles()
        }

        btnToggleBackground.setOnClickListener {
            tvSettings = tvSettings.copy(runInBackground = !tvSettings.runInBackground)
            settingsRepository.save(tvSettings)
            renderToggles()
        }

        surfaceView.holder.addCallback(this)

        val startIntent = Intent(this, CastReceiverService::class.java).apply {
            action = CastReceiverService.ACTION_START
        }
        ContextCompat.startForegroundService(this, startIntent)

        lifecycleScope.launch {
            CastReceiverService.state.collect { render(it) }
        }
    }

    override fun onResume() {
        super.onResume()
        CastReceiverService.isActivityForeground = true
    }

    override fun onPause() {
        CastReceiverService.isActivityForeground = false
        super.onPause()
    }

    override fun onDestroy() {
        CastReceiverService.isActivityForeground = false
        CastReceiverService.detachSurface()
        if (!isChangingConfigurations && !tvSettings.runInBackground) {
            stopService(Intent(this, CastReceiverService::class.java))
        }
        super.onDestroy()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        CastReceiverService.attachSurface(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        CastReceiverService.detachSurface()
    }

    private fun renderToggles() {
        applyToggleStyle(
            view = btnToggleAutoStart,
            label = "Auto-start",
            enabled = tvSettings.autoStartOnBoot,
        )
        applyToggleStyle(
            view = btnToggleBackground,
            label = "Background Cast",
            enabled = tvSettings.runInBackground,
        )
    }

    private fun applyToggleStyle(view: TextView, label: String, enabled: Boolean) {
        view.text = "$label: ${if (enabled) "ON" else "OFF"}"
        view.setBackgroundResource(if (enabled) R.drawable.bg_tv_toggle_on else R.drawable.bg_tv_toggle_off)
        view.setTextColor(if (enabled) Color.parseColor("#34D399") else Color.parseColor("#94A3B8"))
    }

    private fun render(state: ReceiverState) {
        when (state) {
            is ReceiverState.Standby -> {
                lastAppliedW = 0
                lastAppliedH = 0
                standbyOverlay.visibility = View.VISIBLE
                hudOverlay.visibility = View.GONE
                tvDeviceName.text = state.deviceName
                tvAddress.text = state.address
                tvStatus.text = state.statusMessage
                if (!state.qrPayload.isNullOrBlank()) {
                    if (state.qrPayload != lastQrPayload) {
                        lastQrPayload = state.qrPayload
                        ivQrCode.setImageBitmap(QrCodeBitmapGenerator.generate(state.qrPayload))
                    }
                    qrContainer.visibility = View.VISIBLE
                } else {
                    qrContainer.visibility = View.GONE
                }
            }
            is ReceiverState.Streaming -> {
                standbyOverlay.visibility = View.GONE
                hudOverlay.visibility = View.VISIBLE
                val res = if (state.videoWidth > 0 && state.videoHeight > 0) {
                    " • ${state.videoWidth}x${state.videoHeight}"
                } else {
                    ""
                }
                val fps = if (state.fps > 0) " • ${state.fps}fps" else ""
                hudOverlay.text = "${state.senderLabel}$res$fps"

                if (state.videoWidth != lastAppliedW || state.videoHeight != lastAppliedH) {
                    lastAppliedW = state.videoWidth
                    lastAppliedH = state.videoHeight
                    updateSurfaceAspectRatio(state.videoWidth, state.videoHeight)
                }
            }
        }
    }

    private fun updateSurfaceAspectRatio(videoWidth: Int, videoHeight: Int) {
        if (videoWidth <= 0 || videoHeight <= 0) return
        val containerW = rootContainer.width
        val containerH = rootContainer.height
        if (containerW <= 0 || containerH <= 0) return

        val videoAspect = videoWidth.toFloat() / videoHeight.toFloat()
        val containerAspect = containerW.toFloat() / containerH.toFloat()

        val (targetW, targetH) = if (videoAspect > containerAspect) {
            containerW to (containerW / videoAspect).toInt()
        } else {
            (containerH * videoAspect).toInt() to containerH
        }

        surfaceView.layoutParams = FrameLayout.LayoutParams(targetW, targetH, Gravity.CENTER)
    }
}
