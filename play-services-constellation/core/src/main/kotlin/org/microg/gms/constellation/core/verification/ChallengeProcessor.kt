/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

@file:RequiresApi(Build.VERSION_CODES.O)

package org.microg.gms.constellation.core.verification

import android.content.Context
import android.os.Build
import android.telephony.SubscriptionInfo
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.delay
import org.microg.gms.constellation.core.ConstellationStateStore
import org.microg.gms.constellation.core.RpcClient
import org.microg.gms.constellation.core.proto.ChallengeResponse
import org.microg.gms.constellation.core.proto.ProceedRequest
import org.microg.gms.constellation.core.proto.RequestHeader
import org.microg.gms.constellation.core.proto.Verification
import org.microg.gms.constellation.core.proto.VerificationMethod
import org.microg.gms.constellation.core.proto.builder.RequestBuildContext
import org.microg.gms.constellation.core.proto.builder.invoke
import org.microg.gms.constellation.core.state

object ChallengeProcessor {
    private const val TAG = "ChallengeProcessor"
    private const val MAX_PROCEED_ROUNDS = 16

    private fun challengeTimeRemainingMillis(verification: Verification): Long? {
        val expiry = verification.pending_verification_info?.challenge?.expiry_time ?: return null
        val targetMillis = expiry.timestamp?.toEpochMilli() ?: return null
        val referenceMillis = expiry.now?.toEpochMilli() ?: return null
        return targetMillis - referenceMillis
    }

    private fun resolveSubscriptionId(
        verification: Verification,
        imsiToInfoMap: Map<String, SubscriptionInfo>
    ): Int {
        val simAssoc = verification.association?.sim
        val explicitSubId = simAssoc?.sim_slot?.subscription_id ?: -1
        if (explicitSubId >= 0) return explicitSubId

        val challengeImsi = simAssoc?.sim_info?.imsi?.firstOrNull()
        if (challengeImsi != null) {
            imsiToInfoMap[challengeImsi]?.let { return it.subscriptionId }
        }
        val slotIndex = simAssoc?.sim_slot?.slot_index ?: -1
        if (slotIndex >= 0) {
            imsiToInfoMap.values.firstOrNull { it.simSlotIndex == slotIndex }?.let {
                return it.subscriptionId
            }
        }
        return imsiToInfoMap.values.firstOrNull()?.subscriptionId ?: -1
    }

    suspend fun process(
        context: Context,
        sessionId: String,
        imsiToInfoMap: Map<String, SubscriptionInfo>,
        buildContext: RequestBuildContext,
        verification: Verification
    ): Verification {
        var currentVerification = verification
        var moSession: MoSmsSession? = null
        var carrierIdSession: CarrierIdSession? = null

        for (attempt in 1..MAX_PROCEED_ROUNDS) {
            if (currentVerification.state != Verification.State.PENDING) {
                return currentVerification
            }

            val challenge = currentVerification.pending_verification_info?.challenge
                ?: return currentVerification
            val challengeId = challenge.challenge_id?.id ?: ""
            val remainingMillis = challengeTimeRemainingMillis(currentVerification)

            if (remainingMillis != null && remainingMillis <= 0L && challenge.type != VerificationMethod.MT_SMS) {
                Log.w(TAG, "Challenge $challengeId expired before round $attempt")
                return currentVerification
            }

            val subId = resolveSubscriptionId(currentVerification, imsiToInfoMap)
            if (challenge.type != VerificationMethod.MO_SMS) {
                moSession = null
            }
            if (challenge.type == VerificationMethod.CARRIER_ID && challenge.ts43_challenge == null) {
                carrierIdSession = carrierIdSession?.takeIf { it.matches(challengeId, subId) }
                    ?: CarrierIdSession(challengeId, subId)
            } else {
                carrierIdSession = null
            }

            val challengeResponse: ChallengeResponse? = when (challenge.type) {
                VerificationMethod.TS43 -> challenge.ts43_challenge?.verify(context, subId)
                VerificationMethod.CARRIER_ID -> {
                    if (challenge.ts43_challenge != null) {
                        challenge.ts43_challenge.verify(context, subId)
                    } else {
                        val session = carrierIdSession!!
                        session.attempts += 1
                        when {
                            session.attempts >= 4 -> return currentVerification
                            session.attempts == 3 -> retryExceededCarrierId()
                            else -> challenge.verifyCarrierId(context, subId)
                        }
                    }
                }
                VerificationMethod.MT_SMS -> challenge.mt_challenge?.verify(subId, remainingMillis)
                VerificationMethod.MO_SMS -> challenge.mo_challenge?.let { moChallenge ->
                    val existing = moSession
                    if (existing == null || !existing.matches(challengeId, subId)) {
                        moChallenge.startSession(context, challengeId, subId).also {
                            moSession = it
                        }.response
                    } else {
                        val delayMillis = existing.nextPollingDelayMillis(remainingMillis)
                        if (delayMillis > 0L) delay(delayMillis)
                        existing.response
                    }
                }
                VerificationMethod.REGISTERED_SMS ->
                    challenge.registered_sms_challenge?.verify(context, subId)
                else -> {
                    Log.w(TAG, "Unsupported verification challenge method=${challenge.type}")
                    null
                }
            }

            if (challengeResponse == null) {
                return currentVerification
            }

            val proceedResponse = RpcClient.executeWithDroidGuardRetry(context, "proceed") { stripSignals ->
                val proceedHeader = RequestHeader(
                    context = context,
                    sessionId = sessionId,
                    buildContext = buildContext,
                    rpc = "proceed",
                    includeClientAuth = true,
                    omitDroidGuardSignals = stripSignals
                )
                RpcClient.phoneDeviceVerificationClient.Proceed().execute(
                    ProceedRequest(
                        verification = currentVerification,
                        challenge_response = challengeResponse,
                        header_ = proceedHeader
                    )
                )
            }
            ConstellationStateStore.storeProceedResponse(context, proceedResponse)
            currentVerification = proceedResponse.verification ?: currentVerification

            if (challenge.type == VerificationMethod.CARRIER_ID && challenge.ts43_challenge == null) {
                val nextChallenge = currentVerification.pending_verification_info?.challenge
                val isSameCarrierChallenge = nextChallenge?.type == VerificationMethod.CARRIER_ID &&
                    nextChallenge.challenge_id?.id == challengeId &&
                    nextChallenge.ts43_challenge == null
                if (!isSameCarrierChallenge) {
                    carrierIdSession = null
                }
            }
        }

        return currentVerification
    }
}
