/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.transport

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build.VERSION.SDK_INT
import android.util.Log
import androidx.annotation.RequiresApi
import org.microg.gms.nearby.sharing.protocol.EndpointInfo
import org.microg.gms.nearby.sharing.protocol.HostedUpgradeMedium
import org.microg.gms.nearby.sharing.protocol.PhysicalEndpointChannel
import org.microg.gms.nearby.sharing.protocol.QuickShareConstants
import org.microg.gms.nearby.sharing.protocol.TransportAdvertisementCodec
import org.microg.gms.nearby.sharing.proto.BandwidthUpgradeNegotiationFrame.UpgradePathInfo
import okio.ByteString.Companion.toByteString
import java.io.Closeable
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

data class LanDiscoveredEndpoint(
    val endpointId: String,
    val endpointInfo: EndpointInfo?,
    val host: InetAddress,
    val port: Int,
)

class LanMdnsTransport(
    private val context: Context,
) {
    private val nsdManager: NsdManager? =
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager: WifiManager? =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private val acceptExecutor: ExecutorService = Executors.newCachedThreadPool()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var registrationListener: NsdManager.RegistrationListener? = null

    @Volatile
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    @Volatile
    private var multicastLock: WifiManager.MulticastLock? = null

    fun startAdvertising(
        endpointId: String,
        endpointInfo: EndpointInfo,
        onIncomingConnection: (PhysicalEndpointChannel) -> Unit,
    ): Boolean {
        stopAdvertising()
        val nsd = nsdManager ?: return false
        return try {
            val server = ServerSocket(0)
            serverSocket = server
            val port = server.localPort

            acceptExecutor.execute {
                while (!server.isClosed) {
                    val client = try {
                        server.accept()
                    } catch (_: IOException) {
                        break
                    }
                    client.tcpNoDelay = true
                    acceptExecutor.execute {
                        onIncomingConnection(PhysicalEndpointChannel.fromSocket("WIFI_LAN", client))
                    }
                }
            }

            val serviceInfo = NsdServiceInfo().apply {
                serviceName = TransportAdvertisementCodec.encodeMdnsInstanceName(endpointId)
                serviceType = QuickShareConstants.MDNS_SERVICE_TYPE
                setPort(port)
                if (SDK_INT >= 21) {
                    setTxtAttributeApi21(
                        this,
                        QuickShareConstants.MDNS_ENDPOINT_INFO_TXT_KEY,
                        TransportAdvertisementCodec.encodeMdnsTxtEndpointInfo(endpointInfo),
                    )
                }
            }

            val regListener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: NsdServiceInfo) {
                    Log.d(TAG, "Registered Quick Share mDNS service ${info.serviceName} on port $port")
                }

                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "mDNS registration failed: $errorCode")
                }

                override fun onServiceUnregistered(arg0: NsdServiceInfo) {}
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            }
            registrationListener = regListener
            nsd.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, regListener)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to start Quick Share LAN mDNS advertising", e)
            stopAdvertising()
            false
        }
    }

    fun stopAdvertising() {
        val reg = registrationListener
        registrationListener = null
        if (reg != null) {
            runCatching { nsdManager?.unregisterService(reg) }
        }
        val srv = serverSocket
        serverSocket = null
        runCatching { srv?.close() }
    }

    fun startDiscovery(
        localEndpointId: String,
        onFound: (LanDiscoveredEndpoint) -> Unit,
        onLost: (String) -> Unit,
    ): Boolean {
        stopDiscovery()
        val nsd = nsdManager ?: return false
        return try {
            val lock = wifiManager?.createMulticastLock("microg-quickshare-mdns")?.apply {
                setReferenceCounted(false)
                runCatching { acquire() }
            }
            multicastLock = lock

            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {
                    Log.d(TAG, "Started Quick Share mDNS discovery ($regType)")
                }

                override fun onServiceFound(service: NsdServiceInfo) {
                    val epId = TransportAdvertisementCodec.decodeMdnsInstanceName(service.serviceName) ?: return
                    if (epId == localEndpointId) return
                    nsd.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                            Log.v(TAG, "mDNS resolve failed for ${serviceInfo.serviceName}: $errorCode")
                        }

                        override fun onServiceResolved(resolved: NsdServiceInfo) {
                            val host = resolved.host ?: return
                            val port = resolved.port
                            if (port <= 0) return
                            val info = if (SDK_INT >= 21) readEndpointInfoApi21(resolved) else null
                            onFound(
                                LanDiscoveredEndpoint(
                                    endpointId = epId,
                                    endpointInfo = info,
                                    host = host,
                                    port = port,
                                )
                            )
                        }
                    })
                }

                override fun onServiceLost(service: NsdServiceInfo) {
                    val epId = TransportAdvertisementCodec.decodeMdnsInstanceName(service.serviceName) ?: return
                    onLost(epId)
                }

                override fun onDiscoveryStopped(serviceType: String) {}

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    Log.w(TAG, "mDNS startDiscovery failed: $errorCode")
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            }
            discoveryListener = listener
            nsd.discoverServices(QuickShareConstants.MDNS_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to start mDNS discovery", e)
            stopDiscovery()
            false
        }
    }

    fun stopDiscovery() {
        val disc = discoveryListener
        discoveryListener = null
        if (disc != null) {
            runCatching { nsdManager?.stopServiceDiscovery(disc) }
        }
        val lock = multicastLock
        multicastLock = null
        if (lock != null && lock.isHeld) {
            runCatching { lock.release() }
        }
    }

    fun connect(host: InetAddress, port: Int, timeoutMillis: Int = 8_000): PhysicalEndpointChannel {
        val socket = Socket()
        socket.tcpNoDelay = true
        socket.connect(InetSocketAddress(host, port), timeoutMillis)
        return PhysicalEndpointChannel.fromSocket("WIFI_LAN", socket)
    }

    fun hostBandwidthUpgradeSocket(): HostedUpgradeMedium? {
        val localIp = findLocalSiteIpv4Address() ?: return null
        val server = try {
            ServerSocket(0, 1, localIp)
        } catch (_: Exception) {
            return null
        }
        val pathInfo = UpgradePathInfo(
            medium = UpgradePathInfo.Medium.WIFI_LAN,
            wifi_lan_socket = UpgradePathInfo.WifiLanSocket(
                ip_address = localIp.address.toByteString(),
                wifi_port = server.localPort,
            ),
            supports_client_introduction_ack = true,
        )
        return HostedUpgradeMedium(
            upgradePathInfo = pathInfo,
            acceptIncomingClient = { timeoutMillis ->
                server.soTimeout = timeoutMillis
                val sock = server.accept()
                sock.tcpNoDelay = true
                PhysicalEndpointChannel.fromSocket("WIFI_LAN", sock, Closeable { runCatching { server.close() } })
            },
            cleanup = Closeable { runCatching { server.close() } },
        )
    }

    companion object {
        private const val TAG = "QuickShareLanMdns"

        @RequiresApi(21)
        private fun setTxtAttributeApi21(info: NsdServiceInfo, key: String, value: String) {
            info.setAttribute(key, value)
        }

        @RequiresApi(21)
        private fun readEndpointInfoApi21(info: NsdServiceInfo): EndpointInfo? {
            val bytes = info.attributes[QuickShareConstants.MDNS_ENDPOINT_INFO_TXT_KEY] ?: return null
            return TransportAdvertisementCodec.decodeMdnsTxtEndpointInfo(String(bytes, Charsets.UTF_8))
        }

        fun findLocalSiteIpv4Address(): Inet4Address? {
            return try {
                val ifaces = Collections.list(NetworkInterface.getNetworkInterfaces())
                for (nif in ifaces) {
                    if (!nif.isUp || nif.isLoopback) continue
                    for (addr in Collections.list(nif.inetAddresses)) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                            return addr
                        }
                    }
                }
                null
            } catch (_: Exception) {
                null
            }
        }
    }
}
