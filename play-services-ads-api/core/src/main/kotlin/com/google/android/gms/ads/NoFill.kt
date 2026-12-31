/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.gms.ads

import android.os.Handler
import android.os.Looper
import android.os.RemoteException
import android.util.Log
import com.google.android.gms.ads.internal.AdErrorParcel
import org.microg.gms.ads.rewarded.ResponseInfoImpl

internal fun buildNoFillError(): AdErrorParcel = AdErrorParcel().apply {
    code = 3
    message = "No fill"
    domain = "com.google.android.gms.ads"
    responseInfo = ResponseInfoImpl()
}

internal fun postNoFill(tag: String, deliver: (AdErrorParcel) -> Unit) {
    Handler(Looper.getMainLooper()).post {
        try {
            deliver(buildNoFillError())
        } catch (e: RemoteException) {
            Log.w(tag, "Failed to report no-fill", e)
        }
    }
}
