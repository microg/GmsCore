/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.TelephonyManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.microg.gms.constellation.core.proto.CarrierIdChallenge
import org.microg.gms.constellation.core.proto.CarrierIdChallengeResponse
import org.microg.gms.constellation.core.proto.CarrierIdError

private const val TAG = "CarrierIdVerifier"

class CarrierIdChallengeVerifier(private val context: Context) {

    @SuppressLint("MissingPermission")
    suspend fun execute(challenge: CarrierIdChallenge, sim: SimDescriptor?): CarrierIdChallengeResponse = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return@withContext CarrierIdChallengeResponse(
                carrier_id_error = CarrierIdError.CARRIER_ID_ERROR_NOT_SUPPORTED
            )
        }
        if (sim == null) {
            return@withContext CarrierIdChallengeResponse(
                carrier_id_error = CarrierIdError.CARRIER_ID_ERROR_NO_SIM
            )
        }
        if (challenge.isim_request.isBlank()) {
            return@withContext CarrierIdChallengeResponse(
                carrier_id_error = CarrierIdError.CARRIER_ID_ERROR_INVALID_ARGUMENT
            )
        }

        val baseTm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            ?: return@withContext CarrierIdChallengeResponse(
                carrier_id_error = CarrierIdError.CARRIER_ID_ERROR_UNABLE_TO_READ_SUBSCRIPTION
            )
        val tm = if (sim.subscriptionId > 0) baseTm.createForSubscriptionId(sim.subscriptionId) else baseTm

        val appType = if (challenge.app_type > 0) challenge.app_type else TelephonyManager.APPTYPE_ISIM
        val authType = if (challenge.auth_type > 0) challenge.auth_type else TelephonyManager.AUTHTYPE_EAP_AKA

        try {
            val response = tm.getIccAuthentication(appType, authType, challenge.isim_request)
            if (response.isNullOrEmpty()) {
                CarrierIdChallengeResponse(carrier_id_error = CarrierIdError.CARRIER_ID_ERROR_NULL_RESPONSE)
            } else {
                CarrierIdChallengeResponse(
                    isim_response = response,
                    carrier_id_error = CarrierIdError.CARRIER_ID_ERROR_NO_ERROR
                )
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Carrier ID ICC authentication not permitted")
            CarrierIdChallengeResponse(carrier_id_error = CarrierIdError.CARRIER_ID_ERROR_NOT_SUPPORTED)
        } catch (e: UnsupportedOperationException) {
            Log.w(TAG, "Carrier ID ICC authentication unsupported on device")
            CarrierIdChallengeResponse(carrier_id_error = CarrierIdError.CARRIER_ID_ERROR_NOT_SUPPORTED)
        } catch (e: Exception) {
            Log.w(TAG, "Carrier ID challenge failed: ${e.javaClass.simpleName}")
            CarrierIdChallengeResponse(carrier_id_error = CarrierIdError.CARRIER_ID_ERROR_INTERNAL_ERROR)
        }
    }
}
