package com.mamercast.tv.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.view.Surface
import androidx.core.app.NotificationCompat
import com.mamercast.tv.data.codec.MediaCodecVideoDecoder
import com.mamercast.tv.data.network.LocalNetworkProvider
import com.mamercast.tv.data.network.NsdServiceAdvertiser
import com.mamercast.tv.data.network.TcpCastServer
import com.mamercast.tv.domain.model.ReceiverState
import com.mamercast.tv.domain.usecase.ReceiverSessionCoordinator
import com.mamercast.tv.presentation.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Keeps MamerCast TV listening on LAN (TCP + mDNS) even when MainActivity is closed,
 * and automatically brings MainActivity to the foreground when a phone starts casting.
 */
class CastReceiverService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var coordinator: ReceiverSessionCoordinator? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundWithNotification("Ready to receive cast on Wi-Fi")

        val deviceName = NsdServiceAdvertiser.defaultDeviceName()
        val metrics = resources.displayMetrics
        val session = ReceiverSessionCoordinator(
            deviceName = deviceName,
            displayWidth = metrics.widthPixels,
            displayHeight = metrics.heightPixels,
            localIpProvider = LocalNetworkProvider::getLocalIpv4Address,
            server = TcpCastServer(scope, deviceName),
            advertiser = NsdServiceAdvertiser(this),
            videoDecoder = MediaCodecVideoDecoder(),
            onIncomingCast = { bringUiToFront() },
        )
        coordinator = session
        activeService = this

        scope.launch {
            session.state.collect { state ->
                _state.value = state
                updateNotificationForState(state)
            }
        }

        session.start()
        pendingSurface?.let { surface -> session.attachSurface(surface) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (activeService === this) {
            activeService = null
        }
        coordinator?.stop()
        coordinator = null
        scope.cancel()
        super.onDestroy()
    }

    private fun bringUiToFront() {
        if (isActivityForeground) return
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
            )
        }
        runCatching { startActivity(launchIntent) }
    }

    private fun startForegroundWithNotification(text: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "MamerCast TV Background Listener",
            NotificationManager.IMPORTANCE_LOW,
        )
        manager.createNotificationChannel(channel)

        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotificationForState(state: ReceiverState) {
        val text = when (state) {
            is ReceiverState.Standby -> "Ready on ${state.address}"
            is ReceiverState.Streaming -> "Casting from ${state.senderLabel}"
        }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Mamer Cast Hub")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentIntent(openPending)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_START = "com.mamercast.tv.ACTION_START"
        const val ACTION_STOP = "com.mamercast.tv.ACTION_STOP"

        private const val CHANNEL_ID = "mamercast_tv_listener"
        private const val NOTIFICATION_ID = 2001

        @Volatile
        private var activeService: CastReceiverService? = null

        @Volatile
        private var pendingSurface: Surface? = null

        @Volatile
        var isActivityForeground: Boolean = false

        private val _state = MutableStateFlow<ReceiverState>(
            ReceiverState.Standby(
                deviceName = NsdServiceAdvertiser.defaultDeviceName(),
                address = "Starting server...",
                statusMessage = "Initializing MamerCast TV...",
            ),
        )
        val state: StateFlow<ReceiverState> = _state.asStateFlow()

        fun attachSurface(surface: Surface) {
            pendingSurface = surface
            activeService?.coordinator?.attachSurface(surface)
        }

        fun detachSurface() {
            pendingSurface = null
            activeService?.coordinator?.detachSurface()
        }
    }
}
