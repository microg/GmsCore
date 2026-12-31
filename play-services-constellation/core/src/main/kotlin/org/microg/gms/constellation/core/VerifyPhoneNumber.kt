/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

@file:RequiresApi(Build.VERSION_CODES.O)

package org.microg.gms.constellation.core

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.telephony.SubscriptionInfo
import android.util.Log
import androidx.annotation.RequiresApi
import com.google.android.gms.common.api.ApiMetadata
import com.google.android.gms.common.api.Status
import com.google.android.gms.constellation.PhoneNumberInfo
import com.google.android.gms.constellation.VerifyPhoneNumberRequest
import com.google.android.gms.constellation.VerifyPhoneNumberRequest.IdTokenRequest
import com.google.android.gms.constellation.VerifyPhoneNumberResponse
import com.google.android.gms.constellation.VerifyPhoneNumberResponse.PhoneNumberVerification
import com.google.android.gms.constellation.internal.IConstellationCallbacks
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.microg.gms.common.Constants
import org.microg.gms.constellation.core.proto.AsterismClient
import org.microg.gms.constellation.core.proto.Consent
import org.microg.gms.constellation.core.proto.ConsentVersion
import org.microg.gms.constellation.core.proto.DeviceID
import org.microg.gms.constellation.core.proto.GetConsentRequest
import org.microg.gms.constellation.core.proto.GetConsentResponse
import org.microg.gms.constellation.core.proto.Param
import org.microg.gms.constellation.core.proto.RcsConsent
import org.microg.gms.constellation.core.proto.RequestHeader
import org.microg.gms.constellation.core.proto.SetConsentRequest
import org.microg.gms.constellation.core.proto.SyncRequest
import org.microg.gms.constellation.core.proto.Verification
import org.microg.gms.constellation.core.proto.builder.RequestBuildContext
import org.microg.gms.constellation.core.proto.builder.buildImsiToSubscriptionInfoMap
import org.microg.gms.constellation.core.proto.builder.buildRequestContext
import org.microg.gms.constellation.core.proto.builder.getList
import org.microg.gms.constellation.core.proto.builder.invoke
import org.microg.gms.constellation.core.verification.ChallengeProcessor
import org.microg.gms.constellation.core.verification.MtSmsInboxRegistry
import java.util.UUID

private const val TAG = "VerifyPhoneNumber"

private enum class ReadCallbackMode {
    NONE,
    LEGACY,
    TYPED
}

@Suppress("DEPRECATION")
suspend fun handleVerifyPhoneNumberV1(
    context: Context,
    callbacks: IConstellationCallbacks,
    bundle: Bundle,
    packageName: String?
) {
    val callingPackage =
        packageName ?: bundle.getString("calling_package") ?: Constants.GMS_PACKAGE_NAME
    val extras = Bundle(bundle).apply {
        putString("calling_package", callingPackage)
        putString("calling_api", "verifyPhoneNumber")
    }
    val timeout = when (val timeoutValue = extras.get("timeout")) {
        is Long -> timeoutValue
        is Int -> timeoutValue.toLong()
        else -> 300L
    }
    val request = VerifyPhoneNumberRequest(
        extras.getString("policy_id", ""),
        timeout,
        IdTokenRequest(
            extras.getString("certificate_hash", ""),
            extras.getString("token_nonce", "")
        ),
        extras,
        emptyList(),
        false,
        2,
        emptyList()
    )
    val policyId = bundle.getString("policy_id", "")
    val mode = bundle.getInt("verification_mode", 0)
    val useReadPath = when (mode) {
        0 -> policyId in ConstellationPhenotypes.READ_ONLY_POLICY_IDS
        2 -> ConstellationPhenotypes.ENABLE_READ_FLOW
        else -> false
    }

    handleVerifyPhoneNumberInternal(
        context = context,
        callbacks = callbacks,
        request = request,
        callingPackage = callingPackage,
        readCallbackMode = if (useReadPath) ReadCallbackMode.LEGACY else ReadCallbackMode.NONE,
        legacyCallbackOnFullFlow = true
    )
}

