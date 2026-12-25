/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Parcel
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Log
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.internal.GetServiceRequest
import com.google.android.gms.common.internal.IGmsCallbacks
import com.google.android.gms.constellation.GetIidTokenRequest
import com.google.android.gms.constellation.GetIidTokenResponse
import com.google.android.gms.constellation.PhoneNumberInfo
import com.google.android.gms.constellation.PhoneNumberVerification
import com.google.android.gms.constellation.VerifyPhoneNumberRequest
import com.google.android.gms.constellation.VerifyPhoneNumberResponse
import com.google.android.gms.constellation.internal.IConstellationApiService
import com.google.android.gms.constellation.internal.IConstellationCallbacks
import org.microg.gms.BaseService
import org.microg.gms.common.GmsService
import org.microg.gms.common.PackageUtils
import org.microg.gms.utils.warnOnTransactionIssues
import java.util.UUID

private const val TAG = "ConstellationService"
private const val PREFS_NAME = "constellation_service"
private const val IID_TOKEN_EXPIRATION_MS = 24L * 60L * 60L * 1000L

class ConstellationService : BaseService(TAG, GmsService.CONSTELLATION) {
    override fun handleServiceRequest(callback: IGmsCallbacks, request: GetServiceRequest, service: GmsService) {
        val packageName = PackageUtils.getAndCheckCallingPackage(this, request.packageName)
        Log.d(TAG, "handleServiceRequest($packageName)")
        callback.onPostInitComplete(0, ConstellationServiceImpl(this, packageName).asBinder(), null)
    }
}

class ConstellationServiceImpl(
    private val context: Context,
    private val packageName: String?
) : IConstellationApiService.Stub() {

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private data class SimEntry(
        val number: String,
        val carrierName: String?,
        val simSlotIndex: Int,
        val subscriptionId: Int
    )

    @SuppressLint("MissingPermission", "HardwareIds")
    private fun queryActiveSimEntries(): List<SimEntry> {
        val entries = mutableListOf<SimEntry>()
        val nowEntries = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                val subManager = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
                val activeList = subManager?.activeSubscriptionInfoList.orEmpty()
                activeList.mapNotNull { info ->
                    val rawNumber = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        try {
                            subManager?.getPhoneNumber(info.subscriptionId)
                        } catch (_: SecurityException) {
                            info.number
                        }
                    } else {
                        @Suppress("DEPRECATION")
                        info.number
                    }
                    if (!rawNumber.isNullOrBlank()) {
                        SimEntry(
                            number = rawNumber,
                            carrierName = info.carrierName?.toString(),
                            simSlotIndex = info.simSlotIndex,
                            subscriptionId = info.subscriptionId
                        )
                    } else {
                        null
                    }
                }
            } else {
                emptyList()
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Missing permission to read subscription info: ${e.message}")
            emptyList()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to query SubscriptionManager: ${e.message}")
            emptyList()
        }

        entries.addAll(nowEntries)

        if (entries.isEmpty()) {
            try {
                val telephonyManager = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                @Suppress("DEPRECATION")
                val line1Number = telephonyManager?.line1Number
                if (!line1Number.isNullOrBlank()) {
                    entries.add(
                        SimEntry(
                            number = line1Number,
                            carrierName = telephonyManager?.networkOperatorName,
                            simSlotIndex = 0,
                            subscriptionId = -1
                        )
                    )
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "Missing permission to read TelephonyManager line1Number: ${e.message}")
            } catch (e: Exception) {
                Log.w(TAG, "Failed to query TelephonyManager: ${e.message}")
            }
        }

        return entries
    }

    private fun buildPhoneNumberInfos(): List<PhoneNumberInfo> {
        val now = System.currentTimeMillis()
        return queryActiveSimEntries().map { entry ->
            PhoneNumberInfo().apply {
                resultType = 1
                number = entry.number
                verificationTimeMillis = now
                data = Bundle().apply {
                    if (!entry.carrierName.isNullOrBlank()) {
                        putString("carrier_name", entry.carrierName)
                    }
                    putInt("sim_slot_index", entry.simSlotIndex)
                    putInt("subscription_id", entry.subscriptionId)
                }
            }
        }
    }

    override fun verifyPhoneNumberSingleUse(callbacks: IConstellationCallbacks, params: Bundle?) {
        Log.d(TAG, "verifyPhoneNumberSingleUse(pkg=$packageName)")
        callbacks.onPhoneNumberVerified(Status.SUCCESS, buildPhoneNumberInfos())
    }

    override fun verifyPhoneNumber(callbacks: IConstellationCallbacks, params: Bundle?) {
        Log.d(TAG, "verifyPhoneNumber(pkg=$packageName)")
        callbacks.onPhoneNumberVerified(Status.SUCCESS, buildPhoneNumberInfos())
    }

    override fun verifyPhoneNumberWithRequest(callbacks: IConstellationCallbacks, request: VerifyPhoneNumberRequest) {
        Log.d(TAG, "verifyPhoneNumberWithRequest(pkg=$packageName, policyId=${request.policyId})")
        val now = System.currentTimeMillis()
        val allowedSubIds = request.subscriptionIds?.toSet()
        val verifications = queryActiveSimEntries()
            .filter { allowedSubIds.isNullOrEmpty() || it.subscriptionId in allowedSubIds }
            .map { entry ->
                PhoneNumberVerification().apply {
                    number = entry.number
                    verificationTimeMillis = now
                    verificationMethod = 1
                    verificationState = 1
                    carrierName = entry.carrierName
                    simSlotIndex = entry.simSlotIndex
                    imsiHash = entry.subscriptionId.toLong()
                    data = Bundle().apply {
                        putInt("subscription_id", entry.subscriptionId)
                    }
                }
            }
            .toTypedArray()

        val response = VerifyPhoneNumberResponse().apply {
            phoneNumberVerifications = verifications
            data = Bundle()
        }
        callbacks.onVerifyPhoneNumberResponse(Status.SUCCESS, response)
    }

    override fun getIidToken(callbacks: IConstellationCallbacks, request: GetIidTokenRequest) {
        Log.d(TAG, "getIidToken(pkg=$packageName, id=${request.id})")
        val tokenKey = "${packageName}_iid_token"
        val token = prefs.getString(tokenKey, null)?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(tokenKey, it).apply()
        }
        val response = GetIidTokenResponse().apply {
            iidToken = token
            iidTokenType = "constellation"
            signature = ByteArray(0)
            expirationTimeMillis = System.currentTimeMillis() + IID_TOKEN_EXPIRATION_MS
        }
        callbacks.onIidTokenGenerated(Status.SUCCESS, response)
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
        warnOnTransactionIssues(code, reply, flags, TAG) {
            super.onTransact(code, data, reply, flags)
        }
}
