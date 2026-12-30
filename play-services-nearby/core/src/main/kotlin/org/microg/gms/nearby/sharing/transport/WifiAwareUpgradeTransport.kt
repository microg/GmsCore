/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.transport

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.aware.AttachCallback
import android.net.wifi.aware.DiscoverySession
import android.net.wifi.aware.DiscoverySessionCallback
import android.net.wifi.aware.PeerHandle
import android.net.wifi.aware.PublishConfig
import android.net.wifi.aware.PublishDiscoverySession
import android.net.wifi.aware.SubscribeConfig
import android.net.wifi.aware.SubscribeDiscoverySession
import android.net.wifi.aware.WifiAwareManager
import android.net.wifi.aware.WifiAwareNetworkInfo
import android.net.wifi.aware.WifiAwareNetworkSpecifier
import android.net.wifi.aware.WifiAwareSession
import android.os.Build.VERSION.SDK_INT
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import androidx.annotation.RequiresApi
import okio.ByteString.Companion.toByteString
import org.microg.gms.nearby.sharing.protocol.HostedUpgradeMedium
import org.microg.gms.nearby.sharing.protocol.PhysicalEndpointChannel
import org.microg.gms.nearby.sharing.protocol.QuickShareConstants
import org.microg.gms.nearby.sharing.proto.BandwidthUpgradeNegotiationFrame.UpgradePathInfo
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Android 10+ (API 29+) Wi-Fi Aware (Neighbor Awareness Networking / NAN) high-speed peer-to-peer
 * transport for Quick Share Bandwidth Upgrade (`_8E70C42FBA2B._tcp`). Works completely offline
 * without requiring an access point or tearing down existing station Wi-Fi connections.
 */
