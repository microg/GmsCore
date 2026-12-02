/*
 * SPDX-FileCopyrightText: 2025 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing

import android.util.Log
import com.google.android.gms.nearby.sharing.internal.IDiscoveryCallback
import com.google.android.gms.nearby.sharing.internal.INearbySharingCallback
import com.google.android.gms.nearby.sharing.internal.INearbySharingService

class NearbySharingService : INearbySharingService.Stub() {
    private val TAG = "NearbySharingService"

    override fun registerSharingCallback(callback: INearbySharingCallback?) {
        Log.d(TAG, "registerSharingCallback")
    }

    override fun unregisterSharingCallback(callback: INearbySharingCallback?) {
        Log.d(TAG, "unregisterSharingCallback")
    }

    override fun startDiscovery(callback: IDiscoveryCallback?) {
        Log.d(TAG, "startDiscovery")
    }

    override fun stopDiscovery() {
        Log.d(TAG, "stopDiscovery")
    }
}