/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.asterism.core

import android.content.Context
import android.os.Parcel
import android.os.RemoteException
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.asterism.GetAsterismConsentRequest
import com.google.android.gms.asterism.GetAsterismConsentResponse
import com.google.android.gms.asterism.SetAsterismConsentRequest
import com.google.android.gms.asterism.SetAsterismConsentResponse
import com.google.android.gms.asterism.internal.IAsterismApiService
import com.google.android.gms.asterism.internal.IAsterismCallbacks
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.internal.ConnectionInfo
import com.google.android.gms.common.internal.GetServiceRequest
import com.google.android.gms.common.internal.IGmsCallbacks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.microg.gms.BaseService
import org.microg.gms.common.GmsService
import org.microg.gms.common.PackageUtils
import org.microg.gms.constellation.core.CONSTELLATION_FEATURES
import org.microg.gms.constellation.core.proto.Consent
import org.microg.gms.utils.warnOnTransactionIssues

private const val TAG = "AsterismService"

class AsterismApiService : BaseService(TAG, GmsService.ASTERISM) {
    override fun handleServiceRequest(callback: IGmsCallbacks, request: GetServiceRequest?, service: GmsService?) {
        val packageName = PackageUtils.getAndCheckCallingPackage(this, request?.packageName)
            ?: request?.packageName
            ?: this.packageName
        Log.d(TAG, "handleServiceRequest from $packageName")
        callback.onPostInitCompleteWithConnectionInfo(
            ConnectionResult.SUCCESS,
            AsterismApiServiceImpl(this, packageName, lifecycle).asBinder(),
            ConnectionInfo().apply { features = CONSTELLATION_FEATURES }
        )
    }
}

class AsterismApiServiceImpl(
    private val context: Context,
    private val callingPackage: String,
    override val lifecycle: Lifecycle
) : IAsterismApiService.Stub(), LifecycleOwner {

    private val consentManager by lazy { AsterismConsentManager(context) }

    override fun getAsterismConsent(cb: IAsterismCallbacks?, request: GetAsterismConsentRequest?) {
        val reqCode = request?.requestCode ?: 0
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val (status, response) = consentManager.getConsent(callingPackage, request)
                deliverCallback { cb?.onConsentFetched(status, response) }
            } catch (e: Exception) {
                Log.w(TAG, "getAsterismConsent failed: ${e.javaClass.simpleName}")
                deliverCallback {
                    cb?.onConsentFetched(
                        Status(CommonStatusCodes.INTERNAL_ERROR, e.message),
                        GetAsterismConsentResponse(reqCode, Consent.CONSENT_UNKNOWN.value, "", "", 0)
                    )
                }
            }
        }
    }

    override fun setAsterismConsent(cb: IAsterismCallbacks?, request: SetAsterismConsentRequest?) {
        val reqCode = request?.requestCode ?: 0
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val (status, response) = consentManager.setConsent(callingPackage, request)
                deliverCallback { cb?.onConsentRegistered(status, response) }
            } catch (e: Exception) {
                Log.w(TAG, "setAsterismConsent failed: ${e.javaClass.simpleName}")
                deliverCallback {
                    cb?.onConsentRegistered(
                        Status(CommonStatusCodes.INTERNAL_ERROR, e.message),
                        SetAsterismConsentResponse(reqCode, "", "")
                    )
                }
            }
        }
    }

    override fun getIsPnvrConstellationDevice(cb: IAsterismCallbacks?) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val (status, isPnvr) = consentManager.isPnvrConstellationDevice(callingPackage)
                deliverCallback { cb?.onIsPnvrConstellationDevice(status, isPnvr) }
            } catch (e: Exception) {
                Log.w(TAG, "getIsPnvrConstellationDevice failed: ${e.javaClass.simpleName}")
                deliverCallback {
                    cb?.onIsPnvrConstellationDevice(Status(CommonStatusCodes.INTERNAL_ERROR, e.message), false)
                }
            }
        }
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
        warnOnTransactionIssues(code, reply, flags, TAG) { super.onTransact(code, data, reply, flags) }

    private inline fun deliverCallback(block: () -> Unit) {
        try {
            block()
        } catch (e: RemoteException) {
            Log.d(TAG, "Client disconnected before Asterism callback delivery")
        }
    }
}
