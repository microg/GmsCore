/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.util.Log
import com.google.android.gms.common.api.ApiMetadata
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.internal.ConnectionInfo
import com.google.android.gms.common.internal.GetServiceRequest
import com.google.android.gms.common.internal.IGmsCallbacks
import com.google.android.gms.constellation.ConstellationFeatures
import com.google.android.gms.constellation.GetIidTokenRequest
import com.google.android.gms.constellation.GetPnvCapabilitiesRequest
import com.google.android.gms.constellation.GetPnvCapabilitiesResponse
import com.google.android.gms.constellation.VerifyPhoneNumberRequest
import com.google.android.gms.constellation.VerifyPhoneNumberResponse
import com.google.android.gms.constellation.internal.IConstellationApiService
import com.google.android.gms.constellation.internal.IConstellationCallbacks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.microg.gms.BaseService
import org.microg.gms.common.GmsService
import org.microg.gms.common.PackageUtils
import org.microg.gms.utils.ExtendedPackageInfo

private const val TAG = "C11NApiService"

class ConstellationApiService : BaseService(TAG, GmsService.CONSTELLATION) {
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
            ConstellationApiServiceImpl(this, packageName, serviceScope).asBinder(),
            connectionInfo
        )
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel("ConstellationApiService destroyed")
    }
}

class ConstellationApiServiceImpl(
    private val context: Context,
    private val packageName: String?,
    private val serviceScope: CoroutineScope
) : IConstellationApiService.Stub() {

    override fun verifyPhoneNumberV1(
        callbacks: IConstellationCallbacks?,
        bundle: Bundle?,
        apiMetadata: ApiMetadata?
    ) {
        if (callbacks == null) return
        val safeCallbacks = ConstellationCallbacksWrapper(callbacks)
        if (bundle == null) {
            safeCallbacks.onPhoneNumberVerified(
                Status(CommonStatusCodes.DEVELOPER_ERROR),
                emptyList(),
                ApiMetadata.DEFAULT
            )
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            safeCallbacks.onPhoneNumberVerified(
                Status(CommonStatusCodes.API_NOT_CONNECTED),
                emptyList(),
                ApiMetadata.DEFAULT
            )
            return
        }
        Log.i(TAG, "verifyPhoneNumberV1(): mode=${bundle.getInt("verification_mode")}, policy=${bundle.getString("policy_id")}")
        serviceScope.launch {
            handleVerifyPhoneNumberV1(context, safeCallbacks, bundle, packageName)
        }
    }

    override fun verifyPhoneNumberSingleUse(
        callbacks: IConstellationCallbacks?,
        bundle: Bundle?,
        apiMetadata: ApiMetadata?
    ) {
        if (callbacks == null) return
        val safeCallbacks = ConstellationCallbacksWrapper(callbacks)
        if (bundle == null) {
            safeCallbacks.onPhoneNumberVerified(
                Status(CommonStatusCodes.DEVELOPER_ERROR),
                emptyList(),
                ApiMetadata.DEFAULT
            )
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            safeCallbacks.onPhoneNumberVerified(
                Status(CommonStatusCodes.API_NOT_CONNECTED),
                emptyList(),
                ApiMetadata.DEFAULT
            )
            return
        }
        Log.i(TAG, "verifyPhoneNumberSingleUse()")
        serviceScope.launch {
            handleVerifyPhoneNumberSingleUse(context, safeCallbacks, bundle, packageName)
        }
    }

    override fun verifyPhoneNumber(
        callbacks: IConstellationCallbacks?,
        request: VerifyPhoneNumberRequest?,
        apiMetadata: ApiMetadata?
    ) {
        if (callbacks == null) return
        val safeCallbacks = ConstellationCallbacksWrapper(callbacks)
        if (request == null) {
            safeCallbacks.onPhoneNumberVerificationsCompleted(
                Status(CommonStatusCodes.DEVELOPER_ERROR),
                VerifyPhoneNumberResponse(emptyArray(), Bundle()),
                ApiMetadata.DEFAULT
            )
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            safeCallbacks.onPhoneNumberVerificationsCompleted(
                Status(CommonStatusCodes.API_NOT_CONNECTED),
                VerifyPhoneNumberResponse(emptyArray(), Bundle()),
                ApiMetadata.DEFAULT
            )
            return
        }
        Log.i(TAG, "verifyPhoneNumber(): apiVersion=${request.apiVersion}, policy=${request.policyId}")
        serviceScope.launch {
            handleVerifyPhoneNumberRequest(context, safeCallbacks, request, packageName)
        }
    }

    override fun getIidToken(
        callbacks: IConstellationCallbacks?,
        request: GetIidTokenRequest?,
        apiMetadata: ApiMetadata?
    ) {
        if (callbacks == null) return
        val safeCallbacks = ConstellationCallbacksWrapper(callbacks)
        if (request == null) {
            safeCallbacks.onIidTokenGenerated(
                Status(CommonStatusCodes.DEVELOPER_ERROR),
                null,
                ApiMetadata.DEFAULT
            )
            return
        }
        Log.i(TAG, "getIidToken(): $request")
        serviceScope.launch {
            handleGetIidToken(context, safeCallbacks, request)
        }
    }

    override fun getPnvCapabilities(
        callbacks: IConstellationCallbacks?,
        request: GetPnvCapabilitiesRequest?,
        apiMetadata: ApiMetadata?
    ) {
        if (callbacks == null) return
        val safeCallbacks = ConstellationCallbacksWrapper(callbacks)
        if (request == null) {
            safeCallbacks.onGetPnvCapabilitiesCompleted(
                Status(CommonStatusCodes.DEVELOPER_ERROR),
                GetPnvCapabilitiesResponse(emptyList()),
                ApiMetadata.DEFAULT
            )
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP_MR1) {
            safeCallbacks.onGetPnvCapabilitiesCompleted(
                Status(CommonStatusCodes.API_NOT_CONNECTED),
                GetPnvCapabilitiesResponse(emptyList()),
                ApiMetadata.DEFAULT
            )
            return
        }
        Log.i(TAG, "getPnvCapabilities(): $request")
        serviceScope.launch {
            handleGetPnvCapabilities(context, safeCallbacks, request)
        }
    }
}
