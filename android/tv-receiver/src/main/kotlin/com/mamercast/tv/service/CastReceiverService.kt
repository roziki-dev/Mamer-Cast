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
import androidx.core.app.NotificationCompat
import com.mamercast.protocol.AudioConfigPayload
import com.mamercast.protocol.ControlPayload
import com.mamercast.protocol.VideoConfigPayload
import com.mamercast.tv.data.network.LocalNetworkProvider
import com.mamercast.tv.data.network.NsdServiceAdvertiser
import com.mamercast.tv.data.network.TcpCastServer
import com.mamercast.tv.data.webrtc.WebRtcReceiverEngine
import com.mamercast.tv.domain.model.ReceiverState
import com.mamercast.tv.domain.port.CastServerListener
import com.mamercast.tv.presentation.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.webrtc.SurfaceViewRenderer

/**
 * Keeps Mamer Cast Hub listening on LAN (TCP signaling + mDNS + WebRTC media) even when closed,
 * and automatically brings MainActivity to the foreground when a phone starts casting.
 */
class CastReceiverService : Service(), CastServerListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var deviceName: String
    private lateinit var server: TcpCastServer
    private lateinit var advertiser: NsdServiceAdvertiser
    private lateinit var webrtc: WebRtcReceiverEngine

    private var boundPort: Int = 0
    private var activeSenderLabel: String = ""

    override fun onCreate() {
        super.onCreate()
        startForegroundWithNotification("Ready to receive cast on Wi-Fi")

        deviceName = NsdServiceAdvertiser.defaultDeviceName()
        advertiser = NsdServiceAdvertiser(this)
        server = TcpCastServer(scope, deviceName)
        webrtc = WebRtcReceiverEngine(this) { width, height, fps ->
            val current = _state.value
            if (current is ReceiverState.Streaming) {
                _state.value = current.copy(
                    videoWidth = if (width > 0) width else current.videoWidth,
                    videoHeight = if (height > 0) height else current.videoHeight,
                    fps = if (fps > 0) fps else current.fps,
                )
            }
        }

        activeService = this
        pendingRenderer?.let { renderer ->
            webrtc.initRenderer(renderer)
            webrtc.attachRenderer(renderer)
        }

        server.start(this)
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
        advertiser.stop()
        server.stop()
        webrtc.release()
        scope.cancel()
        super.onDestroy()
    }

    override fun onServerStarted(port: Int) {
        boundPort = port
        val ip = LocalNetworkProvider.getLocalIpv4Address()
        val metrics = resources.displayMetrics
        advertiser.start(deviceName, port, metrics.widthPixels, metrics.heightPixels)
        updateState(
            ReceiverState.Standby(
                deviceName = deviceName,
                address = "$ip:$port",
                statusMessage = "Open Mamer Cast on your phone on the same Wi-Fi, then tap this TV or scan the QR code.",
                qrPayload = com.mamercast.protocol.CastQrPayload.encode(ip, port, deviceName),
            ),
        )
    }

    override fun onClientConnected(senderName: String, platform: String) {
        activeSenderLabel = "$senderName ($platform)"
        updateState(
            ReceiverState.Streaming(
                senderLabel = activeSenderLabel,
                videoWidth = 0,
                videoHeight = 0,
                fps = 0,
            ),
        )
        bringUiToFront()
    }

    override fun onVideoConfig(config: VideoConfigPayload) = Unit
    override fun onVideoFrame(data: ByteArray, ptsUs: Long, flags: Int) = Unit
    override fun onAudioConfig(config: AudioConfigPayload) = Unit
    override fun onAudioFrame(data: ByteArray, ptsUs: Long, flags: Int) = Unit
    override fun onFpsMeasured(fps: Int) = Unit

    override fun onControlMessage(control: ControlPayload) {
        when (control.action) {
            ControlPayload.ACTION_WEBRTC_OFFER -> {
                val sdp = control.sdp ?: return
                webrtc.handleOffer(
                    sdp = sdp,
                    onAnswerCreated = { answerSdp ->
                        server.sendControl(ControlPayload.webrtcAnswer(answerSdp))
                    },
                    onIceCandidateGenerated = { mid, index, cand ->
                        server.sendControl(ControlPayload.webrtcIce(mid, index, cand))
                    },
                )
            }
            ControlPayload.ACTION_WEBRTC_ICE -> {
                val mid = control.sdpMid ?: return
                val idx = control.sdpMLineIndex ?: return
                val cand = control.candidate ?: return
                webrtc.addRemoteIceCandidate(mid, idx, cand)
            }
        }
    }

    override fun onClientDisconnected(reason: String) {
        webrtc.closeSession()
        val ip = LocalNetworkProvider.getLocalIpv4Address()
        updateState(
            ReceiverState.Standby(
                deviceName = deviceName,
                address = "$ip:$boundPort",
                statusMessage = "$reason — Ready for next cast",
                qrPayload = com.mamercast.protocol.CastQrPayload.encode(ip, boundPort, deviceName),
            ),
        )
    }

    private fun updateState(newState: ReceiverState) {
        _state.value = newState
        val text = when (newState) {
            is ReceiverState.Standby -> "Ready on ${newState.address}"
            is ReceiverState.Streaming -> "Casting from ${newState.senderLabel}"
        }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(text))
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
            "Mamer Cast Hub Background Listener",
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
        private var pendingRenderer: SurfaceViewRenderer? = null

        @Volatile
        var isActivityForeground: Boolean = false

        private val _state = MutableStateFlow<ReceiverState>(
            ReceiverState.Standby(
                deviceName = NsdServiceAdvertiser.defaultDeviceName(),
                address = "Starting server...",
                statusMessage = "Initializing Mamer Cast Hub...",
            ),
        )
        val state: StateFlow<ReceiverState> = _state.asStateFlow()

        fun attachRenderer(renderer: SurfaceViewRenderer) {
            pendingRenderer = renderer
            activeService?.webrtc?.let { engine ->
                engine.initRenderer(renderer)
                engine.attachRenderer(renderer)
            }
        }

        fun detachRenderer(renderer: SurfaceViewRenderer) {
            if (pendingRenderer === renderer) {
                pendingRenderer = null
            }
            activeService?.webrtc?.detachRenderer(renderer)
        }
    }
}
