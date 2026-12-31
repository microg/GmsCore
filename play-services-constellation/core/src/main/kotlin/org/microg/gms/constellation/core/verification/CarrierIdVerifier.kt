/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

@file:RequiresApi(Build.VERSION_CODES.N)

package org.microg.gms.constellation.core.verification

import android.content.Context
import android.os.Build
import android.telephony.TelephonyManager
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.getSystemService
import org.microg.gms.constellation.core.proto.CarrierIdChallengeResponse
import org.microg.gms.constellation.core.proto.CarrierIdError
import org.microg.gms.constellation.core.proto.Challenge
import org.microg.gms.constellation.core.proto.ChallengeResponse

private const val TAG = "CarrierIdVerifier"

internal data class CarrierIdSession(
    val challengeId: String,
    val subId: Int,
    var attempts: Int = 0
) {
    fun matches(challengeId: String, subId: Int): Boolean =
        this.challengeId == challengeId && this.subId == subId
}

fun Challenge.verifyCarrierId(context: Context, subId: Int): ChallengeResponse {
    val carrierChallenge = carrier_id_challenge ?: return carrierIdFailure(
        CarrierIdError.CARRIER_ID_ERROR_UNKNOWN_ERROR,
        "Carrier challenge missing"
    )
    val challengeData = carrierChallenge.isim_request.takeIf { it.isNotEmpty() }
        ?: return carrierIdFailure(
            CarrierIdError.CARRIER_ID_ERROR_UNKNOWN_ERROR,
            "ISIM challenge payload empty"
        )
    if (subId == -1) {
        return carrierIdFailure(CarrierIdError.CARRIER_ID_ERROR_NO_SIM, "No active SIM subscription")
    }
    if (challengeData.startsWith("[ts43]")) {
        return carrierIdFailure(
            CarrierIdError.CARRIER_ID_ERROR_NOT_SUPPORTED,
            "TS43-prefixed Carrier ID challenge requires TS43 route"
        )
    }

    val telephonyManager = context.getSystemService<TelephonyManager>()
        ?: return carrierIdFailure(
            CarrierIdError.CARRIER_ID_ERROR_NOT_SUPPORTED,
            "TelephonyManager unavailable"
        )
    val targetManager = telephonyManager.createForSubscriptionId(subId)
    val appType = carrierChallenge.app_type.takeIf { it != 0 } ?: TelephonyManager.APPTYPE_USIM

    return try {
        val response = targetManager.getIccAuthentication(appType, carrierChallenge.auth_type, challengeData)
        if (response.isNullOrEmpty()) {
            carrierIdFailure(CarrierIdError.CARRIER_ID_ERROR_NULL_RESPONSE, "Null ICC auth response")
        } else {
            ChallengeResponse(
                carrier_id_response = CarrierIdChallengeResponse(
                    isim_response = response,
                    carrier_id_error = CarrierIdError.CARRIER_ID_ERROR_NO_ERROR
                )
            )
        }
    } catch (e: SecurityException) {
        Log.w(TAG, "Unprivileged ICC auth denied; allowing server fallback to SMS challenge", e)
        carrierIdFailure(CarrierIdError.CARRIER_ID_ERROR_UNABLE_TO_READ_SUBSCRIPTION, "SecurityException")
    } catch (e: UnsupportedOperationException) {
        carrierIdFailure(CarrierIdError.CARRIER_ID_ERROR_NOT_SUPPORTED, "UnsupportedOperationException")
    } catch (e: Exception) {
        Log.w(TAG, "Carrier ID ICC authentication failed", e)
        carrierIdFailure(CarrierIdError.CARRIER_ID_ERROR_REFLECTION_ERROR, "Platform error")
    }
}

fun retryExceededCarrierId(): ChallengeResponse = carrierIdFailure(
    CarrierIdError.CARRIER_ID_ERROR_RETRY_ATTEMPT_EXCEEDED,
    "Carrier ID retry budget exhausted"
)

private fun carrierIdFailure(error: CarrierIdError, reason: String): ChallengeResponse {
    Log.d(TAG, reason)
    return ChallengeResponse(
        carrier_id_response = CarrierIdChallengeResponse(
            isim_response = "",
            carrier_id_error = error
        )
    )
}
