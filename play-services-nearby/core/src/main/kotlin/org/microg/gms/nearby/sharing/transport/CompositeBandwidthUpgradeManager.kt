/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.transport

import org.microg.gms.nearby.sharing.protocol.BandwidthUpgradeMediumProvider
import org.microg.gms.nearby.sharing.protocol.HostedUpgradeMedium
import org.microg.gms.nearby.sharing.protocol.PhysicalEndpointChannel
import org.microg.gms.nearby.sharing.proto.BandwidthUpgradeNegotiationFrame.UpgradePathInfo
import org.microg.gms.nearby.sharing.proto.UpgradeMedium
import java.io.IOException
import java.net.InetAddress

/**
 * Coordinates medium selection and connection across Wi-Fi Aware (NAN), Wi-Fi LAN, and Wi-Fi Direct /
 * Hotspot during Bluetooth -> Wi-Fi `BANDWIDTH_UPGRADE_NEGOTIATION`.
 */
class CompositeBandwidthUpgradeManager(
    private val lanTransport: LanMdnsTransport,
    private val wifiDirectTransport: WifiDirectUpgradeTransport,
    private val wifiAwareTransport: WifiAwareUpgradeTransport,
    private val preferWifiAware: () -> Boolean = { true },
) : BandwidthUpgradeMediumProvider {

    override fun supportedUpgradeMediums(): List<UpgradeMedium> {
        val list = ArrayList<UpgradeMedium>(3)
        if (preferWifiAware() && wifiAwareTransport.isSupported()) {
            list.add(UpgradeMedium.WIFI_AWARE)
        }
        if (LanMdnsTransport.findLocalSiteIpv4Address() != null) {
            list.add(UpgradeMedium.WIFI_LAN)
        }
        if (wifiDirectTransport.isSupported()) {
            list.add(UpgradeMedium.WIFI_DIRECT)
            list.add(UpgradeMedium.WIFI_HOTSPOT)
        }
        return list
    }

    override fun hostUpgradeForPeer(preferredMediums: List<UpgradeMedium>): HostedUpgradeMedium? {
        if (preferWifiAware() &&
            preferredMediums.contains(UpgradeMedium.WIFI_AWARE) &&
            wifiAwareTransport.isSupported()
        ) {
            wifiAwareTransport.hostUpgradeSession()?.let { return it }
        }
        if (preferredMediums.contains(UpgradeMedium.WIFI_LAN)) {
            lanTransport.hostBandwidthUpgradeSocket()?.let { return it }
        }
        if ((preferredMediums.contains(UpgradeMedium.WIFI_DIRECT) ||
                    preferredMediums.contains(UpgradeMedium.WIFI_HOTSPOT)) &&
            wifiDirectTransport.isSupported()
        ) {
            wifiDirectTransport.hostUpgradeGroup()?.let { return it }
        }
        return null
    }

    override fun connectToUpgradePath(
        pathInfo: UpgradePathInfo,
        timeoutMillis: Int,
    ): PhysicalEndpointChannel {
        return when (pathInfo.medium) {
            UpgradePathInfo.Medium.WIFI_LAN -> {
                val lan = pathInfo.wifi_lan_socket
                    ?: throw IOException("Missing wifi_lan_socket in UpgradePathInfo")
                val ipBytes = lan.ip_address?.toByteArray()
                    ?: throw IOException("Missing ip_address in WifiLanSocket")
                val port = lan.wifi_port ?: throw IOException("Missing wifi_port in WifiLanSocket")
                lanTransport.connect(InetAddress.getByAddress(ipBytes), port, timeoutMillis)
            }
            UpgradePathInfo.Medium.WIFI_AWARE,
            UpgradePathInfo.Medium.WIFI_AWARE_R4 -> {
                val creds = pathInfo.wifi_aware_credentials
                    ?: throw IOException("Missing wifi_aware_credentials in UpgradePathInfo")
                wifiAwareTransport.connectToHostedSession(creds, timeoutMillis)
            }
            UpgradePathInfo.Medium.WIFI_DIRECT -> {
                val creds = pathInfo.wifi_direct_credentials
                    ?: throw IOException("Missing wifi_direct_credentials in UpgradePathInfo")
                wifiDirectTransport.connectToHostedGroup(
                    ssid = creds.ssid ?: throw IOException("Missing Wi-Fi Direct SSID"),
                    password = creds.password ?: throw IOException("Missing Wi-Fi Direct password"),
                    gateway = creds.gateway?.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: "192.168.49.1",
                    port = creds.port ?: throw IOException("Missing Wi-Fi Direct port"),
                    timeoutMillis = timeoutMillis,
                )
            }
            UpgradePathInfo.Medium.WIFI_HOTSPOT -> {
                val creds = pathInfo.wifi_hotspot_credentials
                    ?: throw IOException("Missing wifi_hotspot_credentials in UpgradePathInfo")
                wifiDirectTransport.connectToHostedGroup(
                    ssid = creds.ssid ?: throw IOException("Missing Hotspot SSID"),
                    password = creds.password ?: throw IOException("Missing Hotspot password"),
                    gateway = creds.gateway?.takeIf { it.isNotBlank() && it != "0.0.0.0" } ?: "192.168.49.1",
                    port = creds.port ?: throw IOException("Missing Hotspot port"),
                    timeoutMillis = timeoutMillis,
                )
            }
            else -> throw IOException("Unsupported upgrade medium: ${pathInfo.medium}")
        }
    }
}
