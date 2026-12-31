/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.asterism.core

import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import com.google.android.gms.asterism.GetAsterismConsentResponse
import com.google.android.gms.asterism.SetAsterismConsentResponse
import com.google.android.gms.asterism.internal.IAsterismCallbacks
import com.google.android.gms.common.api.Status

class AsterismCallbacksWrapper(
    private val delegate: IAsterismCallbacks
) : IAsterismCallbacks {

    override fun onConsentFetched(status: Status?, response: GetAsterismConsentResponse?) =
        invokeSafely("onConsentFetched") {
            delegate.onConsentFetched(status, response)
        }

    override fun onConsentRegistered(status: Status?, response: SetAsterismConsentResponse?) =
        invokeSafely("onConsentRegistered") {
            delegate.onConsentRegistered(status, response)
        }

    override fun onIsPnvrConstellationDevice(status: Status?, isPnvrDevice: Boolean) =
        invokeSafely("onIsPnvrConstellationDevice") {
            delegate.onIsPnvrConstellationDevice(status, isPnvrDevice)
        }

    override fun asBinder(): IBinder = delegate.asBinder()

    private inline fun invokeSafely(methodName: String, action: () -> Unit) {
        try {
            action()
        } catch (e: RemoteException) {
            Log.w(TAG, "Client disconnected before $methodName delivery", e)
        }
    }

    companion object {
        private const val TAG = "AsterismCallbacks"
    }
}
