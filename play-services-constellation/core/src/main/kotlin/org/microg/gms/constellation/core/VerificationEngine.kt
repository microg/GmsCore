/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.util.Log
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.constellation.GetIidTokenRequest
import com.google.android.gms.constellation.GetIidTokenResponse
import com.google.android.gms.constellation.GetPnvCapabilitiesRequest
import com.google.android.gms.constellation.GetPnvCapabilitiesResponse
import com.google.android.gms.constellation.PhoneNumberInfo
import com.google.android.gms.constellation.VerifyPhoneNumberRequest
import com.google.android.gms.constellation.VerifyPhoneNumberResponse
import org.microg.gms.constellation.core.proto.ChallengePreference
import org.microg.gms.constellation.core.proto.ConsistencyOption
import org.microg.gms.constellation.core.proto.GetVerifiedPhoneNumbersRequest
import org.microg.gms.constellation.core.proto.IdTokenRequest
import org.microg.gms.constellation.core.proto.Param
import org.microg.gms.constellation.core.proto.ProceedRequest
import org.microg.gms.constellation.core.proto.RequestInfo
import org.microg.gms.constellation.core.proto.RequestTrigger
import org.microg.gms.constellation.core.proto.SyncRequest
import org.microg.gms.constellation.core.proto.TokenOption
import org.microg.gms.constellation.core.proto.Verification
import org.microg.gms.constellation.core.proto.VerificationAssociation
import org.microg.gms.constellation.core.proto.VerificationMethod
import org.microg.gms.constellation.core.proto.VerificationParam
import org.microg.gms.constellation.core.proto.VerificationPolicy
import org.microg.gms.utils.digest
import org.microg.gms.utils.getCertificates
import java.util.UUID

private const val TAG = "ConstellationEngine"

