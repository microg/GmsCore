/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.share

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log
import org.microg.gms.common.GmsService

/**
 * Main service for Nearby Share / Quick Share functionality.
 *
 * This service handles:
 * - Device discovery via mDNS and BLE
 * - File transfer coordination
 * - UKEY2 encryption handshake
 * - Transport selection (WiFi LAN, WiFi Direct, Bluetooth)
 *
 * TODO: Implement full protocol support
 * Reference implementations:
 * - Bada: https://github.com/kyujin-cho/Bada
 * - NearShare: https://github.com/dhiva-labs/nearshare
 * - pyquickshare: https://github.com/teaishealthy/pyquickshare
 */
class NearbyShareService : Service() {

    private val TAG = "NearbyShareService"

    override fun onBind(intent: Intent?): IBinder? {
        Log.d(TAG, "NearbyShareService onBind")
        // TODO: Return actual binder implementation
        return null
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "NearbyShareService created")
        // TODO: Initialize discovery, crypto, and transport managers
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "NearbyShareService destroyed")
        // TODO: Cleanup resources
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "NearbyShareService start command: $intent")
        when (intent?.action) {
            ACTION_START -> startNearbyShare()
            ACTION_STOP -> stopNearbyShare()
        }
        return START_STICKY
    }

    private fun startNearbyShare() {
        Log.d(TAG, "Starting Nearby Share")
        // TODO: Start mDNS advertisement, BLE beacon, and listening socket
    }

    private fun stopNearbyShare() {
        Log.d(TAG, "Stopping Nearby Share")
        // TODO: Stop all discovery and transfer activities
    }

    companion object {
        const val ACTION_START = "com.google.android.gms.nearby.sharing.START"
        const val ACTION_STOP = "com.google.android.gms.nearby.sharing.STOP"
    }
}
