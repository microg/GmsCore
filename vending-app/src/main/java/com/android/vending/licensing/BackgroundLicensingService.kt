/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.vending.licensing

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import android.util.Log

class BackgroundLicensingService : Service() {
    private val binder = object : IBackgroundLicensingService.Stub() {
        override fun reportAutoVerifiedLicense(packageName: String?, extras: Bundle?) {
            Log.d(TAG, "reportAutoVerifiedLicense($packageName, $extras)")
        }
    }

    override fun onBind(intent: Intent): IBinder = binder

    companion object {
        private const val TAG = "BackgroundLicensing"
    }
}