class WifiAwareUpgradeTransport(
    private val context: Context,
) {
    fun isSupported(): Boolean {
        if (SDK_INT < 29) return false
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE)) return false
        if (!QuickSharePermissions.hasNearbyWifiPermission(context)) return false
        return isAvailableApi29()
    }

    fun hostUpgradeSession(timeoutMillis: Long = 10_000L): HostedUpgradeMedium? {
        if (!isSupported() || SDK_INT < 29) return null
        return hostUpgradeSessionApi29(timeoutMillis)
    }

    fun connectToHostedSession(
        credentials: UpgradePathInfo.WifiAwareCredentials,
        timeoutMillis: Int = 12_000,
    ): PhysicalEndpointChannel {
        if (SDK_INT < 29) throw IOException("Wi-Fi Aware requires Android 10 (API 29)+")
        return connectToHostedSessionApi29(credentials, timeoutMillis)
    }

    @RequiresApi(29)
    private fun isAvailableApi29(): Boolean {
        val mgr = context.getSystemService(Context.WIFI_AWARE_SERVICE) as? WifiAwareManager ?: return false
        return mgr.isAvailable
    }

    @SuppressLint("MissingPermission")
    @RequiresApi(29)
    private fun hostUpgradeSessionApi29(timeoutMillis: Long): HostedUpgradeMedium? {
        val mgr = context.getSystemService(Context.WIFI_AWARE_SERVICE) as? WifiAwareManager ?: return null
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null

        val thread = HandlerThread("microg-quickshare-nan-host").apply { start() }
        val handler = Handler(thread.looper)

        val sessionRef = AtomicReference<WifiAwareSession?>()
        val attachLatch = CountDownLatch(1)
        mgr.attach(object : AttachCallback() {
            override fun onAttached(session: WifiAwareSession) {
                sessionRef.set(session)
                attachLatch.countDown()
            }

            override fun onAttachFailed() {
                attachLatch.countDown()
            }
        }, handler)
        attachLatch.await(4_000L, TimeUnit.MILLISECONDS)
        val awareSession = sessionRef.get() ?: run {
            thread.quitSafely()
            return null
        }

        val serviceInfoToken = ByteArray(8).also { random.nextBytes(it) }
        val passphrase = randomPassphrase(12)
        val serverSocket = ServerSocket(0)

        val pubRef = AtomicReference<PublishDiscoverySession?>()
        val peerRef = AtomicReference<PeerHandle?>()
        val pubLatch = CountDownLatch(1)
        val peerMessageLatch = CountDownLatch(1)

        val publishConfig = PublishConfig.Builder()
            .setServiceName(QuickShareConstants.WIFI_AWARE_UPGRADE_SERVICE_NAME)
            .setServiceSpecificInfo(serviceInfoToken)
            .setPublishType(PublishConfig.PUBLISH_TYPE_UNSOLICITED)
            .build()

        awareSession.publish(publishConfig, object : DiscoverySessionCallback() {
            override fun onPublishStarted(session: PublishDiscoverySession) {
                pubRef.set(session)
                pubLatch.countDown()
            }

            override fun onSessionConfigFailed() {
                pubLatch.countDown()
            }

            override fun onMessageReceived(peerHandle: PeerHandle, message: ByteArray) {
                if (peerRef.compareAndSet(null, peerHandle)) {
                    peerMessageLatch.countDown()
                }
            }
        }, handler)

        pubLatch.await(4_000L, TimeUnit.MILLISECONDS)
        val pubSession = pubRef.get() ?: run {
            runCatching { serverSocket.close() }
            runCatching { awareSession.close() }
            thread.quitSafely()
            return null
        }

        var networkCallback: ConnectivityManager.NetworkCallback? = null

        val cleanup = Closeable {
            networkCallback?.let { cb -> runCatching { cm.unregisterNetworkCallback(cb) } }
            closeDiscoverySession(pubSession)
            runCatching { serverSocket.close() }
            runCatching { awareSession.close() }
            runCatching { thread.quitSafely() }
        }

        val pathInfo = UpgradePathInfo(
            medium = UpgradePathInfo.Medium.WIFI_AWARE,
            wifi_aware_credentials = UpgradePathInfo.WifiAwareCredentials(
                service_id = QuickShareConstants.WIFI_AWARE_UPGRADE_SERVICE_NAME,
                service_info = serviceInfoToken.toByteString(),
                password = passphrase,
            ),
            supports_client_introduction_ack = true,
        )

        return HostedUpgradeMedium(
            upgradePathInfo = pathInfo,
            acceptIncomingClient = { acceptTimeoutMs ->
                if (!peerMessageLatch.await(acceptTimeoutMs.toLong(), TimeUnit.MILLISECONDS)) {
                    throw IOException("Timed out waiting for Wi-Fi Aware subscriber trigger message")
                }
                val peer = peerRef.get() ?: throw IOException("Missing Wi-Fi Aware PeerHandle")
                val specifier = WifiAwareNetworkSpecifier.Builder(pubSession, peer)
                    .setPskPassphrase(passphrase)
                    .setPort(serverSocket.localPort)
                    .build()
                val req = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI_AWARE)
                    .setNetworkSpecifier(specifier)
                    .build()

                val netLatch = CountDownLatch(1)
                var netReady = false
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        netReady = true
                        netLatch.countDown()
                    }

                    override fun onUnavailable() {
                        netLatch.countDown()
                    }
                }
                networkCallback = cb
                cm.requestNetwork(req, cb, handler, acceptTimeoutMs)
                netLatch.await(acceptTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
                if (!netReady) {
                    throw IOException("Wi-Fi Aware responder data-path unavailable")
                }

                serverSocket.soTimeout = acceptTimeoutMs
                val sock = serverSocket.accept()
                sock.tcpNoDelay = true
                PhysicalEndpointChannel.fromSocket("WIFI_AWARE", sock, cleanup)
            },
            cleanup = cleanup,
        )
    }

    @SuppressLint("MissingPermission")
    @RequiresApi(29)
    private fun connectToHostedSessionApi29(
        credentials: UpgradePathInfo.WifiAwareCredentials,
        timeoutMillis: Int,
    ): PhysicalEndpointChannel {
        val mgr = context.getSystemService(Context.WIFI_AWARE_SERVICE) as? WifiAwareManager
            ?: throw IOException("WifiAwareManager unavailable")
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: throw IOException("ConnectivityManager unavailable")

        val serviceName = credentials.service_id?.takeIf { it.isNotBlank() }
            ?: QuickShareConstants.WIFI_AWARE_UPGRADE_SERVICE_NAME
        val expectedInfo = credentials.service_info?.toByteArray()
        val passphrase = credentials.password ?: throw IOException("Missing Wi-Fi Aware passphrase")

        val thread = HandlerThread("microg-quickshare-nan-client").apply { start() }
        val handler = Handler(thread.looper)

        val sessionRef = AtomicReference<WifiAwareSession?>()
        val attachLatch = CountDownLatch(1)
        mgr.attach(object : AttachCallback() {
            override fun onAttached(session: WifiAwareSession) {
                sessionRef.set(session)
                attachLatch.countDown()
            }

            override fun onAttachFailed() {
                attachLatch.countDown()
            }
        }, handler)
        attachLatch.await(4_000L, TimeUnit.MILLISECONDS)
        val awareSession = sessionRef.get() ?: run {
            thread.quitSafely()
            throw IOException("Failed to attach WifiAwareSession")
        }

        val subRef = AtomicReference<SubscribeDiscoverySession?>()
        val peerRef = AtomicReference<PeerHandle?>()
        val matchLatch = CountDownLatch(1)

        val subConfig = SubscribeConfig.Builder()
            .setServiceName(serviceName)
            .apply {
                if (expectedInfo != null && expectedInfo.isNotEmpty()) {
                    setServiceSpecificInfo(expectedInfo)
                }
            }
            .setSubscribeType(SubscribeConfig.SUBSCRIBE_TYPE_PASSIVE)
            .build()

        awareSession.subscribe(subConfig, object : DiscoverySessionCallback() {
            override fun onSubscribeStarted(session: SubscribeDiscoverySession) {
                subRef.set(session)
            }

            override fun onServiceDiscovered(
                peerHandle: PeerHandle,
                serviceSpecificInfo: ByteArray?,
                matchFilter: MutableList<ByteArray>?,
            ) {
                if (expectedInfo != null && expectedInfo.isNotEmpty() &&
                    (serviceSpecificInfo == null || !expectedInfo.contentEquals(serviceSpecificInfo))
                ) {
                    return
                }
                if (peerRef.compareAndSet(null, peerHandle)) {
                    subRef.get()?.sendMessage(peerHandle, 1, byteArrayOf(0x01))
                    matchLatch.countDown()
                }
            }
        }, handler)

        if (!matchLatch.await(timeoutMillis.toLong(), TimeUnit.MILLISECONDS)) {
            closeDiscoverySession(subRef.get())
            runCatching { awareSession.close() }
            thread.quitSafely()
            throw IOException("Timed out discovering Wi-Fi Aware publisher $serviceName")
        }

        val subSession = subRef.get()!!
        val peer = peerRef.get()!!
        val specifier = WifiAwareNetworkSpecifier.Builder(subSession, peer)
            .setPskPassphrase(passphrase)
            .build()
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI_AWARE)
            .setNetworkSpecifier(specifier)
            .build()

        val netRef = AtomicReference<Network?>()
        val infoRef = AtomicReference<WifiAwareNetworkInfo?>()
        val netLatch = CountDownLatch(1)
        val netCb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                val peerAwareInfo = networkCapabilities.transportInfo as? WifiAwareNetworkInfo ?: return
                if (peerAwareInfo.peerIpv6Addr != null && peerAwareInfo.port > 0) {
                    netRef.set(network)
                    infoRef.set(peerAwareInfo)
                    netLatch.countDown()
                }
            }

            override fun onUnavailable() {
                netLatch.countDown()
            }
        }
        cm.requestNetwork(req, netCb, handler, timeoutMillis)
        netLatch.await(timeoutMillis.toLong(), TimeUnit.MILLISECONDS)

        val network = netRef.get()
        val peerInfo = infoRef.get()
        if (network == null || peerInfo?.peerIpv6Addr == null || peerInfo.port <= 0) {
            runCatching { cm.unregisterNetworkCallback(netCb) }
            closeDiscoverySession(subSession)
            runCatching { awareSession.close() }
            thread.quitSafely()
            throw IOException("Failed to bring up Wi-Fi Aware NAN data-path")
        }

        val cleanup = Closeable {
            runCatching { cm.unregisterNetworkCallback(netCb) }
            closeDiscoverySession(subSession)
            runCatching { awareSession.close() }
            runCatching { thread.quitSafely() }
        }

        try {
            val socket = network.socketFactory.createSocket()
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(peerInfo.peerIpv6Addr, peerInfo.port), timeoutMillis)
            return PhysicalEndpointChannel.fromSocket("WIFI_AWARE", socket, cleanup)
        } catch (e: Exception) {
            Log.w(TAG, "Failed connecting over Wi-Fi Aware IPv6 socket", e)
            cleanup.close()
            throw e
        }
    }

    @RequiresApi(26)
    private fun closeDiscoverySession(session: DiscoverySession?) {
        runCatching { session?.close() }
    }

    companion object {
        private const val TAG = "QuickShareWifiAware"
        private const val CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        private val random = SecureRandom()

        private fun randomPassphrase(len: Int): String {
            val out = CharArray(len)
            for (i in 0 until len) {
                out[i] = CHARS[random.nextInt(CHARS.length)]
            }
            return String(out)
        }
    }
}