@Suppress("DEPRECATION")
suspend fun handleVerifyPhoneNumberSingleUse(
    context: Context,
    callbacks: IConstellationCallbacks,
    bundle: Bundle,
    packageName: String?
) {
    val callingPackage =
        packageName ?: bundle.getString("calling_package") ?: Constants.GMS_PACKAGE_NAME
    val extras = Bundle(bundle).apply {
        putString("calling_package", callingPackage)
        putString("calling_api", "verifyPhoneNumberSingleUse")
        putString("one_time_verification", "True")
    }
    val timeout = when (val timeoutValue = extras.get("timeout")) {
        is Long -> timeoutValue
        is Int -> timeoutValue.toLong()
        else -> 300L
    }
    val request = VerifyPhoneNumberRequest(
        extras.getString("policy_id", ""),
        timeout,
        IdTokenRequest(
            extras.getString("certificate_hash", ""),
            extras.getString("token_nonce", "")
        ),
        extras,
        emptyList(),
        false,
        2,
        emptyList()
    )

    handleVerifyPhoneNumberInternal(
        context = context,
        callbacks = callbacks,
        request = request,
        callingPackage = callingPackage,
        readCallbackMode = ReadCallbackMode.NONE,
        legacyCallbackOnFullFlow = true
    )
}

suspend fun handleVerifyPhoneNumberRequest(
    context: Context,
    callbacks: IConstellationCallbacks,
    request: VerifyPhoneNumberRequest,
    packageName: String?
) {
    val callingPackage = packageName ?: Constants.GMS_PACKAGE_NAME
    request.extras.putString("calling_api", "verifyPhoneNumber")
    val useReadPath = when (request.apiVersion) {
        0 -> request.policyId in ConstellationPhenotypes.READ_ONLY_POLICY_IDS
        2 -> ConstellationPhenotypes.ENABLE_READ_FLOW
        3 -> request.policyId in ConstellationPhenotypes.POLICY_IDS_ALLOWED_FOR_LOCAL_READ
        else -> false
    }

    handleVerifyPhoneNumberInternal(
        context = context,
        callbacks = callbacks,
        request = request,
        callingPackage = callingPackage,
        readCallbackMode = if (useReadPath) ReadCallbackMode.TYPED else ReadCallbackMode.NONE,
        localReadFallback = request.apiVersion == 3 && useReadPath,
        legacyCallbackOnFullFlow = false
    )
}