class VerificationEngine(
    private val context: Context,
    private val transport: ConstellationTransport = ConstellationTransport(context),
    private val challengeDispatcher: ChallengeDispatcher = ChallengeDispatcher(context)
) {
    private val storage: ConstellationStorage get() = transport.storage
    private val credentials: ConstellationCredentials get() = transport.credentials
    private val signalCollector: DeviceSignalCollector get() = transport.signalCollector

    suspend fun verifyPhoneNumber(
        callingPackage: String,
        request: VerifyPhoneNumberRequest?
    ): Pair<Status, VerifyPhoneNumberResponse> {
        if (!ConstellationPreferences.isEnabled(context)) {
            return Status(CommonStatusCodes.API_NOT_CONNECTED, "Phone number verification disabled") to
                VerifyPhoneNumberResponse(emptyArray(), Bundle())
        }
        val activeSims = signalCollector.collectActiveSims()
        if (activeSims.isEmpty() && request?.targetedSims.isNullOrEmpty()) {
            return Status.SUCCESS to VerifyPhoneNumberResponse(emptyArray(), Bundle())
        }

        val sessionId = UUID.randomUUID().toString()
        val iidToken = credentials.getIidToken(ConstellationCredentials.DEFAULT_SENDER_ID)
        val header = transport.buildRequestHeader(
            iidToken = iidToken,
            rpcName = "Sync",
            sessionId = sessionId,
            triggerType = RequestTrigger.Type.TRIGGER_API_CALL,
            sims = activeSims
        )

        val simTargets = resolveTargets(activeSims, request?.targetedSims)
        val policy = buildPolicy(callingPackage, request)
        val apiParams = extractParams(request?.extras)
        val challengePref = buildChallengePreference(request?.verificationMethodsValues)

        val verificationRequests = simTargets.map { (sim, hint) ->
            Verification(
                association = VerificationAssociation(sim = signalCollector.buildSimAssociation(sim, hint)),
                status = Verification.Status.STATUS_NONE,
                telephony_info = signalCollector.buildTelephonyInfo(sim, activeSims.size),
                api_params = apiParams,
                challenge_preference = challengePref,
                structured_api_params = policy
            )
        }

        val syncResponse = transport.sync(
            SyncRequest(
                verifications = verificationRequests,
                header_ = header,
                verification_tokens = storage.getVerificationTokens()
            )
        )

        val resolvedVerifications = mutableListOf<Verification>()
        for (entry in syncResponse.responses) {
            val initial = entry.verification ?: continue
            val completed = drivePendingVerification(initial, activeSims, iidToken, sessionId)
            resolvedVerifications.add(completed)
        }

        val clientVerifications = mutableListOf<VerifyPhoneNumberResponse.PhoneNumberVerification>()
        val cachedRecords = mutableListOf<CachedVerifiedNumber>()
        val nowMillis = System.currentTimeMillis()
        val includeUnverified = request?.includeUnverified ?: false

        for (v in resolvedVerifications) {
            val statusCode = VerificationStatusMapper.toClientStatus(v.status)
            val simSlot = v.association?.sim?.sim_slot?.slot_index ?: -1
            val method = VerificationStatusMapper.toClientMethod(
                v.verification_info?.challenge_method ?: v.unverified_info?.challenge_method
            )
            val number = v.verification_info?.phone_number?.takeIf { it.isNotBlank() }
            val verifiedTimeMs = VerificationStatusMapper.timestampToMillis(v.verification_info?.verification_time)
            val retryAfterMs = VerificationStatusMapper.timestampToMillis(v.unverified_info?.retry_after_time)
            val retryAfterSec = if (retryAfterMs > nowMillis) (retryAfterMs - nowMillis) / 1000L else 0L

            if (statusCode == VerificationStatusMapper.CLIENT_STATUS_VERIFIED && number != null) {
                cachedRecords.add(
                    CachedVerifiedNumber(
                        phoneNumber = number,
                        verificationTimeMillis = if (verifiedTimeMs > 0L) verifiedTimeMs else nowMillis,
                        simSlot = simSlot,
                        methodValue = method
                    )
                )
            }

            if (includeUnverified || statusCode == VerificationStatusMapper.CLIENT_STATUS_VERIFIED) {
                val itemExtras = Bundle()
                v.association?.sim?.sim_info?.imsi?.firstOrNull()?.let { itemExtras.putString("imsi", it) }
                request?.policyId?.let { itemExtras.putString("policy_id", it) }
                clientVerifications.add(
                    VerifyPhoneNumberResponse.PhoneNumberVerification(
                        number,
                        verifiedTimeMs,
                        method,
                        simSlot,
                        null,
                        itemExtras,
                        statusCode,
                        retryAfterSec
                    )
                )
            }
        }

        if (cachedRecords.isNotEmpty()) {
            storage.saveVerifiedNumbers(cachedRecords)
        }

        return Status.SUCCESS to VerifyPhoneNumberResponse(clientVerifications.toTypedArray(), Bundle())
    }

    suspend fun verifyPhoneNumberV1(
        callingPackage: String,
        bundle: Bundle?,
        singleUse: Boolean
    ): Pair<Status, List<PhoneNumberInfo>> {
        if (!ConstellationPreferences.isEnabled(context)) {
            return Status(CommonStatusCodes.API_NOT_CONNECTED, "Phone number verification disabled") to emptyList()
        }

        val policyId = bundle?.getString("policy_id").orEmpty()
        val tokenNonce = bundle?.getString("token_nonce") ?: bundle?.getString("nonce")
        val sessionId = UUID.randomUUID().toString()
        val iidToken = credentials.getIidToken(ConstellationCredentials.DEFAULT_SENDER_ID)
        val dgSignals = credentials.fetchDroidGuardSignals(iidToken, "GetVerifiedPhoneNumbers")
        val certHash = getPackageCertHash(callingPackage)

        val tokenOption = if (!tokenNonce.isNullOrBlank() || !certHash.isNullOrBlank()) {
            TokenOption(
                certificate_hash = certHash.orEmpty(),
                token_nonce = tokenNonce.orEmpty(),
                package_name = callingPackage
            )
        } else {
            null
        }

        val response = transport.getVerifiedPhoneNumbers(
            GetVerifiedPhoneNumbersRequest(
                session_id = sessionId,
                iid_token_auth = credentials.buildIidTokenAuth(iidToken),
                phone_number_selections = listOf(
                    GetVerifiedPhoneNumbersRequest.PhoneNumberSelection.CONSTELLATION,
                    GetVerifiedPhoneNumbersRequest.PhoneNumberSelection.RCS
                ),
                token_option = tokenOption,
                droidguard_result = dgSignals?.droidguard_result.orEmpty(),
                consistency_option = ConsistencyOption(
                    consistency = if (singleUse) {
                        ConsistencyOption.Consistency.STRONG
                    } else {
                        ConsistencyOption.Consistency.STALE
                    }
                ),
                request_info = if (policyId.isNotEmpty()) RequestInfo(policy_id = policyId) else null
            )
        )

        if (response.phone_numbers.isNotEmpty()) {
            val infos = response.phone_numbers.map { entry ->
                val extras = Bundle().apply {
                    if (entry.id_token.isNotEmpty()) putString("id_token", entry.id_token)
                }
                PhoneNumberInfo(
                    1,
                    entry.phone_number,
                    VerificationStatusMapper.timestampToMillis(entry.verification_time),
                    extras
                )
            }
            return Status.SUCCESS to infos
        }

        // Fall back to active Sync verification when server has no cached verified numbers yet.
        val v2Request = VerifyPhoneNumberRequest(
            policyId.ifEmpty { null },
            0L,
            null,
            bundle,
            null,
            false,
            1,
            null
        )
        val (status, v2Response) = verifyPhoneNumber(callingPackage, v2Request)
        val infos = v2Response.verifications.orEmpty()
            .filter { !it.phoneNumber.isNullOrBlank() }
            .map { v ->
                PhoneNumberInfo(1, v.phoneNumber, v.timestampMillis, v.extras)
            }
        return status to infos
    }

    suspend fun getIidToken(request: GetIidTokenRequest?): Pair<Status, GetIidTokenResponse?> {
        if (!ConstellationPreferences.isEnabled(context)) {
            return Status(CommonStatusCodes.API_NOT_CONNECTED, "Phone number verification disabled") to null
        }
        val senderId = request?.projectNumber?.takeIf { it > 0L }?.toString()
            ?: ConstellationCredentials.DEFAULT_SENDER_ID
        val token = credentials.getIidToken(senderId)
        val signed = credentials.signPayload(token)
        return Status.SUCCESS to GetIidTokenResponse(
            signed.iidToken,
            "",
            signed.signature,
            signed.timestampMillis
        )
    }

    fun getPnvCapabilities(request: GetPnvCapabilitiesRequest?): Pair<Status, GetPnvCapabilitiesResponse> {
        if (!ConstellationPreferences.isEnabled(context)) {
            return Status(CommonStatusCodes.API_NOT_CONNECTED, "Phone number verification disabled") to
                GetPnvCapabilitiesResponse(emptyList())
        }
        val allSims = signalCollector.collectActiveSims()
        val slotFilter = request?.simSlotIndices?.toSet()
        val filteredSims = if (slotFilter.isNullOrEmpty()) {
            allSims
        } else {
            allSims.filter { it.slotIndex in slotFilter }
        }
        val requestedMethods = request?.verificationTypes?.takeIf { it.isNotEmpty() }
            ?: listOf(
                VerificationStatusMapper.CLIENT_METHOD_TS43,
                VerificationMethod.CARRIER_ID.value,
                VerificationMethod.MT_SMS.value,
                VerificationMethod.MO_SMS.value,
                VerificationMethod.REGISTERED_SMS.value
            )

        val simCapabilities = filteredSims.map { sim ->
            val verCaps = requestedMethods.map { clientMethod ->
                val protoMethod = VerificationStatusMapper.fromClientMethod(clientMethod)
                val supported = isMethodSupported(protoMethod, sim)
                GetPnvCapabilitiesResponse.VerificationCapability(
                    clientMethod,
                    if (supported) CAPABILITY_SUPPORTED else CAPABILITY_UNSUPPORTED
                )
            }
            GetPnvCapabilitiesResponse.SimCapability(
                sim.slotIndex,
                sim.imsi?.let { DeviceSignalCollector.sha256Hex(it) }.orEmpty(),
                sim.carrierId,
                sim.simOperatorName.orEmpty(),
                verCaps
            )
        }
        return Status.SUCCESS to GetPnvCapabilitiesResponse(simCapabilities)
    }

    private suspend fun drivePendingVerification(
        initial: Verification,
        activeSims: List<SimDescriptor>,
        iidToken: String,
        sessionId: String
    ): Verification {
        var current = initial
        var rounds = 0
        while (current.status == Verification.Status.STATUS_PENDING && rounds < MAX_CHALLENGE_ROUNDS) {
            val challenge = current.pending_verification_info?.challenge ?: break
            rounds++
            val sim = matchSim(current, activeSims)
            val challengeResponse = challengeDispatcher.handleChallenge(challenge, sim)
            val proceedHeader = transport.buildRequestHeader(
                iidToken = iidToken,
                rpcName = "Proceed",
                sessionId = sessionId,
                triggerType = RequestTrigger.Type.TRIGGER_API_CALL,
                sims = activeSims
            )
            val proceedResp = transport.proceed(
                ProceedRequest(
                    verification = current,
                    challenge_response = challengeResponse,
                    header_ = proceedHeader
                )
            )
            current = proceedResp.verification ?: break
        }
        return current
    }

    private fun matchSim(verification: Verification, activeSims: List<SimDescriptor>): SimDescriptor? {
        val simAssoc = verification.association?.sim ?: return activeSims.firstOrNull()
        val slot = simAssoc.sim_slot
        if (slot != null) {
            if (slot.subscription_id > 0) {
                activeSims.firstOrNull { it.subscriptionId == slot.subscription_id }?.let { return it }
            }
            activeSims.firstOrNull { it.slotIndex == slot.slot_index }?.let { return it }
        }
        val targetImsis = simAssoc.sim_info?.imsi.orEmpty().toSet()
        if (targetImsis.isNotEmpty()) {
            activeSims.firstOrNull { it.imsi != null && it.imsi in targetImsis }?.let { return it }
        }
        return activeSims.firstOrNull()
    }

    private fun resolveTargets(
        activeSims: List<SimDescriptor>,
        targeted: List<VerifyPhoneNumberRequest.ImsiRequest>?
    ): List<Pair<SimDescriptor, String?>> {
        if (targeted.isNullOrEmpty()) {
            return activeSims.map { it to null }
        }
        val result = mutableListOf<Pair<SimDescriptor, String?>>()
        for (req in targeted) {
            val matched = activeSims.firstOrNull { !req.imsi.isNullOrBlank() && it.imsi == req.imsi }
            if (matched != null) {
                result.add(matched to req.phoneNumberHint)
            } else {
                result.add(
                    SimDescriptor(
                        slotIndex = 0,
                        subscriptionId = -1,
                        imsi = req.imsi,
                        iccid = null,
                        carrierId = -1,
                        simOperator = null,
                        simOperatorName = null,
                        simCountryIso = null,
                        networkOperator = null,
                        networkOperatorName = null,
                        networkCountryIso = null,
                        groupIdLevel1 = null,
                        readablePhoneNumber = req.phoneNumberHint,
                        isEmbedded = false,
                        isRoaming = false,
                        simState = 0,
                        phoneType = 0
                    ) to req.phoneNumberHint
                )
            }
        }
        return result
    }

    private fun buildPolicy(callingPackage: String, request: VerifyPhoneNumberRequest?): VerificationPolicy {
        val certHash = getPackageCertHash(callingPackage).orEmpty()
        val idTokenReq = request?.idTokenRequest?.let { req ->
            IdTokenRequest(
                certificate_hash = certHash,
                token_nonce = req.idToken.orEmpty()
            )
        }
        val params = extractVerificationParams(request?.extras)
        return VerificationPolicy(
            policy_id = request?.policyId.orEmpty(),
            id_token_request = idTokenReq,
            calling_package = callingPackage,
            params = params
        )
    }

    private fun buildChallengePreference(requestedClientMethods: List<Int>?): ChallengePreference {
        val methods = if (!requestedClientMethods.isNullOrEmpty()) {
            requestedClientMethods
                .map { VerificationStatusMapper.fromClientMethod(it) }
                .filter { it != VerificationMethod.UNKNOWN }
                .distinct()
        } else {
            buildList {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    add(VerificationMethod.TS43)
                    add(VerificationMethod.CARRIER_ID)
                }
                add(VerificationMethod.IMSI_LOOKUP)
                if (signalCollector.hasReceiveSms()) {
                    add(VerificationMethod.MT_SMS)
                    add(VerificationMethod.REGISTERED_SMS)
                }
                if (signalCollector.hasSendSms()) {
                    add(VerificationMethod.MO_SMS)
                }
            }
        }
        return ChallengePreference(capabilities = methods)
    }

    private fun isMethodSupported(method: VerificationMethod, sim: SimDescriptor): Boolean = when (method) {
        VerificationMethod.TS43, VerificationMethod.CARRIER_ID ->
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !sim.imsi.isNullOrBlank()
        VerificationMethod.IMSI_LOOKUP -> !sim.imsi.isNullOrBlank()
        VerificationMethod.MT_SMS, VerificationMethod.REGISTERED_SMS -> signalCollector.hasReceiveSms()
        VerificationMethod.MO_SMS -> signalCollector.hasSendSms()
        else -> false
    }

    private fun getPackageCertHash(packageName: String): String? {
        return try {
            val digest = context.packageManager.getCertificates(packageName).firstOrNull()?.digest("SHA-256")
            digest?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read certificate hash for $packageName")
            null
        }
    }

    private fun extractParams(extras: Bundle?): List<Param> {
        if (extras == null || extras.isEmpty) return emptyList()
        val result = mutableListOf<Param>()
        for (key in extras.keySet()) {
            @Suppress("DEPRECATION")
            val value = extras.get(key) ?: continue
            result.add(Param(key = key, value_ = value.toString()))
        }
        return result
    }

    private fun extractVerificationParams(extras: Bundle?): List<VerificationParam> {
        if (extras == null || extras.isEmpty) return emptyList()
        val result = mutableListOf<VerificationParam>()
        for (key in extras.keySet()) {
            @Suppress("DEPRECATION")
            val value = extras.get(key) ?: continue
            result.add(VerificationParam(key = key, value_ = value.toString()))
        }
        return result
    }

    companion object {
        private const val MAX_CHALLENGE_ROUNDS = 5
        private const val CAPABILITY_UNSUPPORTED = 0
        private const val CAPABILITY_SUPPORTED = 1
    }
}
