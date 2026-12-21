/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.transport

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.Closeable
import java.net.InetAddress

/**
 * Wi-Fi Direct (P2P) bandwidth-upgrade and offline transport helper for Nearby Connections / Quick Share.
 */
class WifiDirectTransport(context: Context) : Closeable {

    data class GroupCredentials(
        val ssid: String,
        val passphrase: String,
        val ownerAddress: InetAddress?
    )

    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null

    fun ensureInitialized(): Boolean {
        if (manager == null) return false
        if (channel != null) return true
        channel = manager.initialize(appContext, Looper.getMainLooper(), null)
        return channel != null
    }

    @SuppressLint("MissingPermission")
    fun createGroup(onResult: (GroupCredentials?) -> Unit) {
        if (!hasWifiDirectPermission() || !ensureInitialized()) {
            onResult(null)
            return
        }
        val ch = channel ?: return onResult(null)
        manager?.createGroup(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                requestGroupInfo(onResult)
            }

            override fun onFailure(reason: Int) {
                Log.w(TAG, "createGroup failed: $reason")
                requestGroupInfo(onResult)
            }
        })
    }

    @SuppressLint("MissingPermission")
    private fun requestGroupInfo(onResult: (GroupCredentials?) -> Unit) {
        val mgr = manager ?: return onResult(null)
        val ch = channel ?: return onResult(null)
        mgr.requestGroupInfo(ch) { group: WifiP2pGroup? ->
            if (group == null) {
                onResult(null)
                return@requestGroupInfo
            }
            mgr.requestConnectionInfo(ch) { info: WifiP2pInfo? ->
                onResult(
                    GroupCredentials(
                        ssid = group.networkName ?: "",
                        passphrase = group.passphrase ?: "",
                        ownerAddress = info?.groupOwnerAddress
                    )
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun connectToPeer(deviceAddress: String, onConnected: (InetAddress?) -> Unit) {
        if (!hasWifiDirectPermission() || !ensureInitialized()) {
            onConnected(null)
            return
        }
        val mgr = manager ?: return onConnected(null)
        val ch = channel ?: return onConnected(null)
        val config = WifiP2pConfig().apply {
            this.deviceAddress = deviceAddress
            wps.setup = WpsInfo.PBC
        }
        mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                mgr.requestConnectionInfo(ch) { info ->
                    onConnected(info?.groupOwnerAddress)
                }
            }

            override fun onFailure(reason: Int) {
                Log.w(TAG, "WifiP2p connect failed: $reason")
                onConnected(null)
            }
        })
    }

    fun removeGroup() {
        val mgr = manager ?: return
        val ch = channel ?: return
        runCatching {
            mgr.removeGroup(ch, null)
        }
    }

    private fun hasWifiDirectPermission(): Boolean {
        val hasWifiState = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_WIFI_STATE) ==
            PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.CHANGE_WIFI_STATE) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasWifiState) return false
        return if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(appContext, "android.permission.NEARBY_WIFI_DEVICES") ==
                PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    override fun close() {
        removeGroup()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            runCatching { channel?.close() }
        }
        channel = null
    }

    companion object {
        private const val TAG = "WifiDirectTransport"
    }
}
