/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.asterism.core

import android.content.Context
import android.os.Bundle
import android.util.Log
import com.google.android.gms.asterism.GetAsterismConsentRequest
import com.google.android.gms.asterism.GetAsterismConsentResponse
import com.google.android.gms.asterism.SetAsterismConsentRequest
import com.google.android.gms.asterism.SetAsterismConsentResponse
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import okio.ByteString.Companion.toByteString
import org.microg.gms.constellation.core.ConstellationCredentials
import org.microg.gms.constellation.core.ConstellationPreferences
import org.microg.gms.constellation.core.ConstellationTransport
import org.microg.gms.constellation.core.DeviceSignalCollector
import org.microg.gms.constellation.core.proto.AsterismClient
import org.microg.gms.constellation.core.proto.AsterismConsent
import org.microg.gms.constellation.core.proto.AuditComponentInfo
import org.microg.gms.constellation.core.proto.AuditComponentType
import org.microg.gms.constellation.core.proto.AuditConsentDetails
import org.microg.gms.constellation.core.proto.AuditDeviceId
import org.microg.gms.constellation.core.proto.AuditDeviceInfo
import org.microg.gms.constellation.core.proto.AuditEventMetadata
import org.microg.gms.constellation.core.proto.AuditEventType
import org.microg.gms.constellation.core.proto.AuditPayload
import org.microg.gms.constellation.core.proto.AuditToken
import org.microg.gms.constellation.core.proto.AuditTokenMetadata
import org.microg.gms.constellation.core.proto.AuditUuid
import org.microg.gms.constellation.core.proto.Consent
import org.microg.gms.constellation.core.proto.ConsentSource
import org.microg.gms.constellation.core.proto.ConsentVersion
import org.microg.gms.constellation.core.proto.GetConsentRequest
import org.microg.gms.constellation.core.proto.GetConsentResponse
import org.microg.gms.constellation.core.proto.OnDemandConsent
import org.microg.gms.constellation.core.proto.Param
import org.microg.gms.constellation.core.proto.PermissionType
import org.microg.gms.constellation.core.proto.RcsConsent
import org.microg.gms.constellation.core.proto.RequestTrigger
import org.microg.gms.constellation.core.proto.SetConsentRequest
import org.microg.gms.constellation.core.proto.VerificationPolicy
import java.util.Locale
import java.util.UUID

private const val TAG = "AsterismConsentMgr"