private suspend fun handleVerifyPhoneNumberInternal(
    context: Context,
    callbacks: IConstellationCallbacks,
    request: VerifyPhoneNumberRequest,
    callingPackage: String,
    readCallbackMode: ReadCallbackMode,
    localReadFallback: Boolean = false,
    legacyCallbackOnFullFlow: Boolean = false
) {
    var phoneNumbers = emptyList<PhoneNumberInfo>()
    var verifications = emptyArray<PhoneNumberVerification>()

    val status = try {
        if (!ConstellationStateStore.isPhoneNumberVerificationEnabled(context)) {
            throw PhoneNumberVerificationDisabledException()
        }

        when (readCallbackMode) {
            ReadCallbackMode.LEGACY -> {
                phoneNumbers = fetchVerifiedPhoneNumbers(context, request.extras, callingPackage)
                    .map { it.toPhoneNumberInfo() }
                Status.SUCCESS
            }
            ReadCallbackMode.TYPED -> {
                if (localReadFallback) {
                    Log.d(TAG, "Local-read policy requested; resolving via GetVerifiedPhoneNumbers RPC")
                }
                verifications = fetchVerifiedPhoneNumbers(context, request.extras, callingPackage)
                    .map { it.toPhoneNumberVerification() }
                    .toTypedArray()
                Status.SUCCESS
            }
            ReadCallbackMode.NONE -> {
                verifications = runVerificationFlow(context, request, callingPackage)
                Status.SUCCESS
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "verifyPhoneNumber failed", e)
        when {
            e is PhoneNumberVerificationDisabledException -> Status(5000)
            readCallbackMode != ReadCallbackMode.NONE -> Status.INTERNAL_ERROR
            e is GrpcException -> mapGrpcErrorToStatus(e)
            else -> Status.INTERNAL_ERROR
        }
    }

    val successful = status.isSuccess && when (readCallbackMode) {
        ReadCallbackMode.NONE -> verifications.isNotEmpty() &&
            (request.targetedSims.isEmpty() || verifications.size == request.targetedSims.size) &&
            verifications.all {
                it.verificationStatus == Verification.Status.STATUS_VERIFIED.toClientStatus()
            }
        else -> true
    }
    ConstellationStateStore.recordPhoneNumberVerification(context, callingPackage, successful)

    if (readCallbackMode == ReadCallbackMode.LEGACY ||
        (readCallbackMode == ReadCallbackMode.NONE && legacyCallbackOnFullFlow)
    ) {
        if (readCallbackMode != ReadCallbackMode.LEGACY) {
            phoneNumbers = verifications.mapNotNull { it.toLegacyPhoneNumberInfoOrNull() }
        }
        callbacks.onPhoneNumberVerified(status, phoneNumbers, ApiMetadata.DEFAULT)
        return
    }

    callbacks.onPhoneNumberVerificationsCompleted(
        status,
        VerifyPhoneNumberResponse(verifications, Bundle()),
        ApiMetadata.DEFAULT
    )
}

private class PhoneNumberVerificationDisabledException :
    Exception("Phone number verification is disabled")

private fun mapGrpcErrorToStatus(error: GrpcException): Status {
    val statusCode = when (error.grpcStatus) {
        GrpcStatus.RESOURCE_EXHAUSTED -> 5008
        GrpcStatus.DEADLINE_EXCEEDED,
        GrpcStatus.ABORTED,
        GrpcStatus.UNAVAILABLE -> 5007
        GrpcStatus.PERMISSION_DENIED -> 5009
        else -> 5002
    }
    return Status(statusCode, error.message)
}

private suspend fun runVerificationFlow(
    context: Context,
    request: VerifyPhoneNumberRequest,
    callingPackage: String
): Array<PhoneNumberVerification> {
    val sessionId = UUID.randomUUID().toString()
    val imsiToInfoMap = buildImsiToSubscriptionInfoMap(context)
    val buildContext = buildRequestContext(context)

    val asterismClient = when (request.extras.getString("required_consumer_consent")) {
        "RCS" -> AsterismClient.RCS
        else -> AsterismClient.UNKNOWN_CLIENT
    }
    if (request.extras.getString("one_time_verification") != "True" &&
        asterismClient != AsterismClient.UNKNOWN_CLIENT
    ) {
        ensureConsumerConsent(context, buildContext, asterismClient, request.extras, sessionId)
    }

    MtSmsInboxRegistry.prepare(
        context.applicationContext,
        imsiToInfoMap.values.map { it.subscriptionId }
    )
    return try {
        executeSyncFlow(
            context = context,
            sessionId = sessionId,
            request = request,
            buildContext = buildContext,
            imsiToInfoMap = imsiToInfoMap,
            callingPackage = callingPackage
        )
    } finally {
        MtSmsInboxRegistry.dispose()
    }
}

private suspend fun ensureConsumerConsent(
    context: Context,
    buildContext: RequestBuildContext,
    asterismClient: AsterismClient,
    extras: Bundle,
    sessionId: String
) {
    val consent = try {
        getConsent(context, buildContext, asterismClient, sessionId)
    } catch (e: Exception) {
        Log.w(TAG, "Unable to query existing consent before Sync", e)
        null
    }

    val consented = consent?.rcs_consent?.consent == Consent.CONSENTED ||
        consent?.gaia_consents?.any {
            it.asterism_client == asterismClient && it.consent == Consent.CONSENTED
        } == true

    if (!consented) {
        val consentType = parseConsentVersion(extras)
        try {
            RpcClient.executeWithDroidGuardRetry(context, "setConsent") { stripSignals ->
                val setRequest = SetConsentRequest(
                    header_ = RequestHeader(
                        context = context,
                        sessionId = sessionId,
                        buildContext = buildContext,
                        rpc = "setConsent",
                        omitDroidGuardSignals = stripSignals
                    ),
                    asterism_client = asterismClient,
                    rcs_consent = RcsConsent(
                        consent = Consent.CONSENTED,
                        consent_version = consentType
                    ),
                    consent_version = consentType,
                    api_params = Param.getList(extras)
                )
                RpcClient.phoneDeviceVerificationClient.SetConsent().execute(setRequest)
            }
            ConstellationStateStore.storeCachedAsterismConsent(
                context,
                asterismClient,
                Consent.CONSENTED,
                consentType
            )
            Log.i(TAG, "Registered consent for $asterismClient")
        } catch (e: Exception) {
            Log.w(TAG, "Auto-consent registration failed", e)
        }
    }
}

internal fun parseConsentVersion(extras: Bundle): ConsentVersion {
    val raw = extras.getString("consent_type")
    val parsed = raw?.toIntOrNull()?.let(ConsentVersion::fromValue)
        ?: raw?.let { runCatching { ConsentVersion.valueOf(it) }.getOrNull() }
    return parsed?.takeUnless { it == ConsentVersion.CONSENT_VERSION_UNSPECIFIED }
        ?: ConsentVersion.RCS_DEFAULT_ON_LEGAL_FYI
}

private fun PhoneNumberVerification.toLegacyPhoneNumberInfoOrNull(): PhoneNumberInfo? {
    if (verificationStatus != Verification.Status.STATUS_VERIFIED.toClientStatus() ||
        phoneNumber.isNullOrEmpty()
    ) {
        return null
    }
    val legacyExtras = Bundle(this.extras ?: Bundle.EMPTY).apply {
        verificationToken?.let { putString("id_token", it) }
    }
    return PhoneNumberInfo(1, phoneNumber, timestampMillis, legacyExtras)
}

private suspend fun executeSyncFlow(
    context: Context,
    sessionId: String,
    request: VerifyPhoneNumberRequest,
    buildContext: RequestBuildContext,
    imsiToInfoMap: Map<String, SubscriptionInfo>,
    callingPackage: String
): Array<PhoneNumberVerification> = withContext(Dispatchers.IO) {
    val syncResponse = RpcClient.executeWithDroidGuardRetry(context, "sync") { stripSignals ->
        val syncRequest = SyncRequest(
            context = context,
            sessionId = sessionId,
            request = request,
            buildContext = buildContext,
            imsiToInfoMap = imsiToInfoMap,
            includeClientAuth = ConstellationStateStore.isPublicKeyAcked(context),
            callingPackage = callingPackage,
            omitDroidGuardSignals = stripSignals
        )
        RpcClient.phoneDeviceVerificationClient.Sync().execute(syncRequest)
    }

    Log.d(TAG, "Sync response received: ${syncResponse.responses.size} entries")
    ConstellationStateStore.storeSyncResponse(context, syncResponse)

    val isPublicKeyAcked = syncResponse.header_?.status?.code == 1
    val imsiToSlotMap = imsiToInfoMap.mapValues { it.value.simSlotIndex }
    val requestedImsis = request.targetedSims.map { it.imsi }.filter { it.isNotEmpty() }.toSet()

    val verifications = syncResponse.responses.mapNotNull { result ->
        val verification = result.verification ?: Verification()
        val verificationImsis = verification.association?.sim?.sim_info?.imsi.orEmpty()
        if (requestedImsis.isNotEmpty() && verificationImsis.none { it in requestedImsis }) {
            Log.d(TAG, "Skipping verification entry not matching targeted SIM slot")
            return@mapNotNull null
        }

        val finalVerification = if (verification.state == Verification.State.PENDING) {
            ChallengeProcessor.process(
                context = context,
                sessionId = sessionId,
                imsiToInfoMap = imsiToInfoMap,
                buildContext = buildContext,
                verification = verification
            )
        } else {
            verification
        }

        if (finalVerification.state != Verification.State.VERIFIED && !request.includeUnverified) {
            Log.w(TAG, "Verification incomplete; final state=${finalVerification.state}")
            return@mapNotNull null
        }

        finalVerification.toClientVerification(imsiToSlotMap)
    }.toTypedArray()

    if (isPublicKeyAcked) {
        ConstellationStateStore.setPublicKeyAcked(context, true)
    }
    verifications
}

suspend fun getConsent(
    context: Context,
    buildContext: RequestBuildContext,
    asterismClient: AsterismClient,
    sessionId: String = UUID.randomUUID().toString()
): GetConsentResponse {
    val response = RpcClient.executeWithDroidGuardRetry(context, "getConsent") { stripSignals ->
        val request = GetConsentRequest(
            device_id = DeviceID(context, buildContext.iidToken),
            header_ = RequestHeader(
                context = context,
                sessionId = sessionId,
                buildContext = buildContext,
                rpc = "getConsent",
                omitDroidGuardSignals = stripSignals
            ),
            asterism_client = asterismClient
        )
        RpcClient.phoneDeviceVerificationClient.GetConsent().execute(request)
    }
    ConstellationStateStore.storeGetConsentResponse(context, asterismClient, response)
    return response
}
