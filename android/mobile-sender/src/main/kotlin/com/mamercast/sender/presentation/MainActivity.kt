package com.mamercast.sender.presentation

import android.Manifest
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.mamercast.protocol.CastQrPayload
import com.mamercast.sender.R
import com.mamercast.sender.data.discovery.NsdTvDiscovery
import com.mamercast.sender.data.settings.SharedPrefsSettingsRepository
import com.mamercast.sender.domain.model.CastState
import com.mamercast.sender.domain.model.DiscoveredTv
import com.mamercast.sender.domain.port.SettingsRepository
import com.mamercast.sender.domain.port.TvDiscoverySource
import com.mamercast.sender.domain.usecase.CastSessionController
import com.mamercast.sender.service.ScreenCastService
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var tvQualitySummary: TextView
    private lateinit var statusCard: View
    private lateinit var viewStatusDot: View
    private lateinit var ivStatusError: View
    private lateinit var viewScanningDot: View
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvCastStatus: TextView
    private lateinit var btnStopCast: View
    private lateinit var btnScanQr: View
    private lateinit var btnSettings: ImageButton
    private lateinit var rvTvList: RecyclerView
    private lateinit var tvEmptyList: View

    private var scanningDotAnimator: ObjectAnimator? = null
    private var liveDotAnimator: AnimatorSet? = null
    private var wasStreaming = false

    private lateinit var discovery: TvDiscoverySource
    private lateinit var settingsRepository: SettingsRepository
    private val tvAdapter = TvListAdapter { tv -> requestCastTo(tv) }
    private var pendingTarget: DiscoveredTv? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* optional on API 33+ */ }

    private val qrScanLauncher = registerForActivityResult(ScanContract()) { result ->
        val raw = result.contents ?: return@registerForActivityResult
        val endpoint = CastQrPayload.parse(raw)
        if (endpoint == null) {
            Toast.makeText(this, "Invalid MamerCast QR code", Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        requestCastTo(
            DiscoveredTv(
                serviceName = endpoint.name,
                host = endpoint.host,
                port = endpoint.port,
            ),
        )
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val target = pendingTarget ?: return@registerForActivityResult
        pendingTarget = null

        if (result.resultCode != Activity.RESULT_OK || result.data == null) {
            Toast.makeText(this, "Screen capture permission denied", Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }

        val serviceIntent = Intent(this, ScreenCastService::class.java).apply {
            action = ScreenCastService.ACTION_START
            putExtra(ScreenCastService.EXTRA_HOST, target.host)
            putExtra(ScreenCastService.EXTRA_PORT, target.port)
            putExtra(ScreenCastService.EXTRA_TARGET_NAME, target.serviceName)
            putExtra(ScreenCastService.EXTRA_RESULT_CODE, result.resultCode)
            putExtra(ScreenCastService.EXTRA_RESULT_DATA, result.data)
        }
        ContextCompat.startForegroundService(this, serviceIntent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvQualitySummary = findViewById(R.id.tvQualitySummary)
        statusCard = findViewById(R.id.statusCard)
        viewStatusDot = findViewById(R.id.viewStatusDot)
        ivStatusError = findViewById(R.id.ivStatusError)
        viewScanningDot = findViewById(R.id.viewScanningDot)
        tvStatusTitle = findViewById(R.id.tvStatusTitle)
        tvCastStatus = findViewById(R.id.tvCastStatus)
        btnStopCast = findViewById(R.id.btnStopCast)
        btnScanQr = findViewById(R.id.btnScanQr)
        btnSettings = findViewById(R.id.btnSettings)
        rvTvList = findViewById(R.id.rvTvList)
        tvEmptyList = findViewById(R.id.tvEmptyList)

        rvTvList.layoutManager = LinearLayoutManager(this)
        rvTvList.adapter = tvAdapter

        settingsRepository = SharedPrefsSettingsRepository(this)
        discovery = NsdTvDiscovery(this)

        btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        btnStopCast.setOnClickListener {
            startService(
                Intent(this, ScreenCastService::class.java).apply {
                    action = ScreenCastService.ACTION_STOP
                },
            )
        }

        btnScanQr.setOnClickListener {
            val options = ScanOptions().apply {
                setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                setPrompt("Scan QR code on MamerCast TV")
                setBeepEnabled(false)
                setOrientationLocked(false)
            }
            qrScanLauncher.launch(options)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (settingsRepository.load().isAudioEnabled &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }

        lifecycleScope.launch {
            discovery.devices.collect { list ->
                tvAdapter.submitList(list)
                tvEmptyList.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            }
        }

        lifecycleScope.launch {
            CastSessionController.state.collect { render(it) }
        }

        handleQuickCastIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleQuickCastIntent(intent)
    }

    private fun handleQuickCastIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_QUICK_CAST_LAST_TV, false) != true) return
        intent.removeExtra(EXTRA_QUICK_CAST_LAST_TV)

        if (CastSessionController.state.value is CastState.Streaming ||
            CastSessionController.state.value is CastState.Connecting
        ) {
            return
        }

        val lastTv = settingsRepository.loadLastTv()
        if (lastTv != null) {
            requestCastTo(lastTv)
        } else {
            Toast.makeText(this, "Select a TV or scan QR code first", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        tvQualitySummary.text = settingsRepository.load().summary()
    }

    override fun onStart() {
        super.onStart()
        discovery.start()
        startScanningPulse()
    }

    override fun onStop() {
        stopScanningPulse()
        stopLivePulse()
        discovery.stop()
        super.onStop()
    }

    private fun render(state: CastState) {
        when (state) {
            CastState.Idle -> {
                wasStreaming = false
                stopLivePulse()
                tvAdapter.setSessionState(activeTarget = null, active = false)
                btnScanQr.isEnabled = true
                btnScanQr.alpha = 1.0f
                statusCard.setBackgroundResource(R.drawable.bg_glass_card)
                ivStatusError.visibility = View.GONE
                viewStatusDot.visibility = View.VISIBLE
                viewStatusDot.setBackgroundResource(R.drawable.bg_dot_idle)
                tvStatusTitle.text = "Ready to Cast"
                tvCastStatus.text = "Scan TV QR or select a TV below"
                btnStopCast.visibility = View.GONE
            }
            is CastState.Connecting -> {
                wasStreaming = false
                tvAdapter.setSessionState(activeTarget = state.target, active = true)
                btnScanQr.isEnabled = false
                btnScanQr.alpha = 0.45f
                statusCard.setBackgroundResource(R.drawable.bg_glass_card)
                ivStatusError.visibility = View.GONE
                viewStatusDot.visibility = View.VISIBLE
                viewStatusDot.setBackgroundResource(R.drawable.bg_dot_live)
                startLivePulse()
                tvStatusTitle.text = "Connecting..."
                tvCastStatus.text = state.target
                btnStopCast.visibility = View.VISIBLE
            }
            is CastState.Streaming -> {
                tvAdapter.setSessionState(activeTarget = state.target, active = true)
                btnScanQr.isEnabled = false
                btnScanQr.alpha = 0.45f
                statusCard.setBackgroundResource(R.drawable.bg_live_card)
                ivStatusError.visibility = View.GONE
                viewStatusDot.visibility = View.VISIBLE
                viewStatusDot.setBackgroundResource(R.drawable.bg_dot_live)
                startLivePulse()
                if (!wasStreaming) {
                    wasStreaming = true
                    playSuccessPop(statusCard)
                }
                tvStatusTitle.text = "LIVE • Casting"
                val rtt = state.rttMs?.let { " • RTT ${it}ms" }.orEmpty()
                tvCastStatus.text = "${state.target}$rtt"
                btnStopCast.visibility = View.VISIBLE
            }
            is CastState.Error -> {
                wasStreaming = false
                stopLivePulse()
                tvAdapter.setSessionState(activeTarget = null, active = false)
                btnScanQr.isEnabled = true
                btnScanQr.alpha = 1.0f
                statusCard.setBackgroundResource(R.drawable.bg_error_card)
                viewStatusDot.visibility = View.GONE
                ivStatusError.visibility = View.VISIBLE
                playSuccessPop(ivStatusError)
                tvStatusTitle.text = "Connection Failed"
                tvCastStatus.text = state.message
                btnStopCast.visibility = View.GONE
            }
        }
    }

    private fun startScanningPulse() {
        stopScanningPulse()
        scanningDotAnimator = ObjectAnimator.ofFloat(viewScanningDot, View.ALPHA, 1f, 0.15f).apply {
            duration = 750L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun stopScanningPulse() {
        scanningDotAnimator?.cancel()
        scanningDotAnimator = null
        viewScanningDot.alpha = 1f
    }

    private fun startLivePulse() {
        if (liveDotAnimator?.isRunning == true) return
        val scaleX = ObjectAnimator.ofFloat(viewStatusDot, View.SCALE_X, 1f, 1.45f).apply {
            duration = 700L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
        }
        val scaleY = ObjectAnimator.ofFloat(viewStatusDot, View.SCALE_Y, 1f, 1.45f).apply {
            duration = 700L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
        }
        val alpha = ObjectAnimator.ofFloat(viewStatusDot, View.ALPHA, 1f, 0.35f).apply {
            duration = 700L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
        }
        liveDotAnimator = AnimatorSet().apply {
            playTogether(scaleX, scaleY, alpha)
            start()
        }
    }

    private fun stopLivePulse() {
        liveDotAnimator?.cancel()
        liveDotAnimator = null
        viewStatusDot.scaleX = 1f
        viewStatusDot.scaleY = 1f
        viewStatusDot.alpha = 1f
    }

    private fun playSuccessPop(target: View) {
        val sx = ObjectAnimator.ofFloat(target, View.SCALE_X, 0.94f, 1.03f, 1f)
        val sy = ObjectAnimator.ofFloat(target, View.SCALE_Y, 0.94f, 1.03f, 1f)
        AnimatorSet().apply {
            playTogether(sx, sy)
            duration = 320L
            start()
        }
    }

    private fun requestCastTo(tv: DiscoveredTv) {
        if (pendingTarget != null) return
        if (CastSessionController.state.value is CastState.Streaming ||
            CastSessionController.state.value is CastState.Connecting
        ) {
            return
        }
        pendingTarget = tv
        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(projectionManager.createScreenCaptureIntent())
    }

    companion object {
        const val EXTRA_QUICK_CAST_LAST_TV = "extra_quick_cast_last_tv"
    }
}
