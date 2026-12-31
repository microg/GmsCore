/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.asterism.core

import android.content.Context
import android.os.Build
import android.util.Log
import com.google.android.gms.asterism.GetAsterismConsentRequest
import com.google.android.gms.asterism.GetAsterismConsentResponse
import com.google.android.gms.asterism.SetAsterismConsentRequest
import com.google.android.gms.asterism.SetAsterismConsentResponse
import com.google.android.gms.asterism.internal.IAsterismApiService
import com.google.android.gms.asterism.internal.IAsterismCallbacks
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.internal.ConnectionInfo
import com.google.android.gms.common.internal.GetServiceRequest
import com.google.android.gms.common.internal.IGmsCallbacks
import com.google.android.gms.constellation.ConstellationFeatures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.microg.gms.BaseService
import org.microg.gms.common.GmsService
import org.microg.gms.common.PackageUtils
import org.microg.gms.utils.ExtendedPackageInfo

private const val TAG = "AsterismApiService"

class AsterismApiService : BaseService(TAG, GmsService.ASTERISM) {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun handleServiceRequest(
        callback: IGmsCallbacks,
        request: GetServiceRequest?,
        service: GmsService?
    ) {
        val packageName = PackageUtils.getAndCheckCallingPackage(this, request?.packageName)
        if (packageName == null || !ExtendedPackageInfo(this, packageName).isGoogleOrPlatformPackage) {
            throw SecurityException("$packageName is not an authorized Google package")
        }
        val connectionInfo = ConnectionInfo().apply {
            features = ConstellationFeatures.ALL_FEATURES
        }
        callback.onPostInitCompleteWithConnectionInfo(
            0,
            AsterismApiServiceImpl(this, serviceScope).asBinder(),
            connectionInfo
        )
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel("AsterismApiService destroyed")
    }
}

class AsterismApiServiceImpl(
    private val context: Context,
    private val serviceScope: CoroutineScope
) : IAsterismApiService.Stub() {

    override fun getAsterismConsent(
        callbacks: IAsterismCallbacks?,
        request: GetAsterismConsentRequest?
    ) {
        if (callbacks == null) return
        val safeCallbacks = AsterismCallbacksWrapper(callbacks)
        if (request == null) {
            safeCallbacks.onConsentFetched(
                Status(CommonStatusCodes.DEVELOPER_ERROR),
                GetAsterismConsentResponse(0, 0, null, null, 0)
            )
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            safeCallbacks.onConsentFetched(
                Status(CommonStatusCodes.API_NOT_CONNECTED),
                GetAsterismConsentResponse(request.requestCode, 0, null, null, 0)
            )
            return
        }
        Log.i(TAG, "getAsterismConsent(): $request")
        serviceScope.launch {
            handleGetAsterismConsent(context, safeCallbacks, request)
        }
    }

    override fun setAsterismConsent(
        callbacks: IAsterismCallbacks?,
        request: SetAsterismConsentRequest?
    ) {
        if (callbacks == null) return
        val safeCallbacks = AsterismCallbacksWrapper(callbacks)
        if (request == null) {
            safeCallbacks.onConsentRegistered(
                Status(CommonStatusCodes.DEVELOPER_ERROR),
                SetAsterismConsentResponse(0, "", "")
            )
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            safeCallbacks.onConsentRegistered(
                Status(CommonStatusCodes.API_NOT_CONNECTED),
                SetAsterismConsentResponse(request.requestCode, "", "")
            )
            return
        }
        Log.i(TAG, "setAsterismConsent(): $request")
        serviceScope.launch {
            handleSetAsterismConsent(context, safeCallbacks, request)
        }
    }

    override fun getIsPnvrConstellationDevice(callbacks: IAsterismCallbacks?) {
        if (callbacks == null) return
        val safeCallbacks = AsterismCallbacksWrapper(callbacks)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            safeCallbacks.onIsPnvrConstellationDevice(Status(CommonStatusCodes.API_NOT_CONNECTED), false)
            return
        }
        Log.i(TAG, "getIsPnvrConstellationDevice()")
        serviceScope.launch {
            handleGetIsPnvrConstellationDevice(context, safeCallbacks)
        }
    }
}
