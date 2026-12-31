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
 * Foreground service for managing file transfers.
 *
 * Handles:
 * - Incoming and outgoing file transfers
 * - Progress tracking
 * - Transfer cancellation
 * - Notification updates
 *
 * TODO: Implement full transfer management
 */
class TransferService : Service() {

    private val TAG = "TransferService"

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "TransferService created")
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "TransferService destroyed")
    }
}
