/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.transport

import android.annotation.TargetApi
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.microg.gms.nearby.sharing.protocol.QuickShareConstants
import org.microg.gms.nearby.sharing.protocol.QuickShareEndpointInfo
import org.microg.gms.nearby.sharing.protocol.QuickShareServiceName
import java.io.Closeable
import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Serialized Android NsdManager wrapper for Quick Share and Nearby Connections.
 *
 * Pre-API-34 NsdManager rejects concurrent resolveService calls with FAILURE_ALREADY_ACTIVE,
 * so resolution requests are strictly queued one at a time with a timeout guard.
 */
class NsdSharingTransport(
    context: Context,
    private val serviceType: String = QuickShareConstants.MDNS_SERVICE_TYPE
) : Closeable {

    data class DiscoveredService(
        val endpointId: String,
        val serviceName: String,
        val host: InetAddress,
        val port: Int,
        val endpointInfo: QuickShareEndpointInfo?,
        val rawEndpointInfo: ByteArray
    )

    interface DiscoveryListener {
        fun onServiceResolved(service: DiscoveredService)
        fun onServiceLost(serviceName: String, endpointId: String?)
    }

    private val nsdManager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val callbackExecutor = Executors.newSingleThreadExecutor()

    private val resolveLock = Any()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private val isResolving = AtomicBoolean(false)
    private var resolveTimeoutRunnable: Runnable? = null

    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var clientListener: DiscoveryListener? = null
    private var registeredServiceName: String? = null
    private val serviceInfoCallbacks = LinkedHashMap<String, Any>()

    fun startAdvertising(
        endpointId: String,
        port: Int,
        encodedEndpointInfoBase64: String,
        onRegistered: ((Boolean) -> Unit)? = null
    ) {
        stopAdvertising()
        val manager = nsdManager ?: run {
            onRegistered?.invoke(false)
            return
        }
        val serviceName = QuickShareServiceName.encode(endpointId)
        val info = NsdServiceInfo().apply {
            this.serviceName = serviceName
            this.serviceType = this@NsdSharingTransport.serviceType
            this.port = port
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                setAttributeCompat(this, "n", encodedEndpointInfoBase64)
            }
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                registeredServiceName = serviceInfo.serviceName
                onRegistered?.invoke(true)
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "NSD registration failed: $errorCode")
                onRegistered?.invoke(false)
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                registeredServiceName = null
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "NSD unregistration failed: $errorCode")
            }
        }
        registrationListener = listener
        try {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to call registerService", t)
            registrationListener = null
            onRegistered?.invoke(false)
        }
    }

    fun stopAdvertising() {
        val manager = nsdManager ?: return
        val listener = registrationListener ?: return
        registrationListener = null
        registeredServiceName = null
        try {
            manager.unregisterService(listener)
        } catch (t: Throwable) {
            Log.d(TAG, "unregisterService ignored: ${t.message}")
        }
    }

    fun startDiscovery(listener: DiscoveryListener): Boolean {
        stopDiscovery()
        val manager = nsdManager ?: return false
        clientListener = listener
        val discListener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "NSD startDiscovery failed: $errorCode")
                stopDiscovery()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "NSD stopDiscovery failed: $errorCode")
            }

            override fun onDiscoveryStarted(serviceType: String) {
                Log.d(TAG, "NSD discovery started for $serviceType")
            }

            override fun onDiscoveryStopped(serviceType: String) {
                Log.d(TAG, "NSD discovery stopped for $serviceType")
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                val foundName = serviceInfo.serviceName ?: return
                if (foundName == registeredServiceName) return
                enqueueResolve(serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val lostName = serviceInfo.serviceName ?: return
                val endpointId = QuickShareServiceName.decodeEndpointId(lostName)
                unregisterServiceInfoCallbackIfNeeded(lostName)
                clientListener?.onServiceLost(lostName, endpointId)
            }
        }
        discoveryListener = discListener
        return try {
            manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, discListener)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to call discoverServices", t)
            discoveryListener = null
            false
        }
    }

    fun stopDiscovery() {
        val manager = nsdManager
        val listener = discoveryListener
        discoveryListener = null
        clientListener = null
        synchronized(resolveLock) {
            resolveQueue.clear()
            resolveTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            resolveTimeoutRunnable = null
            isResolving.set(false)
        }
        if (manager != null) {
            unregisterAllServiceInfoCallbacks(manager)
            if (listener != null) {
                try {
                    manager.stopServiceDiscovery(listener)
                } catch (t: Throwable) {
                    Log.d(TAG, "stopServiceDiscovery ignored: ${t.message}")
                }
            }
        }
    }

    private fun enqueueResolve(serviceInfo: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT >= 34) {
            resolveWithServiceInfoCallback(serviceInfo)
            return
        }
        synchronized(resolveLock) {
            if (resolveQueue.none { it.serviceName == serviceInfo.serviceName }) {
                resolveQueue.addLast(serviceInfo)
            }
            if (!isResolving.get()) {
                pumpNextResolveLocked()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun pumpNextResolveLocked() {
        val manager = nsdManager ?: return
        val next = resolveQueue.removeFirstOrNull() ?: run {
            isResolving.set(false)
            return
        }
        isResolving.set(true)
        val timeout = Runnable {
            synchronized(resolveLock) {
                isResolving.set(false)
                pumpNextResolveLocked()
            }
        }
        resolveTimeoutRunnable = timeout
        mainHandler.postDelayed(timeout, RESOLVE_TIMEOUT_MS)

        try {
            manager.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    mainHandler.removeCallbacks(timeout)
                    Log.d(TAG, "resolveService failed for ${serviceInfo.serviceName}: $errorCode")
                    synchronized(resolveLock) {
                        isResolving.set(false)
                        pumpNextResolveLocked()
                    }
                }

                override fun onServiceResolved(resolved: NsdServiceInfo) {
                    mainHandler.removeCallbacks(timeout)
                    deliverResolved(resolved)
                    synchronized(resolveLock) {
                        isResolving.set(false)
                        pumpNextResolveLocked()
                    }
                }
            })
        } catch (t: Throwable) {
            mainHandler.removeCallbacks(timeout)
            Log.d(TAG, "resolveService exception: ${t.message}")
            isResolving.set(false)
            pumpNextResolveLocked()
        }
    }

    @TargetApi(34)
    private fun resolveWithServiceInfoCallback(serviceInfo: NsdServiceInfo) {
        val manager = nsdManager ?: return
        val name = serviceInfo.serviceName ?: return
        synchronized(serviceInfoCallbacks) {
            if (serviceInfoCallbacks.containsKey(name)) return
            val cb = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                    synchronized(serviceInfoCallbacks) { serviceInfoCallbacks.remove(name) }
                }

                override fun onServiceUpdated(updatedInfo: NsdServiceInfo) {
                    deliverResolved(updatedInfo)
                    // One-shot resolve avoids exhausting NsdManager callback slots on Android 14+.
                    unregisterServiceInfoCallbackIfNeeded(name)
                }

                override fun onServiceLost() {
                    val endpointId = QuickShareServiceName.decodeEndpointId(name)
                    clientListener?.onServiceLost(name, endpointId)
                    unregisterServiceInfoCallbackIfNeeded(name)
                }

                override fun onServiceInfoCallbackUnregistered() {
                    synchronized(serviceInfoCallbacks) { serviceInfoCallbacks.remove(name) }
                }
            }
            serviceInfoCallbacks[name] = cb
            try {
                manager.registerServiceInfoCallback(serviceInfo, callbackExecutor, cb)
            } catch (t: Throwable) {
                serviceInfoCallbacks.remove(name)
                Log.w(TAG, "registerServiceInfoCallback failed: ${t.message}")
            }
        }
    }

    @TargetApi(34)
    private fun unregisterServiceInfoCallbackIfNeeded(name: String) {
        if (Build.VERSION.SDK_INT < 34) return
        val manager = nsdManager ?: return
        val cb = synchronized(serviceInfoCallbacks) { serviceInfoCallbacks.remove(name) } as? NsdManager.ServiceInfoCallback
            ?: return
        runCatching { manager.unregisterServiceInfoCallback(cb) }
    }

    @TargetApi(34)
    private fun unregisterAllServiceInfoCallbacks(manager: NsdManager) {
        if (Build.VERSION.SDK_INT < 34) return
        val callbacks = synchronized(serviceInfoCallbacks) {
            val copy = serviceInfoCallbacks.values.toList()
            serviceInfoCallbacks.clear()
            copy
        }
        for (cb in callbacks) {
            (cb as? NsdManager.ServiceInfoCallback)?.let {
                runCatching { manager.unregisterServiceInfoCallback(it) }
            }
        }
    }

    private fun deliverResolved(resolved: NsdServiceInfo) {
        val serviceName = resolved.serviceName ?: return
        if (serviceName == registeredServiceName) return
        val host = extractHostAddress(resolved) ?: return
        val port = resolved.port
        if (port <= 0) return

        val endpointId = QuickShareServiceName.decodeEndpointId(serviceName)
            ?: serviceName.takeLast(4).padStart(4, '0')
        val txtBytes = extractEndpointInfoAttribute(resolved)
        val txtStr = txtBytes?.let { String(it, StandardCharsets.UTF_8) }
        val decodedEndpoint = txtStr?.let(QuickShareEndpointInfo::decodeBase64Url)
        val rawInfo = decodedEndpoint?.encode() ?: txtBytes ?: ByteArray(0)

        clientListener?.onServiceResolved(
            DiscoveredService(
                endpointId = endpointId,
                serviceName = serviceName,
                host = host,
                port = port,
                endpointInfo = decodedEndpoint,
                rawEndpointInfo = rawInfo
            )
        )
    }

    @TargetApi(21)
    private fun setAttributeCompat(info: NsdServiceInfo, key: String, value: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            info.setAttribute(key, value)
        }
    }

    @TargetApi(21)
    private fun extractEndpointInfoAttribute(info: NsdServiceInfo): ByteArray? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return null
        return info.attributes?.get("n")
    }

    @Suppress("DEPRECATION")
    private fun extractHostAddress(info: NsdServiceInfo): InetAddress? {
        if (Build.VERSION.SDK_INT >= 34) {
            return extractHostAddressApi34(info) ?: info.host
        }
        return info.host
    }

    @TargetApi(34)
    private fun extractHostAddressApi34(info: NsdServiceInfo): InetAddress? {
        return info.hostAddresses.firstOrNull { !it.isLinkLocalAddress }
            ?: info.hostAddresses.firstOrNull()
    }

    override fun close() {
        stopAdvertising()
        stopDiscovery()
        callbackExecutor.shutdownNow()
    }

    companion object {
        private const val TAG = "NsdSharingTransport"
        private const val RESOLVE_TIMEOUT_MS = 6000L

        /**
         * Derives the standard Nearby Connections mDNS service type (`_<6-char-hex-hash>._tcp.`)
         * from an arbitrary application serviceId.
         */
        fun serviceTypeForServiceId(serviceId: String): String {
            if (serviceId == QuickShareConstants.SERVICE_ID) {
                return QuickShareConstants.MDNS_SERVICE_TYPE
            }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(serviceId.toByteArray(StandardCharsets.UTF_8))
            val hex = StringBuilder(12)
            for (i in 0 until 6) {
                hex.append(String.format("%02X", digest[i].toInt() and 0xFF))
            }
            return "_$hex._tcp."
        }
    }
}
