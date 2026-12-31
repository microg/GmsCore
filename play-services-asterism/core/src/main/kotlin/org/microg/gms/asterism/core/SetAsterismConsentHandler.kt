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
import com.google.android.gms.asterism.SetAsterismConsentRequest
import com.google.android.gms.asterism.SetAsterismConsentRequestStatus
import com.google.android.gms.asterism.SetAsterismConsentResponse
import com.google.android.gms.asterism.asterismClient
import com.google.android.gms.asterism.consent
import com.google.android.gms.asterism.consentVersion
import com.google.android.gms.asterism.deviceConsentSource
import com.google.android.gms.asterism.deviceConsentVersion
import com.google.android.gms.asterism.internal.IAsterismCallbacks
import com.google.android.gms.asterism.isDevicePnvrFlow
import com.google.android.gms.asterism.status
import com.google.android.gms.common.api.Status
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.microg.gms.constellation.core.ConstellationStateStore
import org.microg.gms.constellation.core.RpcClient
import org.microg.gms.constellation.core.authManager
import org.microg.gms.constellation.core.proto.AsterismClient
import org.microg.gms.constellation.core.proto.AsterismConsent
import org.microg.gms.constellation.core.proto.AsterismConsent.DeviceConsentVersion
import org.microg.gms.constellation.core.proto.AuditToken
import org.microg.gms.constellation.core.proto.Consent
import org.microg.gms.constellation.core.proto.ConsentVersion
import org.microg.gms.constellation.core.proto.OnDemandConsent
import org.microg.gms.constellation.core.proto.Param
import org.microg.gms.constellation.core.proto.RcsConsent
import org.microg.gms.constellation.core.proto.RequestHeader
import org.microg.gms.constellation.core.proto.RequestTrigger
import org.microg.gms.constellation.core.proto.SetConsentRequest
import org.microg.gms.constellation.core.proto.builder.buildRequestContext
import org.microg.gms.constellation.core.proto.builder.generate
import org.microg.gms.constellation.core.proto.builder.getList
import org.microg.gms.constellation.core.proto.builder.invoke
import java.util.UUID

private const val TAG = "SetAsterismConsent"