class AsterismConsentManager(
    private val context: Context,
    private val transport: ConstellationTransport = ConstellationTransport(context)
) {
    private val credentials get() = transport.credentials
    private val storage get() = transport.storage
    private val signalCollector get() = transport.signalCollector

    /**
     * Fetches consent state from Google's phone device verification service.
     * Fails closed: when disabled or when an RPC error occurs, never returns CONSENTED.
     */
    suspend fun getConsent(
        callingPackage: String,
        request: GetAsterismConsentRequest?
    ): Pair<Status, GetAsterismConsentResponse> {
        val requestCode = request?.requestCode ?: 0
        if (!ConstellationPreferences.isEnabled(context)) {
            return Status(CommonStatusCodes.API_NOT_CONNECTED, "Phone number verification disabled") to
                GetAsterismConsentResponse(requestCode, Consent.NO_CONSENT.value, "", "", 0)
        }

        return try {
            val client = mapAsterismClient(request?.asterismClientValue ?: 0)
            val sessionId = UUID.randomUUID().toString()
            val iidToken = credentials.getIidToken(ConstellationCredentials.DEFAULT_SENDER_ID)
            val sims = signalCollector.collectActiveSims()
            val header = transport.buildRequestHeader(
                iidToken = iidToken,
                rpcName = "GetConsent",
                sessionId = sessionId,
                triggerType = RequestTrigger.Type.CONSENT_API_TRIGGER,
                sims = sims
            )

            val grpcResponse = transport.getConsent(
                GetConsentRequest(
                    device_id = credentials.buildDeviceId(iidToken),
                    header_ = header,
                    verification_tokens = storage.getVerificationTokens(),
                    asterism_client = client,
                    structured_api_params = VerificationPolicy(calling_package = callingPackage),
                    force_refresh = false,
                    session_id = sessionId
                )
            )

            val (consentValue, consentTypeValue) = extractConsentFromResponse(client, grpcResponse)
            Status.SUCCESS to GetAsterismConsentResponse(
                requestCode,
                consentValue,
                iidToken,
                "",
                consentTypeValue
            )
        } catch (e: Exception) {
            Log.w(TAG, "GetConsent failed; failing closed: ${e.javaClass.simpleName}")
            Status(CommonStatusCodes.INTERNAL_ERROR, e.message) to
                GetAsterismConsentResponse(requestCode, Consent.CONSENT_UNKNOWN.value, "", "", 0)
        }
    }

    suspend fun setConsent(
        callingPackage: String,
        request: SetAsterismConsentRequest?
    ): Pair<Status, SetAsterismConsentResponse> {
        val requestCode = request?.requestCode ?: 0
        if (!ConstellationPreferences.isEnabled(context)) {
            return Status(CommonStatusCodes.API_NOT_CONNECTED, "Phone number verification disabled") to
                SetAsterismConsentResponse(requestCode, "", "")
        }
        if (request == null) {
            return Status(CommonStatusCodes.DEVELOPER_ERROR, "Missing SetAsterismConsentRequest") to
                SetAsterismConsentResponse(0, "", "")
        }

        return try {
            val client = mapAsterismClient(request.asterismClientValue)
            val sessionId = UUID.randomUUID().toString()
            val iidToken = credentials.getIidToken(ConstellationCredentials.DEFAULT_SENDER_ID)
            val sims = signalCollector.collectActiveSims()
            val header = transport.buildRequestHeader(
                iidToken = iidToken,
                rpcName = "SetConsent",
                sessionId = sessionId,
                triggerType = RequestTrigger.Type.CONSENT_API_TRIGGER,
                sims = sims
            )

            val consent = mapConsent(request.consentValue)
            val consentVersion = mapConsentVersion(client, request.consentVersionValue)
            val rcsConsent = if (client == AsterismClient.RCS) {
                RcsConsent(consent = consent, consent_version = consentVersion)
            } else {
                null
            }
            val deviceConsent = if (client != AsterismClient.RCS) {
                AsterismConsent(
                    consent = consent,
                    consent_source = mapConsentSource(request.deviceConsentSourceValue),
                    consent_version = mapDeviceConsentVersion(request.deviceConsentVersionValue)
                )
            } else {
                null
            }
            val onDemandConsent = if (!request.consentVariant.isNullOrBlank() || !request.consentTrigger.isNullOrBlank()) {
                OnDemandConsent(
                    consent = consent,
                    consent_variant = request.consentVariant.orEmpty(),
                    trigger = request.consentTrigger.orEmpty()
                )
            } else {
                null
            }

            val androidId = credentials.readAndroidId()
            val simSlotIds = sims.map { it.slotIndex }
            val auditBytes = buildAuditPayloadBytes(
                androidId = androidId,
                client = client,
                callingPackage = callingPackage,
                sessionId = sessionId,
                timestampMillis = request.timestamp ?: System.currentTimeMillis(),
                simSlotIds = simSlotIds,
                language = request.language ?: Locale.getDefault().language,
                country = sims.firstOrNull()?.simCountryIso ?: Locale.getDefault().country,
                tosUrl = request.field11.orEmpty(),
                tosVersion = request.field12.orEmpty(),
                trigger = request.consentTrigger.orEmpty()
            )
            val auditTokenB64 = okio.ByteString.of(*buildAuditTokenBytes(UUID.fromString(sessionId))).base64()
            val apiParams = buildApiParams(request.extras, auditTokenB64)

            transport.setConsent(
                SetConsentRequest(
                    header_ = header,
                    rcs_consent = rcsConsent,
                    asterism_client = client,
                    audit_record = auditBytes.toByteString(),
                    api_params = apiParams,
                    on_demand_consent = onDemandConsent,
                    consent_version = consentVersion,
                    device_consent = deviceConsent
                )
            )

            Status.SUCCESS to SetAsterismConsentResponse(requestCode, iidToken, "")
        } catch (e: Exception) {
            Log.w(TAG, "SetConsent failed: ${e.javaClass.simpleName}")
            Status(CommonStatusCodes.INTERNAL_ERROR, e.message) to
                SetAsterismConsentResponse(requestCode, "", "")
        }
    }

    suspend fun isPnvrConstellationDevice(callingPackage: String): Pair<Status, Boolean> {
        if (!ConstellationPreferences.isEnabled(context)) {
            return Status.SUCCESS to false
        }
        return try {
            val sessionId = UUID.randomUUID().toString()
            val iidToken = credentials.getIidToken(ConstellationCredentials.DEFAULT_SENDER_ID)
            val sims = signalCollector.collectActiveSims()
            val header = transport.buildRequestHeader(
                iidToken = iidToken,
                rpcName = "GetConsent",
                sessionId = sessionId,
                triggerType = RequestTrigger.Type.PNVR_DEVICE_SETTINGS,
                sims = sims
            )
            val response = transport.getConsent(
                GetConsentRequest(
                    device_id = credentials.buildDeviceId(iidToken),
                    header_ = header,
                    verification_tokens = storage.getVerificationTokens(),
                    asterism_client = AsterismClient.CONSTELLATION,
                    structured_api_params = VerificationPolicy(calling_package = callingPackage),
                    session_id = sessionId
                )
            )
            val isPnvr = response.permission_state?.type == PermissionType.PNVR
            Status.SUCCESS to isPnvr
        } catch (e: Exception) {
            Log.w(TAG, "isPnvrConstellationDevice check failed: ${e.javaClass.simpleName}")
            Status(CommonStatusCodes.INTERNAL_ERROR, e.message) to false
        }
    }

    companion object {
        fun mapAsterismClient(value: Int): AsterismClient =
            AsterismClient.fromValue(value) ?: AsterismClient.UNKNOWN_CLIENT

        fun mapConsent(value: Int): Consent =
            Consent.fromValue(value) ?: Consent.CONSENT_UNKNOWN

        fun mapConsentVersion(client: AsterismClient, value: Int): ConsentVersion {
            val parsed = ConsentVersion.fromValue(value)
            if (parsed != null && parsed != ConsentVersion.CONSENT_VERSION_UNSPECIFIED) {
                return parsed
            }
            return if (client == AsterismClient.RCS) {
                ConsentVersion.RCS_CONSENT
            } else {
                ConsentVersion.CONSENT_VERSION_UNSPECIFIED
            }
        }

        fun mapConsentSource(value: Int): ConsentSource =
            ConsentSource.fromValue(value) ?: ConsentSource.SOURCE_UNSPECIFIED

        fun mapDeviceConsentVersion(value: Int): AsterismConsent.DeviceConsentVersion =
            AsterismConsent.DeviceConsentVersion.fromValue(value)
                ?: AsterismConsent.DeviceConsentVersion.UNKNOWN

        fun extractConsentFromResponse(client: AsterismClient, response: GetConsentResponse): Pair<Int, Int> {
            if (client == AsterismClient.RCS) {
                val rcs = response.rcs_consent
                if (rcs != null && rcs.consent != Consent.CONSENT_UNKNOWN) {
                    return rcs.consent.value to rcs.consent_version.value
                }
                val gaiaRcs = response.gaia_consents.firstOrNull { it.asterism_client == AsterismClient.RCS }
                if (gaiaRcs != null) {
                    return gaiaRcs.consent.value to gaiaRcs.consent_version.value
                }
                return Consent.CONSENT_UNKNOWN.value to 0
            }

            val deviceConsent = response.device_consent?.state
            if (deviceConsent != null && deviceConsent != Consent.CONSENT_UNKNOWN) {
                return deviceConsent.value to 0
            }
            val gaiaMatch = response.gaia_consents.firstOrNull { it.asterism_client == client }
            if (gaiaMatch != null) {
                return gaiaMatch.consent.value to gaiaMatch.consent_version.value
            }
            return Consent.CONSENT_UNKNOWN.value to 0
        }

        fun buildAuditTokenBytes(uuid: UUID): ByteArray {
            val token = AuditToken(
                metadata = AuditTokenMetadata(
                    uuid = AuditUuid(
                        uuid_msb = uuid.mostSignificantBits,
                        uuid_lsb = uuid.leastSignificantBits
                    )
                )
            )
            return AuditToken.ADAPTER.encode(token)
        }

        fun buildAuditPayloadBytes(
            androidId: Long,
            client: AsterismClient,
            callingPackage: String,
            sessionId: String,
            timestampMillis: Long,
            simSlotIds: List<Int>,
            language: String,
            country: String,
            tosUrl: String = "",
            tosVersion: String = "",
            trigger: String = ""
        ): ByteArray {
            val androidIdHash = if (androidId != 0L) {
                DeviceSignalCollector.sha256Hex(androidId.toString())
            } else {
                ""
            }
            val isRcs = client == AsterismClient.RCS
            val payload = AuditPayload(
                device_info = if (androidIdHash.isNotEmpty()) {
                    AuditDeviceInfo(android_id_hash = androidIdHash)
                } else {
                    null
                },
                device_id = if (androidIdHash.isNotEmpty()) {
                    AuditDeviceId(android_id_hash = androidIdHash)
                } else {
                    null
                },
                event_metadata = AuditEventMetadata(
                    event_type = if (isRcs) AuditEventType.RCS_CONSENT_CHANGE else AuditEventType.ASTERISM_CONSENT_CHANGE,
                    session_id = sessionId,
                    event_timestamp = timestampMillis,
                    consent_details = if (simSlotIds.isNotEmpty()) AuditConsentDetails(sim_slot_ids = simSlotIds) else null,
                    package_name = callingPackage,
                    tos_url = tosUrl,
                    tos_version = tosVersion,
                    language = language,
                    country = country,
                    component_info = AuditComponentInfo(
                        component_type = if (isRcs) {
                            AuditComponentType.ASTERISM_RCS
                        } else {
                            AuditComponentType.ASTERISM_CONSTELLATION
                        }
                    ),
                    trigger = trigger
                )
            )
            return AuditPayload.ADAPTER.encode(payload)
        }

        private fun buildApiParams(extras: Bundle?, auditTokenB64: String): List<Param> {
            val params = mutableListOf<Param>()
            if (extras != null && !extras.isEmpty) {
                for (key in extras.keySet()) {
                    @Suppress("DEPRECATION")
                    val v = extras.get(key) ?: continue
                    params.add(Param(key = key, value_ = v.toString()))
                }
            }
            params.add(Param(key = "audit_token", value_ = auditTokenB64))
            return params
        }
    }
}
