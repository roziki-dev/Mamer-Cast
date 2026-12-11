package com.mamercast.sender.data.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.mamercast.protocol.ProtocolConstants
import com.mamercast.sender.domain.model.DiscoveredTv
import com.mamercast.sender.domain.port.TvDiscoverySource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

class NsdTvDiscovery(context: Context) : TvDiscoverySource {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val _devices = MutableStateFlow<List<DiscoveredTv>>(emptyList())
    override val devices: StateFlow<List<DiscoveredTv>> = _devices.asStateFlow()

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val resolveQueue = ConcurrentLinkedQueue<NsdServiceInfo>()
    private val isResolving = AtomicBoolean(false)

    override fun start() {
        stop()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                Log.i(TAG, "mDNS discovery started for $regType")
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceType.contains("_mamercast._tcp")) {
                    resolveQueue.offer(service)
                    resolveNext()
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                _devices.value = _devices.value.filterNot { it.serviceName == service.serviceName }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                Log.i(TAG, "mDNS discovery stopped")
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.e(TAG, "Start discovery failed: $errorCode")
                stop()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "Stop discovery failed: $errorCode")
            }
        }

        discoveryListener = listener
        nsdManager.discoverServices(
            ProtocolConstants.MDNS_SERVICE_TYPE,
            NsdManager.PROTOCOL_DNS_SD,
            listener,
        )
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (!isResolving.compareAndSet(false, true)) return
        val next = resolveQueue.poll()
        if (next == null) {
            isResolving.set(false)
            return
        }

        nsdManager.resolveService(
            next,
            object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "Resolve failed for ${serviceInfo.serviceName}: $errorCode")
                    isResolving.set(false)
                    resolveNext()
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val host = serviceInfo.host?.hostAddress
                    val port = serviceInfo.port
                    if (!host.isNullOrBlank() && port > 0) {
                        val tv = DiscoveredTv(serviceInfo.serviceName, host, port)
                        val updated = _devices.value
                            .filterNot { it.serviceName == tv.serviceName } + tv
                        _devices.value = updated.sortedBy { it.serviceName }
                    }
                    isResolving.set(false)
                    resolveNext()
                }
            },
        )
    }

    override fun stop() {
        val listener = discoveryListener ?: return
        discoveryListener = null
        resolveQueue.clear()
        isResolving.set(false)
        runCatching { nsdManager.stopServiceDiscovery(listener) }
    }

    companion object {
        private const val TAG = "NsdTvDiscovery"
    }
}
