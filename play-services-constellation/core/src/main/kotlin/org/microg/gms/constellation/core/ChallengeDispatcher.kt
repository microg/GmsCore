/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.content.Context
import android.util.Log
import org.microg.gms.constellation.core.proto.Challenge
import org.microg.gms.constellation.core.proto.ChallengeResponse
import org.microg.gms.constellation.core.proto.FlashCallChallengeResponse
import org.microg.gms.constellation.core.proto.VerificationMethod

private const val TAG = "ChallengeDispatcher"

class ChallengeDispatcher(
    context: Context,
    private val ts43Verifier: Ts43EntitlementVerifier = Ts43EntitlementVerifier(context),
    private val carrierIdVerifier: CarrierIdChallengeVerifier = CarrierIdChallengeVerifier(context),
    private val mtSmsVerifier: MtSmsChallengeVerifier = MtSmsChallengeVerifier(context),
    private val moSmsVerifier: MoSmsChallengeVerifier = MoSmsChallengeVerifier(context),
    private val registeredSmsVerifier: RegisteredSmsChallengeVerifier = RegisteredSmsChallengeVerifier(context)
) {

    suspend fun handleChallenge(challenge: Challenge, sim: SimDescriptor?): ChallengeResponse {
        Log.d(TAG, "Dispatching verification challenge: type=${challenge.type}")
        return when (challenge.type) {
            VerificationMethod.TS43 -> {
                val ts43 = challenge.ts43_challenge
                if (ts43 != null) {
                    ChallengeResponse(ts43_challenge_response = ts43Verifier.execute(ts43, sim))
                } else {
                    ChallengeResponse()
                }
            }
            VerificationMethod.CARRIER_ID -> {
                val carrierId = challenge.carrier_id_challenge
                if (carrierId != null) {
                    ChallengeResponse(carrier_id_response = carrierIdVerifier.execute(carrierId, sim))
                } else {
                    ChallengeResponse()
                }
            }
            VerificationMethod.MT_SMS -> {
                val mt = challenge.mt_challenge
                if (mt != null) {
                    ChallengeResponse(mt_response = mtSmsVerifier.execute(mt))
                } else {
                    ChallengeResponse()
                }
            }
            VerificationMethod.MO_SMS -> {
                val mo = challenge.mo_challenge
                if (mo != null) {
                    ChallengeResponse(mo_response = moSmsVerifier.execute(mo, sim))
                } else {
                    ChallengeResponse()
                }
            }
            VerificationMethod.REGISTERED_SMS -> {
                val reg = challenge.registered_sms_challenge
                if (reg != null) {
                    ChallengeResponse(registered_sms_response = registeredSmsVerifier.execute(reg))
                } else {
                    ChallengeResponse()
                }
            }
            VerificationMethod.FLASH_CALL -> ChallengeResponse(
                flash_call_response = FlashCallChallengeResponse(
                    error = FlashCallChallengeResponse.Error.API_NOT_AVAILABLE
                )
            )
            else -> ChallengeResponse()
        }
    }
}