suspend fun handleSetAsterismConsent(
    context: Context,
    callbacks: IAsterismCallbacks,
    request: SetAsterismConsentRequest
) = withContext(Dispatchers.IO) {
    try {
        if (request.consent == Consent.CONSENT_UNKNOWN) {
            Log.w(TAG, "Rejecting SetAsterismConsent with CONSENT_UNKNOWN")
            callbacks.onConsentRegistered(
                Status.INTERNAL_ERROR,
                SetAsterismConsentResponse(request.requestCode, "", "")
            )
            return@withContext
        }

        if (request.asterismClient != AsterismClient.CONSTELLATION &&
            request.asterismClient != AsterismClient.RCS
        ) {
            Log.w(TAG, "Unsupported asterismClient=${request.asterismClientValue}")
            callbacks.onConsentRegistered(
                Status.INTERNAL_ERROR,
                SetAsterismConsentResponse(request.requestCode, "", "")
            )
            return@withContext
        }

        val isRcsSpecificConsentVersion = request.consentVersion in listOf(
            ConsentVersion.RCS_CONSENT,
            ConsentVersion.RCS_DEFAULT_ON_LEGAL_FYI,
            ConsentVersion.RCS_DEFAULT_ON_OUT_OF_BOX
        )
        val hasRcsFastPath = request.asterismClient == AsterismClient.RCS &&
            request.consentVersion in listOf(
                ConsentVersion.RCS_DEFAULT_ON_LEGAL_FYI,
                ConsentVersion.RCS_DEFAULT_ON_OUT_OF_BOX,
                ConsentVersion.RCS_DEFAULT_ON_LEGAL_FYI_IN_SETTINGS
            )

        if (request.asterismClient != AsterismClient.RCS && isRcsSpecificConsentVersion) {
            Log.w(TAG, "RCS-only consent version rejected for non-RCS client")
            callbacks.onConsentRegistered(
                Status.INTERNAL_ERROR,
                SetAsterismConsentResponse(request.requestCode, "", "")
            )
            return@withContext
        }

        val apiParams = Param.getList(request.extras)
        var deviceConsent: AsterismConsent? = null
        var rcsConsent: RcsConsent? = null
        var onDemandConsent: OnDemandConsent? = null
        var consentVersion: ConsentVersion? = null

        when {
            request.isDevicePnvrFlow() -> {
                deviceConsent = AsterismConsent(
                    consent = request.consent,
                    consent_version = request.deviceConsentVersion,
                    consent_source = request.deviceConsentSource
                )
            }

            request.status == SetAsterismConsentRequestStatus.ON_DEMAND -> {
                if (request.language.isNullOrBlank() ||
                    request.tosUrl.isNullOrBlank() ||
                    request.accountName.isNullOrBlank() ||
                    request.consentVariant.isNullOrBlank() ||
                    request.consentTrigger.isNullOrBlank()
                ) {
                    callbacks.onConsentRegistered(
                        Status.INTERNAL_ERROR,
                        SetAsterismConsentResponse(request.requestCode, "", "")
                    )
                    return@withContext
                }
                onDemandConsent = buildOnDemandConsent(context, request)
                if (onDemandConsent == null) {
                    callbacks.onConsentRegistered(
                        Status.CANCELED,
                        SetAsterismConsentResponse(request.requestCode, "", "")
                    )
                    return@withContext
                }
            }

            else -> {
                if (request.status == SetAsterismConsentRequestStatus.RESOURCE_TOS ||
                    request.status == SetAsterismConsentRequestStatus.RESOURCE_TOS_FALLBACK
                ) {
                    val resourceIds = request.tosResourceIds
                    if (resourceIds == null || resourceIds.isEmpty()) {
                        callbacks.onConsentRegistered(
                            Status.INTERNAL_ERROR,
                            SetAsterismConsentResponse(request.requestCode, "", "")
                        )
                        return@withContext
                    }
                } else if (!hasRcsFastPath &&
                    (request.language.isNullOrBlank() || request.tosUrl.isNullOrBlank())
                ) {
                    callbacks.onConsentRegistered(
                        Status.INTERNAL_ERROR,
                        SetAsterismConsentResponse(request.requestCode, "", "")
                    )
                    return@withContext
                }

                val rcsConsentVersion = if (request.consent == Consent.CONSENTED) {
                    ConsentVersion.RCS_CONSENT
                } else {
                    ConsentVersion.CONSENT_VERSION_UNSPECIFIED
                }
                rcsConsent = RcsConsent(
                    consent = request.consent,
                    consent_version = rcsConsentVersion
                )
                consentVersion = request.consentVersion
            }
        }

        val auditRecordBytes = if (deviceConsent != null || onDemandConsent != null) {
            AuditToken.generate().encode().toByteString()
        } else {
            ByteString.EMPTY
        }

        val authManager = context.authManager
        val buildContext = buildRequestContext(context, authManager)
        val sessionId = UUID.randomUUID().toString()
        val effectiveConsentVersion = consentVersion ?: ConsentVersion.CONSENT_VERSION_UNSPECIFIED

        RpcClient.executeWithDroidGuardRetry(context, "setConsent") { stripSignals ->
            val protoRequest = SetConsentRequest(
                header_ = RequestHeader(
                    context = context,
                    sessionId = sessionId,
                    buildContext = buildContext,
                    rpc = "setConsent",
                    triggerType = RequestTrigger.Type.CONSENT_API_TRIGGER,
                    omitDroidGuardSignals = stripSignals
                ),
                asterism_client = request.asterismClient,
                device_consent = deviceConsent,
                rcs_consent = rcsConsent,
                on_demand_consent = onDemandConsent,
                consent_version = effectiveConsentVersion,
                api_params = apiParams,
                audit_record = auditRecordBytes
            )
            RpcClient.phoneDeviceVerificationClient.SetConsent().execute(protoRequest)
        }

        if (deviceConsent?.consent_version ==
            DeviceConsentVersion.PHONE_VERIFICATION_REACHABILITY_INTL_SMS_CALLS
        ) {
            ConstellationStateStore.storePnvrNotice(
                context,
                deviceConsent.consent,
                deviceConsent.consent_source,
                deviceConsent.consent_version
            )
        }

        ConstellationStateStore.storeCachedAsterismConsent(
            context = context,
            client = request.asterismClient,
            consent = request.consent,
            version = rcsConsent?.consent_version ?: effectiveConsentVersion
        )

        callbacks.onConsentRegistered(
            Status.SUCCESS,
            SetAsterismConsentResponse(
                request.requestCode,
                buildContext.iidToken,
                authManager.getFid()
            )
        )
    } catch (e: Exception) {
        Log.e(TAG, "setAsterismConsent failed", e)
        callbacks.onConsentRegistered(
            Status.INTERNAL_ERROR,
            SetAsterismConsentResponse(request.requestCode, "", "")
        )
    }
}
