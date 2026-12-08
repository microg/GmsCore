/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.content.Context
import android.os.Bundle
import android.os.Parcel
import android.os.RemoteException
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.Feature
import com.google.android.gms.common.api.ApiMetadata
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.internal.ConnectionInfo
import com.google.android.gms.common.internal.GetServiceRequest
import com.google.android.gms.common.internal.IGmsCallbacks
import com.google.android.gms.constellation.GetIidTokenRequest
import com.google.android.gms.constellation.GetPnvCapabilitiesRequest
import com.google.android.gms.constellation.GetPnvCapabilitiesResponse
import com.google.android.gms.constellation.VerifyPhoneNumberRequest
import com.google.android.gms.constellation.VerifyPhoneNumberResponse
import com.google.android.gms.constellation.internal.IConstellationApiService
import com.google.android.gms.constellation.internal.IConstellationCallbacks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.microg.gms.BaseService
import org.microg.gms.common.GmsService
import org.microg.gms.common.PackageUtils
import org.microg.gms.utils.warnOnTransactionIssues

private const val TAG = "ConstellationService"

val CONSTELLATION_FEATURES = arrayOf(
    Feature("asterism_consent", 3L),
    Feature("one_time_verification", 1L),
    Feature("carrier_auth", 1L),
    Feature("verify_phone_number", 2L),
    Feature("get_iid_token", 1L),
    Feature("get_pnv_capabilities", 1L),
    Feature("ts43", 1L),
    Feature("verify_phone_number_local_read", 1L)
)

class ConstellationApiService : BaseService(TAG, GmsService.CONSTELLATION) {
    override fun handleServiceRequest(callback: IGmsCallbacks, request: GetServiceRequest?, service: GmsService?) {
        val packageName = PackageUtils.getAndCheckCallingPackage(this, request?.packageName)
            ?: request?.packageName
            ?: this.packageName
        Log.d(TAG, "handleServiceRequest from $packageName")
        callback.onPostInitCompleteWithConnectionInfo(
            ConnectionResult.SUCCESS,
            ConstellationApiServiceImpl(this, packageName, lifecycle).asBinder(),
            ConnectionInfo().apply { features = CONSTELLATION_FEATURES }
        )
    }
}

class ConstellationApiServiceImpl(
    private val context: Context,
    private val callingPackage: String,
    override val lifecycle: Lifecycle
) : IConstellationApiService.Stub(), LifecycleOwner {

    private val engine by lazy { VerificationEngine(context) }

    override fun verifyPhoneNumberV1(
        cb: IConstellationCallbacks?,
        bundle: Bundle?,
        apiMetadata: ApiMetadata?
    ) {
        val replyMeta = responseMetadata(apiMetadata)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val (status, numbers) = engine.verifyPhoneNumberV1(callingPackage, bundle, singleUse = false)
                deliverCallback { cb?.onPhoneNumberVerified(status, numbers, replyMeta) }
            } catch (e: Exception) {
                Log.w(TAG, "verifyPhoneNumberV1 failed: ${e.javaClass.simpleName}")
                deliverCallback {
                    cb?.onPhoneNumberVerified(Status(CommonStatusCodes.INTERNAL_ERROR, e.message), emptyList(), replyMeta)
                }
            }
        }
    }

    override fun verifyPhoneNumberSingleUse(
        cb: IConstellationCallbacks?,
        bundle: Bundle?,
        apiMetadata: ApiMetadata?
    ) {
        val replyMeta = responseMetadata(apiMetadata)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val (status, numbers) = engine.verifyPhoneNumberV1(callingPackage, bundle, singleUse = true)
                deliverCallback { cb?.onPhoneNumberVerified(status, numbers, replyMeta) }
            } catch (e: Exception) {
                Log.w(TAG, "verifyPhoneNumberSingleUse failed: ${e.javaClass.simpleName}")
                deliverCallback {
                    cb?.onPhoneNumberVerified(Status(CommonStatusCodes.INTERNAL_ERROR, e.message), emptyList(), replyMeta)
                }
            }
        }
    }

    override fun verifyPhoneNumber(
        cb: IConstellationCallbacks?,
        request: VerifyPhoneNumberRequest?,
        apiMetadata: ApiMetadata?
    ) {
        val replyMeta = responseMetadata(apiMetadata)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val (status, response) = engine.verifyPhoneNumber(callingPackage, request)
                deliverCallback { cb?.onPhoneNumberVerificationsCompleted(status, response, replyMeta) }
            } catch (e: Exception) {
                Log.w(TAG, "verifyPhoneNumber failed: ${e.javaClass.simpleName}")
                deliverCallback {
                    cb?.onPhoneNumberVerificationsCompleted(
                        Status(CommonStatusCodes.INTERNAL_ERROR, e.message),
                        VerifyPhoneNumberResponse(emptyArray(), Bundle()),
                        replyMeta
                    )
                }
            }
        }
    }

    override fun getIidToken(
        cb: IConstellationCallbacks?,
        request: GetIidTokenRequest?,
        apiMetadata: ApiMetadata?
    ) {
        val replyMeta = responseMetadata(apiMetadata)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val (status, response) = engine.getIidToken(request)
                deliverCallback { cb?.onIidTokenGenerated(status, response, replyMeta) }
            } catch (e: Exception) {
                Log.w(TAG, "getIidToken failed: ${e.javaClass.simpleName}")
                deliverCallback {
                    cb?.onIidTokenGenerated(Status(CommonStatusCodes.INTERNAL_ERROR, e.message), null, replyMeta)
                }
            }
        }
    }

    override fun getPnvCapabilities(
        cb: IConstellationCallbacks?,
        request: GetPnvCapabilitiesRequest?,
        apiMetadata: ApiMetadata?
    ) {
        val replyMeta = responseMetadata(apiMetadata)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val (status, response) = engine.getPnvCapabilities(request)
                deliverCallback { cb?.onGetPnvCapabilitiesCompleted(status, response, replyMeta) }
            } catch (e: Exception) {
                Log.w(TAG, "getPnvCapabilities failed: ${e.javaClass.simpleName}")
                deliverCallback {
                    cb?.onGetPnvCapabilitiesCompleted(
                        Status(CommonStatusCodes.INTERNAL_ERROR, e.message),
                        GetPnvCapabilitiesResponse(emptyList()),
                        replyMeta
                    )
                }
            }
        }
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
        warnOnTransactionIssues(code, reply, flags, TAG) { super.onTransact(code, data, reply, flags) }

    private fun responseMetadata(requestMetadata: ApiMetadata?): ApiMetadata =
        if (requestMetadata?.skip == true) ApiMetadata.SKIP else ApiMetadata.DEFAULT

    private inline fun deliverCallback(block: () -> Unit) {
        try {
            block()
        } catch (e: RemoteException) {
            Log.d(TAG, "Client disconnected before Constellation callback delivery")
        }
    }
}
