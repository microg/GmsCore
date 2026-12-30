/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.transport

import com.google.android.gms.nearby.sharing.ShareTarget
import org.microg.gms.nearby.sharing.protocol.EndpointInfo
import java.net.InetAddress

data class DiscoveredQuickShareTarget(
    val id: Long,
    val endpointId: String,
    val deviceName: String,
    val deviceType: Int,
    val endpointInfo: EndpointInfo?,
    val lanHost: InetAddress? = null,
    val lanPort: Int = 0,
    val bluetoothAddress: String? = null,
    val qrMatched: Boolean = false,
    val lastSeenRealtimeMs: Long = System.currentTimeMillis(),
) {
    fun toShareTarget(): ShareTarget = ShareTarget(
        id,
        endpointId,
        deviceName,
        deviceType,
        false,
        qrMatched,
        qrMatched,
        buildTransportSummary(),
        0L,
        emptyList(),
        null,
    )

    private fun buildTransportSummary(): String {
        val transports = ArrayList<String>(2)
        if (lanHost != null && lanPort > 0) transports.add("Wi-Fi")
        if (!bluetoothAddress.isNullOrBlank()) transports.add("Bluetooth")
        return if (transports.isEmpty()) "Nearby" else transports.joinToString(" + ")
    }
}
