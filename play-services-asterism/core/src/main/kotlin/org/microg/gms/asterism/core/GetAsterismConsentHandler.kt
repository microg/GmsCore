/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

@file:RequiresApi(Build.VERSION_CODES.O)

package org.microg.gms.asterism.core

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import com.google.android.gms.asterism.GetAsterismConsentRequest
import com.google.android.gms.asterism.asterismClient
import com.google.android.gms.asterism.buildGetAsterismConsentResponse
import com.google.android.gms.asterism.internal.IAsterismCallbacks
import com.google.android.gms.common.api.Status
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.microg.gms.constellation.core.ConstellationStateStore
import org.microg.gms.constellation.core.RpcClient
import org.microg.gms.constellation.core.authManager
import org.microg.gms.constellation.core.proto.AsterismClient
import org.microg.gms.constellation.core.proto.Consent
import org.microg.gms.constellation.core.proto.ConsentVersion
import org.microg.gms.constellation.core.proto.DeviceID
import org.microg.gms.constellation.core.proto.GetConsentRequest
import org.microg.gms.constellation.core.proto.RequestHeader
import org.microg.gms.constellation.core.proto.RequestTrigger
import org.microg.gms.constellation.core.proto.builder.buildRequestContext
import org.microg.gms.constellation.core.proto.builder.invoke
import java.util.UUID

private const val ASTERISM_TAG = "GetAsterismConsent"
private const val PNVR_TAG = "GetIsPnvrDevice"

suspend fun handleGetAsterismConsent(
    context: Context,
    callbacks: IAsterismCallbacks,
    request: GetAsterismConsentRequest
) = withContext(Dispatchers.IO) {
    val authManager = context.authManager
    try {
        val buildContext = buildRequestContext(context, authManager)
        val sessionId = UUID.randomUUID().toString()
        val response = RpcClient.executeWithDroidGuardRetry(context, "getConsent") { stripSignals ->
            RpcClient.phoneDeviceVerificationClient.GetConsent().execute(
                GetConsentRequest(
                    device_id = DeviceID(context, buildContext.iidToken),
                    header_ = RequestHeader(
                        context = context,
                        sessionId = sessionId,
                        buildContext = buildContext,
                        rpc = "getConsent",
                        triggerType = RequestTrigger.Type.CONSENT_API_TRIGGER,
                        omitDroidGuardSignals = stripSignals
                    ),
                    asterism_client = request.asterismClient
                )
            )
        }
        ConstellationStateStore.storeGetConsentResponse(context, request.asterismClient, response)

        val gaiaConsent = response.gaia_consents.find {
            it.asterism_client == request.asterismClient
        }
        val rcsConsent = response.rcs_consent
        val (consentValue, consentVersion) = when {
            gaiaConsent != null -> gaiaConsent.consent to gaiaConsent.consent_version
            request.asterismClient == AsterismClient.RCS && rcsConsent != null ->
                rcsConsent.consent to rcsConsent.consent_version
            else -> {
                val cached = ConstellationStateStore.loadCachedAsterismConsent(context, request.asterismClient)
                if (cached != null) cached.consent to cached.consentVersion
                else Consent.NO_CONSENT to ConsentVersion.CONSENT_VERSION_UNSPECIFIED
            }
        }

        callbacks.onConsentFetched(
            Status.SUCCESS,
            buildGetAsterismConsentResponse(
                requestCode = request.requestCode,
                consentState = consentValue,
                gmscoreIidToken = buildContext.iidToken,
                fid = authManager.getFid(),
                consentVersion = consentVersion
            )
        )
    } catch (e: Exception) {
        Log.w(ASTERISM_TAG, "Remote GetConsent failed; checking locally cached Asterism state", e)
        val cached = ConstellationStateStore.loadCachedAsterismConsent(context, request.asterismClient)
        if (cached != null) {
            callbacks.onConsentFetched(
                Status.SUCCESS,
                buildGetAsterismConsentResponse(
                    requestCode = request.requestCode,
                    consentState = cached.consent,
                    gmscoreIidToken = authManager.getIidToken(),
                    fid = authManager.getFid(),
                    consentVersion = cached.consentVersion
                )
            )
        } else {
            callbacks.onConsentFetched(
                Status.INTERNAL_ERROR,
                buildGetAsterismConsentResponse(
                    requestCode = request.requestCode,
                    consentState = Consent.CONSENT_UNKNOWN,
                    gmscoreIidToken = null,
                    fid = null,
                    consentVersion = ConsentVersion.CONSENT_VERSION_UNSPECIFIED
                )
            )
        }
    }
}

suspend fun handleGetIsPnvrConstellationDevice(
    context: Context,
    callbacks: IAsterismCallbacks
) = withContext(Dispatchers.IO) {
    try {
        val consentValue = ConstellationStateStore.loadPnvrNoticeConsent(context)
        val isPnvrDevice = consentValue == Consent.CONSENTED || consentValue == Consent.NO_CONSENT
        callbacks.onIsPnvrConstellationDevice(Status.SUCCESS, isPnvrDevice)
    } catch (e: Exception) {
        Log.e(PNVR_TAG, "getIsPnvrConstellationDevice failed", e)
        callbacks.onIsPnvrConstellationDevice(Status.INTERNAL_ERROR, false)
    }
}
