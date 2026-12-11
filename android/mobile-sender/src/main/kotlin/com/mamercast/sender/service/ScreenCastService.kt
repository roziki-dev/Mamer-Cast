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
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.mamercast.sender.data.capture.MediaProjectionVideoEncoder
import com.mamercast.sender.data.network.TcpCastTransport
import com.mamercast.sender.data.settings.SharedPrefsSettingsRepository
import com.mamercast.sender.domain.usecase.CastSessionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

class ScreenCastService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var controller: CastSessionController

    override fun onCreate() {
        super.onCreate()
        controller = CastSessionController(
            scope = scope,
            onSessionEnded = {
                CastQuickSettingsTileService.requestTileUpdate(this)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            },
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> controller.stop(resetToIdle = true)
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

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = projectionManager.getMediaProjection(resultCode, dataIntent)
        if (projection == null) {
            controller.stop(resetToIdle = true)
            return
        }

        settingsRepo.saveLastTv(
            com.mamercast.sender.domain.model.DiscoveredTv(
                serviceName = targetName,
                host = host,
                port = port,
            ),
        )
        CastQuickSettingsTileService.requestTileUpdate(this)

        val metrics = resources.displayMetrics
        controller.startSession(
            host = host,
            port = port,
            targetName = targetName,
            sourceWidth = metrics.widthPixels,
            sourceHeight = metrics.heightPixels,
            castTransport = TcpCastTransport(
                scope = scope,
                deviceName = settings.deviceName,
                dropStaleFrames = settings.dropStaleFrames,
            ),
            videoEncoder = MediaProjectionVideoEncoder(
                context = this,
                mediaProjection = projection,
                settings = settings,
                screenDensityDpi = metrics.densityDpi,
            ),
        )
    }

    private fun startForegroundWithNotification(text: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "MamerCast Screen Casting",
            NotificationManager.IMPORTANCE_LOW,
        )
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
        controller.stop(resetToIdle = false)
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

        private const val CHANNEL_ID = "mamercast_casting"
        private const val NOTIFICATION_ID = 1001
    }
}
