/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.asterism

import android.content.Context
import android.os.Parcel
import android.util.Log
import com.google.android.gms.asterism.GetAsterismConsentRequest
import com.google.android.gms.asterism.GetAsterismConsentResponse
import com.google.android.gms.asterism.SetAsterismConsentRequest
import com.google.android.gms.asterism.SetAsterismConsentResponse
import com.google.android.gms.asterism.internal.IAsterismApiService
import com.google.android.gms.asterism.internal.IAsterismCallbacks
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.internal.GetServiceRequest
import com.google.android.gms.common.internal.IGmsCallbacks
import org.microg.gms.BaseService
import org.microg.gms.common.GmsService
import org.microg.gms.common.PackageUtils
import org.microg.gms.utils.warnOnTransactionIssues
import java.util.UUID

private const val TAG = "AsterismService"
private const val PREFS_NAME = "asterism_consent"

class AsterismService : BaseService(TAG, GmsService.ASTERISM) {
    override fun handleServiceRequest(callback: IGmsCallbacks, request: GetServiceRequest, service: GmsService) {
        val packageName = PackageUtils.getAndCheckCallingPackage(this, request.packageName)
        Log.d(TAG, "handleServiceRequest($packageName)")
        callback.onPostInitComplete(0, AsterismServiceImpl(this, packageName).asBinder(), null)
    }
}

class AsterismServiceImpl(
    private val context: Context,
    private val packageName: String?
) : IAsterismApiService.Stub() {

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun keyPrefix(asterismClient: Int) = "${packageName}_$asterismClient"

    private fun getOrCreateIidToken(prefix: String, requestedToken: String? = null): String {
        val tokenKey = "${prefix}_iid_token"
        if (!requestedToken.isNullOrBlank()) {
            prefs.edit().putString(tokenKey, requestedToken).apply()
            return requestedToken
        }
        val existing = prefs.getString(tokenKey, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = UUID.randomUUID().toString()
        prefs.edit().putString(tokenKey, generated).apply()
        return generated
    }

    override fun getAsterismConsent(callbacks: IAsterismCallbacks, request: GetAsterismConsentRequest) {
        Log.d(TAG, "getAsterismConsent(pkg=$packageName, requestCode=${request.requestCode}, client=${request.asterismClient})")
        val prefix = keyPrefix(request.asterismClient)
        val response = GetAsterismConsentResponse().apply {
            requestCode = request.requestCode
            consentValue = prefs.getInt("${prefix}_consent_value", 0)
            consentMechanism = prefs.getInt("${prefix}_consent_mechanism", 0)
            responseId = prefs.getString("${prefix}_response_id", null) ?: UUID.randomUUID().toString()
            gmscoreIidToken = getOrCreateIidToken(prefix)
        }
        callbacks.onConsentFetched(Status.SUCCESS, response)
    }

    override fun setAsterismConsent(callbacks: IAsterismCallbacks, request: SetAsterismConsentRequest) {
        Log.d(TAG, "setAsterismConsent(pkg=$packageName, requestCode=${request.requestCode}, client=${request.asterismClient}, value=${request.consentValue})")
        val prefix = keyPrefix(request.asterismClient)
        val newResponseId = UUID.randomUUID().toString()
        val iidToken = getOrCreateIidToken(prefix, request.gmscoreIidToken)
        prefs.edit()
            .putInt("${prefix}_consent_value", request.consentValue)
            .putInt("${prefix}_consent_mechanism", request.consentMechanism)
            .putString("${prefix}_response_id", newResponseId)
            .putString("${prefix}_iid_token", iidToken)
            .apply()
        val response = SetAsterismConsentResponse().apply {
            requestCode = request.requestCode
            responseId = newResponseId
            gmscoreIidToken = iidToken
        }
        callbacks.onConsentSet(Status.SUCCESS, response)
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
        warnOnTransactionIssues(code, reply, flags, TAG) {
            super.onTransact(code, data, reply, flags)
        }
}
