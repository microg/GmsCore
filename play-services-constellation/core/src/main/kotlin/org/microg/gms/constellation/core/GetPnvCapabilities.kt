/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Base64
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.getSystemService
import com.google.android.gms.common.api.ApiMetadata
import com.google.android.gms.common.api.Status
import com.google.android.gms.constellation.GetPnvCapabilitiesRequest
import com.google.android.gms.constellation.GetPnvCapabilitiesResponse
import com.google.android.gms.constellation.GetPnvCapabilitiesResponse.SimCapability
import com.google.android.gms.constellation.VerificationStatus
import com.google.android.gms.constellation.internal.IConstellationCallbacks
import com.google.android.gms.constellation.verificationCapability
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

private const val TAG = "GetPnvCapabilities"

@SuppressLint("HardwareIds", "MissingPermission")
@RequiresApi(Build.VERSION_CODES.LOLLIPOP_MR1)
suspend fun handleGetPnvCapabilities(
    context: Context,
    callbacks: IConstellationCallbacks,
    request: GetPnvCapabilitiesRequest
) = withContext(Dispatchers.IO) {
    try {
        val baseTelephonyManager = context.getSystemService<TelephonyManager>()
            ?: throw IllegalStateException("TelephonyManager unavailable")
        val subscriptionManager = context.getSystemService<SubscriptionManager>()
            ?: throw IllegalStateException("SubscriptionManager unavailable")

        val simCapabilities = subscriptionManager.activeSubscriptionInfoList
            .orEmpty()
            .filter { request.simSlotIndices.isEmpty() || it.simSlotIndex in request.simSlotIndices }
            .map { info ->
                val telephonyManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    baseTelephonyManager.createForSubscriptionId(info.subscriptionId)
                } else {
                    baseTelephonyManager
                }

                val carrierId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    telephonyManager.simCarrierId
                } else {
                    0
                }

                val verificationCapabilities = if (9 in request.verificationTypes) {
                    val capabilityStatus = when {
                        !ConstellationPhenotypes.FPNV_ALLOWED_CARRIER_IDS.contains(carrierId) ->
                            VerificationStatus.UNSUPPORTED_CARRIER
                        telephonyManager.simState != TelephonyManager.SIM_STATE_READY ->
                            VerificationStatus.UNSUPPORTED_SIM_NOT_READY
                        else -> VerificationStatus.SUPPORTED
                    }
                    listOf(verificationCapability(9, capabilityStatus))
                } else {
                    emptyList()
                }

                val rawImsi = runCatching { telephonyManager.subscriberId }.getOrNull().orEmpty()
                val subscriberIdDigest = MessageDigest.getInstance("SHA-256")
                    .digest(rawImsi.toByteArray(StandardCharsets.UTF_8))
                val subscriberIdDigestEncoded =
                    Base64.encodeToString(subscriberIdDigest, Base64.NO_WRAP)

                SimCapability(
                    info.simSlotIndex,
                    subscriberIdDigestEncoded,
                    carrierId,
                    telephonyManager.simOperatorName.orEmpty(),
                    verificationCapabilities
                )
            }

        callbacks.onGetPnvCapabilitiesCompleted(
            Status.SUCCESS,
            GetPnvCapabilitiesResponse(simCapabilities),
            ApiMetadata.DEFAULT
        )
    } catch (e: SecurityException) {
        Log.w(TAG, "getPnvCapabilities missing telephony permission", e)
        callbacks.onGetPnvCapabilitiesCompleted(
            Status(5000),
            GetPnvCapabilitiesResponse(emptyList()),
            ApiMetadata.DEFAULT
        )
    } catch (e: Exception) {
        Log.e(TAG, "getPnvCapabilities failed", e)
        callbacks.onGetPnvCapabilitiesCompleted(
            Status.INTERNAL_ERROR,
            GetPnvCapabilitiesResponse(emptyList()),
            ApiMetadata.DEFAULT
        )
    }
}
