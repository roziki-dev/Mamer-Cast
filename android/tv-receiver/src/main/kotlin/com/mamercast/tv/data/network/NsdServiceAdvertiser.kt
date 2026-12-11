package com.mamercast.tv.data.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import com.mamercast.protocol.ProtocolConstants
import com.mamercast.tv.domain.port.ServiceAdvertiser

class NsdServiceAdvertiser(context: Context) : ServiceAdvertiser {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var registrationListener: NsdManager.RegistrationListener? = null

    override fun start(serviceName: String, port: Int, width: Int, height: Int) {
        stop()

        val serviceInfo = NsdServiceInfo().apply {
            this.serviceName = serviceName
            this.serviceType = ProtocolConstants.MDNS_SERVICE_TYPE
            this.port = port
            setAttribute("v", ProtocolConstants.PROTOCOL_VERSION.toString())
            setAttribute("name", serviceName)
            setAttribute("codecs", "${ProtocolConstants.CODEC_H264},${ProtocolConstants.CODEC_HEVC}")
            setAttribute("w", width.toString())
            setAttribute("h", height.toString())
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                Log.i(TAG, "mDNS registered: ${info.serviceName}:$port")
            }

            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                Log.e(TAG, "mDNS registration failed: code=$errorCode")
            }

            override fun onServiceUnregistered(info: NsdServiceInfo) {
                Log.i(TAG, "mDNS unregistered: ${info.serviceName}")
            }

            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "mDNS unregistration failed: code=$errorCode")
            }
        }

        registrationListener = listener
        nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    override fun stop() {
        val listener = registrationListener ?: return
        registrationListener = null
        runCatching { nsdManager.unregisterService(listener) }
    }

    companion object {
        private const val TAG = "NsdServiceAdvertiser"

        fun defaultDeviceName(): String {
            val model = Build.MODEL.orEmpty().trim()
            return if (model.isNotEmpty()) "MamerCast-$model" else "MamerCast-TV"
        }
    }
}
