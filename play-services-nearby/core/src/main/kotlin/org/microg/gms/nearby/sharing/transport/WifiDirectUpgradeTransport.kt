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
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiNetworkSpecifier
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build.VERSION.SDK_INT
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import org.microg.gms.nearby.sharing.protocol.HostedUpgradeMedium
import org.microg.gms.nearby.sharing.protocol.PhysicalEndpointChannel
import org.microg.gms.nearby.sharing.proto.BandwidthUpgradeNegotiationFrame.UpgradePathInfo
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class WifiDirectUpgradeTransport(
    private val context: Context,
) {
    private val p2pManager: WifiP2pManager? =
        context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val connectivityManager: ConnectivityManager? =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    fun isSupported(): Boolean =
        p2pManager != null &&
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT) &&
                QuickSharePermissions.hasNearbyWifiPermission(context)

    @SuppressLint("MissingPermission")
    fun hostUpgradeGroup(timeoutMillis: Long = 10_000L): HostedUpgradeMedium? {
        if (!isSupported()) return null
        val mgr = p2pManager ?: return null
        val channel = mgr.initialize(context, Looper.getMainLooper(), null) ?: return null

        val createLatch = CountDownLatch(1)
        var createOk = false
        val createListener = object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                createOk = true
                createLatch.countDown()
            }

            override fun onFailure(reason: Int) {
                Log.v(TAG, "WifiP2p createGroup failed: $reason")
                createLatch.countDown()
            }
        }

        if (SDK_INT >= 29) {
            val ssid = "DIRECT-" + randomAlphaNum(2) + "-QuickShare"
            val pass = randomAlphaNum(12)
            val cfg = WifiP2pConfig.Builder()
                .setNetworkName(ssid)
                .setPassphrase(pass)
                .setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
                .build()
            mgr.createGroup(channel, cfg, createListener)
        } else {
            mgr.createGroup(channel, createListener)
        }

        createLatch.await(timeoutMillis, TimeUnit.MILLISECONDS)
        if (!createOk) {
            closeChannelCompat(channel)
            return null
        }

        // Poll group + connection info briefly until GO IP & passphrase are populated
        var group: WifiP2pGroup? = null
        var info: WifiP2pInfo? = null
        val deadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline) {
            val gRef = AtomicReference<WifiP2pGroup?>()
            val iRef = AtomicReference<WifiP2pInfo?>()
            val l1 = CountDownLatch(1)
            val l2 = CountDownLatch(1)
            mgr.requestGroupInfo(channel) { g ->
                gRef.set(g)
                l1.countDown()
            }
            mgr.requestConnectionInfo(channel) { i ->
                iRef.set(i)
                l2.countDown()
            }
            l1.await(1_500, TimeUnit.MILLISECONDS)
            l2.await(1_500, TimeUnit.MILLISECONDS)
            group = gRef.get()
            info = iRef.get()
            if (group != null && !group.networkName.isNullOrBlank() &&
                !group.passphrase.isNullOrBlank() && info?.groupOwnerAddress != null
            ) {
                break
            }
            Thread.sleep(150L)
        }

        val finalGroup = group
        val goAddress = info?.groupOwnerAddress
        if (finalGroup == null || goAddress == null ||
            finalGroup.networkName.isNullOrBlank() || finalGroup.passphrase.isNullOrBlank()
        ) {
            runCatching { mgr.removeGroup(channel, null) }
            closeChannelCompat(channel)
            return null
        }

        val server = try {
            ServerSocket(0, 1, goAddress)
        } catch (_: Exception) {
            ServerSocket(0)
        }

        val cleanup = Closeable {
            runCatching { server.close() }
            runCatching { mgr.removeGroup(channel, null) }
            closeChannelCompat(channel)
        }

        val frequency = if (SDK_INT >= 29) getGroupFrequencyApi29(finalGroup) else -1
        val gatewayIp = goAddress.hostAddress ?: "192.168.49.1"

        val pathInfo = UpgradePathInfo(
            medium = UpgradePathInfo.Medium.WIFI_DIRECT,
            wifi_direct_credentials = UpgradePathInfo.WifiDirectCredentials(
                ssid = finalGroup.networkName,
                password = finalGroup.passphrase,
                port = server.localPort,
                frequency = frequency,
                gateway = gatewayIp,
            ),
            wifi_hotspot_credentials = UpgradePathInfo.WifiHotspotCredentials(
                ssid = finalGroup.networkName,
                password = finalGroup.passphrase,
                port = server.localPort,
                gateway = gatewayIp,
                frequency = frequency,
            ),
            supports_client_introduction_ack = true,
        )

        return HostedUpgradeMedium(
            upgradePathInfo = pathInfo,
            acceptIncomingClient = { acceptTimeoutMs ->
                server.soTimeout = acceptTimeoutMs
                val sock = server.accept()
                sock.tcpNoDelay = true
                PhysicalEndpointChannel.fromSocket("WIFI_DIRECT", sock, cleanup)
            },
            cleanup = cleanup,
        )
    }

    fun connectToHostedGroup(
        ssid: String,
        password: String,
        gateway: String,
        port: Int,
        timeoutMillis: Int,
    ): PhysicalEndpointChannel {
        if (SDK_INT >= 29) {
            return connectViaWifiP2pOrSpecifierApi29(ssid, password, gateway, port, timeoutMillis)
        }
        return connectLegacyWifi(ssid, password, gateway, port, timeoutMillis)
    }

    @SuppressLint("MissingPermission")
    @RequiresApi(29)
    private fun connectViaWifiP2pOrSpecifierApi29(
        ssid: String,
        password: String,
        gateway: String,
        port: Int,
        timeoutMillis: Int,
    ): PhysicalEndpointChannel {
        val mgr = p2pManager
        if (mgr != null && QuickSharePermissions.hasNearbyWifiPermission(context)) {
            val ch = mgr.initialize(context, Looper.getMainLooper(), null)
            if (ch != null) {
                val latch = CountDownLatch(1)
                var ok = false
                val cfg = WifiP2pConfig.Builder()
                    .setNetworkName(ssid)
                    .setPassphrase(password)
                    .build()
                mgr.connect(ch, cfg, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        ok = true
                        latch.countDown()
                    }

                    override fun onFailure(reason: Int) {
                        latch.countDown()
                    }
                })
                latch.await((timeoutMillis / 2).toLong().coerceAtLeast(3_000L), TimeUnit.MILLISECONDS)
                if (ok) {
                    val deadline = System.currentTimeMillis() + (timeoutMillis / 2).toLong().coerceAtLeast(4_000L)
                    while (System.currentTimeMillis() < deadline) {
                        try {
                            val sock = Socket()
                            sock.tcpNoDelay = true
                            sock.connect(InetSocketAddress(gateway, port), 2_000)
                            return PhysicalEndpointChannel.fromSocket(
                                "WIFI_DIRECT",
                                sock,
                                Closeable {
                                    runCatching { mgr.removeGroup(ch, null) }
                                    closeChannelCompat(ch)
                                }
                            )
                        } catch (_: IOException) {
                            Thread.sleep(200L)
                        }
                    }
                }
                runCatching { mgr.cancelConnect(ch, null) }
                closeChannelCompat(ch)
            }
        }

        // Fallback to WifiNetworkSpecifier (works seamlessly for both WIFI_HOTSPOT and autonomous GO SSIDs)
        val cm = connectivityManager ?: throw IOException("ConnectivityManager unavailable")
        val specifier = WifiNetworkSpecifier.Builder()
            .setSsid(ssid)
            .setWpa2Passphrase(password)
            .build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        val netRef = AtomicReference<Network?>()
        val latch = CountDownLatch(1)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                netRef.set(network)
                latch.countDown()
            }

            override fun onUnavailable() {
                latch.countDown()
            }
        }
        cm.requestNetwork(request, callback, timeoutMillis)
        latch.await(timeoutMillis.toLong(), TimeUnit.MILLISECONDS)
        val network = netRef.get() ?: run {
            runCatching { cm.unregisterNetworkCallback(callback) }
            throw IOException("Timed out connecting to Wi-Fi upgrade SSID $ssid")
        }

        try {
            val socket = network.socketFactory.createSocket()
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(gateway, port), timeoutMillis)
            return PhysicalEndpointChannel.fromSocket(
                "WIFI_DIRECT",
                socket,
                Closeable { runCatching { cm.unregisterNetworkCallback(callback) } }
            )
        } catch (e: Exception) {
            runCatching { cm.unregisterNetworkCallback(callback) }
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun connectLegacyWifi(
        ssid: String,
        password: String,
        gateway: String,
        port: Int,
        timeoutMillis: Int,
    ): PhysicalEndpointChannel {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
            ?: throw IOException("WifiManager unavailable")
        val conf = WifiConfiguration().apply {
            SSID = "\"$ssid\""
            preSharedKey = "\"$password\""
        }
        val netId = wm.addNetwork(conf)
        if (netId != -1) {
            wm.enableNetwork(netId, true)
        }
        val deadline = System.currentTimeMillis() + timeoutMillis
        var lastError: IOException? = null
        while (System.currentTimeMillis() < deadline) {
            try {
                val sock = Socket()
                sock.tcpNoDelay = true
                sock.connect(InetSocketAddress(gateway, port), 2_000)
                return PhysicalEndpointChannel.fromSocket(
                    "WIFI_DIRECT",
                    sock,
                    Closeable {
                        if (netId != -1) runCatching { wm.removeNetwork(netId) }
                    }
                )
            } catch (e: IOException) {
                lastError = e
                Thread.sleep(250L)
            }
        }
        if (netId != -1) runCatching { wm.removeNetwork(netId) }
        throw lastError ?: IOException("Failed to connect to legacy Wi-Fi Direct gateway $gateway:$port")
    }

    private fun closeChannelCompat(channel: WifiP2pManager.Channel) {
        if (SDK_INT >= 27) {
            runCatching { channel.close() }
        }
    }

    companion object {
        private const val TAG = "QuickShareWifiDirect"
        private const val ALPHANUM = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val random = SecureRandom()

        @RequiresApi(29)
        private fun getGroupFrequencyApi29(group: WifiP2pGroup): Int = group.frequency

        private fun randomAlphaNum(len: Int): String {
            val out = CharArray(len)
            for (i in 0 until len) {
                out[i] = ALPHANUM[random.nextInt(ALPHANUM.length)]
            }
            return String(out)
        }
    }
}
