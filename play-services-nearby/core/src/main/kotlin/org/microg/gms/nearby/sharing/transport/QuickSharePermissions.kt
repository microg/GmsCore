/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.transport

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build.VERSION.SDK_INT
import androidx.core.content.ContextCompat

object QuickSharePermissions {
    fun requiredRuntimePermissions(): List<String> {
        val list = ArrayList<String>()
        if (SDK_INT >= 31) {
            list.add(Manifest.permission.BLUETOOTH_SCAN)
            list.add(Manifest.permission.BLUETOOTH_ADVERTISE)
            list.add(Manifest.permission.BLUETOOTH_CONNECT)
        } else if (SDK_INT >= 23) {
            list.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (SDK_INT >= 33) {
            list.add(Manifest.permission.NEARBY_WIFI_DEVICES)
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        } else if (SDK_INT >= 29 && !list.contains(Manifest.permission.ACCESS_FINE_LOCATION)) {
            list.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return list
    }

    fun missingPermissions(context: Context): List<String> =
        requiredRuntimePermissions().filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }

    fun hasBluetoothScanPermission(context: Context): Boolean {
        return if (SDK_INT >= 31) {
            has(context, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            has(context, Manifest.permission.BLUETOOTH) &&
                    (SDK_INT < 23 || has(context, Manifest.permission.ACCESS_FINE_LOCATION) ||
                            has(context, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    fun hasBluetoothAdvertisePermission(context: Context): Boolean {
        return if (SDK_INT >= 31) {
            has(context, Manifest.permission.BLUETOOTH_ADVERTISE)
        } else {
            has(context, Manifest.permission.BLUETOOTH_ADMIN)
        }
    }

    fun hasBluetoothConnectPermission(context: Context): Boolean {
        return if (SDK_INT >= 31) {
            has(context, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            has(context, Manifest.permission.BLUETOOTH)
        }
    }

    fun hasNearbyWifiPermission(context: Context): Boolean {
        return if (SDK_INT >= 33) {
            has(context, Manifest.permission.NEARBY_WIFI_DEVICES) ||
                    has(context, Manifest.permission.ACCESS_FINE_LOCATION)
        } else if (SDK_INT >= 23) {
            has(context, Manifest.permission.ACCESS_FINE_LOCATION)
        } else {
            true
        }
    }

    private fun has(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
