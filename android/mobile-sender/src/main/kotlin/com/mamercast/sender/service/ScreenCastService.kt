package com.mamercast.sender.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.mamercast.sender.data.audio.PhoneAudioMuteController
import com.mamercast.sender.data.settings.SharedPrefsSettingsRepository
import com.mamercast.sender.data.webrtc.WebRtcSenderEngine
import com.mamercast.sender.domain.model.CastState
import com.mamercast.sender.domain.model.DiscoveredTv
import com.mamercast.sender.domain.usecase.CastSessionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class ScreenCastService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var webrtcEngine: WebRtcSenderEngine? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private lateinit var audioMuteController: PhoneAudioMuteController

    override fun onCreate() {
        super.onCreate()
        audioMuteController = PhoneAudioMuteController(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopCasting(resetToIdle = true)
            ACTION_START -> handleStart(intent)
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent) {
        val host = intent.getStringExtra(EXTRA_HOST) ?: return
        val port = intent.getIntExtra(EXTRA_PORT, 0)
        val targetName = intent.getStringExtra(EXTRA_TARGET_NAME) ?: "$host:$port"
        val settingsRepo = SharedPrefsSettingsRepository(this)
        val settings = settingsRepo.load()
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val dataIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (port <= 0 || resultCode != Activity.RESULT_OK || dataIntent == null) {
            stopSelf()
            return
        }

        // Android 14+ requires startForeground() with MEDIA_PROJECTION before getMediaProjection()
        startForegroundWithNotification("Casting to $targetName")
        acquireLocks()

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = projectionManager.getMediaProjection(resultCode, dataIntent)
        if (projection == null) {
            stopCasting(resetToIdle = true)
            return
        }

        settingsRepo.saveLastTv(DiscoveredTv(serviceName = targetName, host = host, port = port))
        CastSessionController.updateState(CastState.Connecting(targetName))
        CastQuickSettingsTileService.requestTileUpdate(this)

        val metrics = resources.displayMetrics
        stopEngineOnly()

        scope.launch(Dispatchers.IO) {
            try {
                val engine = WebRtcSenderEngine(
                    context = this@ScreenCastService,
                    scope = scope,
                    settings = settings,
                    onConnected = {
                        audioMuteController.applyForMode(settings.audioMode)
                        CastSessionController.updateState(CastState.Streaming(targetName, null))
                        CastQuickSettingsTileService.requestTileUpdate(this@ScreenCastService)
                    },
                    onRttMs = { rtt ->
                        CastSessionController.updateState(CastState.Streaming(targetName, rtt))
                    },
                    onDisconnected = { reason ->
                        CastSessionController.updateState(CastState.Error(reason))
                        stopCasting(resetToIdle = false)
                    },
                )
                webrtcEngine = engine
                engine.start(
                    host = host,
                    port = port,
                    mediaProjection = projection,
                    sourceWidth = metrics.widthPixels,
                    sourceHeight = metrics.heightPixels,
                    densityDpi = metrics.densityDpi,
                    onProjectionStopped = { stopCasting(resetToIdle = true) },
                )
            } catch (e: Exception) {
                CastSessionController.updateState(CastState.Error("Failed to connect: ${e.message}"))
                stopCasting(resetToIdle = false)
            }
        }
    }

    private fun acquireLocks() {
        releaseLocks()
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MamerCast::CastWakeLock").apply {
                setReferenceCounted(false)
                acquire(4 * 60 * 60 * 1000L) // max 4h safety timeout
            }
        }
        runCatching {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "MamerCast::WifiLowLatencyLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
    }

    private fun stopEngineOnly() {
        audioMuteController.restore()
        webrtcEngine?.close(sendStop = true)
        webrtcEngine = null
        releaseLocks()
    }

    private fun stopCasting(resetToIdle: Boolean) {
        stopEngineOnly()
        if (resetToIdle) {
            CastSessionController.updateState(CastState.Idle)
        }
        CastQuickSettingsTileService.requestTileUpdate(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startForegroundWithNotification(text: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Mamer Cast Active Session",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)

        val stopIntent = Intent(this, ScreenCastService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this,
            0,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Mamer Cast")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setSilent(true)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop Cast", stopPending)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        stopEngineOnly()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.mamercast.sender.ACTION_START"
        const val ACTION_STOP = "com.mamercast.sender.ACTION_STOP"
        const val EXTRA_HOST = "extra_host"
        const val EXTRA_PORT = "extra_port"
        const val EXTRA_TARGET_NAME = "extra_target_name"
        const val EXTRA_QUALITY = "extra_quality"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_ID = "mamercast_casting_v2"
        private const val NOTIFICATION_ID = 1001
    }
}
