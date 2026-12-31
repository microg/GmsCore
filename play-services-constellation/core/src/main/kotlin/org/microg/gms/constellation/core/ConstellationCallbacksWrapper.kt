/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import com.google.android.gms.common.api.ApiMetadata
import com.google.android.gms.common.api.Status
import com.google.android.gms.constellation.GetIidTokenResponse
import com.google.android.gms.constellation.GetPnvCapabilitiesResponse
import com.google.android.gms.constellation.PhoneNumberInfo
import com.google.android.gms.constellation.VerifyPhoneNumberResponse
import com.google.android.gms.constellation.internal.IConstellationCallbacks

class ConstellationCallbacksWrapper(
    private val delegate: IConstellationCallbacks
) : IConstellationCallbacks {

    override fun onPhoneNumberVerified(
        status: Status?,
        phoneNumbers: List<PhoneNumberInfo?>?,
        apiMetadata: ApiMetadata?
    ) = invokeSafely("onPhoneNumberVerified") {
        delegate.onPhoneNumberVerified(status, phoneNumbers, apiMetadata)
    }

    override fun onPhoneNumberVerificationsCompleted(
        status: Status?,
        response: VerifyPhoneNumberResponse?,
        apiMetadata: ApiMetadata?
    ) = invokeSafely("onPhoneNumberVerificationsCompleted") {
        delegate.onPhoneNumberVerificationsCompleted(status, response, apiMetadata)
    }

    override fun onIidTokenGenerated(
        status: Status?,
        response: GetIidTokenResponse?,
        apiMetadata: ApiMetadata?
    ) = invokeSafely("onIidTokenGenerated") {
        delegate.onIidTokenGenerated(status, response, apiMetadata)
    }

    override fun onGetPnvCapabilitiesCompleted(
        status: Status?,
        response: GetPnvCapabilitiesResponse?,
        apiMetadata: ApiMetadata?
    ) = invokeSafely("onGetPnvCapabilitiesCompleted") {
        delegate.onGetPnvCapabilitiesCompleted(status, response, apiMetadata)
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
        private const val TAG = "ConstellationCallbacks"
    }
}
