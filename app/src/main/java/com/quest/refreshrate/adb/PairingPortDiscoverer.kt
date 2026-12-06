package com.quest.refreshrate.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.util.concurrent.Executors

/**
 * Discovers Android 11+ Wireless Debugging pairing port (_adb-tls-pairing._tcp)
 * via local mDNS so users only have to enter the 6-digit pairing code.
 */
class PairingPortDiscoverer(
    context: Context,
    private val onPortFound: (host: String, port: Int) -> Unit,
    private val onPortLost: () -> Unit = {}
) {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val executor = Executors.newSingleThreadExecutor()
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var isDiscovering = false

    fun start() {
        val manager = nsdManager ?: return
        if (isDiscovering) return

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                isDiscovering = true
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType.contains("_adb-tls-pairing")) {
                    resolveService(manager, serviceInfo)
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType.contains("_adb-tls-pairing")) {
                    onPortLost()
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                isDiscovering = false
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                isDiscovering = false
                try {
                    manager.stopServiceDiscovery(this)
                } catch (_: Exception) {
                }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                isDiscovering = false
            }
        }

        discoveryListener = listener
        try {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {
            isDiscovering = false
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveService(manager: NsdManager, serviceInfo: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                manager.registerServiceInfoCallback(
                    serviceInfo,
                    executor,
                    object : NsdManager.ServiceInfoCallback {
                        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {}
                        override fun onServiceUpdated(updated: NsdServiceInfo) {
                            val host = updated.hostAddresses.firstOrNull()?.hostAddress ?: "127.0.0.1"
                            if (updated.port > 0) {
                                onPortFound(host, updated.port)
                            }
                            try {
                                manager.unregisterServiceInfoCallback(this)
                            } catch (_: Exception) {
                            }
                        }
                        override fun onServiceLost() {
                            onPortLost()
                        }
                        override fun onServiceInfoCallbackUnregistered() {}
                    }
                )
                return
            } catch (_: Exception) {
            }
        }

        try {
            manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceResolved(resolved: NsdServiceInfo) {
                    val host = resolved.host?.hostAddress ?: "127.0.0.1"
                    if (resolved.port > 0) {
                        onPortFound(host, resolved.port)
                    }
                }
            })
        } catch (_: Exception) {
        }
    }

    fun stop() {
        val manager = nsdManager ?: return
        val listener = discoveryListener ?: return
        discoveryListener = null
        if (isDiscovering) {
            try {
                manager.stopServiceDiscovery(listener)
            } catch (_: Exception) {
            }
            isDiscovering = false
        }
    }

    companion object {
        private const val SERVICE_TYPE = "_adb-tls-pairing._tcp."
    }
}
