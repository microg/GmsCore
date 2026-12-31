/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.share

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log

/**
 * Service for discovering nearby devices and advertising presence.
 *
 * Handles:
 * - mDNS browsing and advertisement
 * - BLE beacon scanning and advertising
 * - Device information exchange
 *
 * TODO: Implement discovery protocols
 * Reference: https://github.com/grishka/NearDrop/blob/master/PROTOCOL.md
 */
class DiscoveryService : Service() {

    private val TAG = "DiscoveryService"

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "DiscoveryService created")
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "DiscoveryService destroyed")
    }
}
