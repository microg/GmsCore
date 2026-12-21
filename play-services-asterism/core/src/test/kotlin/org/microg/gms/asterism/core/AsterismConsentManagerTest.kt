/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.asterism.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.microg.gms.constellation.core.DeviceSignalCollector
import org.microg.gms.constellation.core.proto.AsterismClient
import org.microg.gms.constellation.core.proto.AuditComponentType
import org.microg.gms.constellation.core.proto.AuditEventType
import org.microg.gms.constellation.core.proto.AuditPayload
import org.microg.gms.constellation.core.proto.AuditToken
import org.microg.gms.constellation.core.proto.Consent
import org.microg.gms.constellation.core.proto.ConsentState
import org.microg.gms.constellation.core.proto.ConsentVersion
import org.microg.gms.constellation.core.proto.GetConsentResponse
import org.microg.gms.constellation.core.proto.RcsConsent
import java.util.UUID

class AsterismConsentManagerTest {

    @Test
    fun extractConsentHandlesRcsConstellationAndFailClosedEmptyResponse() {
        val rcsResp = GetConsentResponse(
            rcs_consent = RcsConsent(
                consent = Consent.CONSENTED,
                consent_version = ConsentVersion.RCS_DEFAULT_ON_LEGAL_FYI
            )
        )
        val (rcsState, rcsType) = AsterismConsentManager.extractConsentFromResponse(AsterismClient.RCS, rcsResp)
        assertEquals(Consent.CONSENTED.value, rcsState)
        assertEquals(ConsentVersion.RCS_DEFAULT_ON_LEGAL_FYI.value, rcsType)

        val deviceResp = GetConsentResponse(
            device_consent = ConsentState(state = Consent.NO_CONSENT)
        )
        val (devState, devType) = AsterismConsentManager.extractConsentFromResponse(AsterismClient.CONSTELLATION, deviceResp)
        assertEquals(Consent.NO_CONSENT.value, devState)
        assertEquals(0, devType)

        // Empty response must fail closed to CONSENT_UNKNOWN (never CONSENTED)
        val (emptyState, _) = AsterismConsentManager.extractConsentFromResponse(AsterismClient.RCS, GetConsentResponse())
        assertEquals(Consent.CONSENT_UNKNOWN.value, emptyState)
    }

    @Test
    fun mapConsentVersionDefaultsRcsWhenUnspecified() {
        assertEquals(
            ConsentVersion.RCS_CONSENT,
            AsterismConsentManager.mapConsentVersion(AsterismClient.RCS, 0)
        )
        assertEquals(
            ConsentVersion.RCS_DEFAULT_ON_OUT_OF_BOX,
            AsterismConsentManager.mapConsentVersion(AsterismClient.RCS, ConsentVersion.RCS_DEFAULT_ON_OUT_OF_BOX.value)
        )
        assertEquals(
            ConsentVersion.CONSENT_VERSION_UNSPECIFIED,
            AsterismConsentManager.mapConsentVersion(AsterismClient.CONSTELLATION, 0)
        )
    }

    @Test
    fun auditTokenAndPayloadEncodeAndDecodeCleanlyWithoutRawAndroidId() {
        val uuid = UUID.fromString("123e4567-e89b-12d3-a456-426614174000")
        val tokenBytes = AsterismConsentManager.buildAuditTokenBytes(uuid)
        val decodedToken = AuditToken.ADAPTER.decode(tokenBytes)
        assertEquals(uuid.mostSignificantBits, decodedToken.metadata?.uuid?.uuid_msb)
        assertEquals(uuid.leastSignificantBits, decodedToken.metadata?.uuid?.uuid_lsb)

        val rawAndroidId = 987654321012345L
        val expectedHash = DeviceSignalCollector.sha256Hex(rawAndroidId.toString())

        val rcsPayloadBytes = AsterismConsentManager.buildAuditPayloadBytes(
            androidId = rawAndroidId,
            client = AsterismClient.RCS,
            callingPackage = "com.google.android.apps.messaging",
            sessionId = uuid.toString(),
            timestampMillis = 1700000000000L,
            simSlotIds = listOf(0, 1),
            language = "en",
            country = "us",
            trigger = "user_toggle"
        )
        val decodedRcs = AuditPayload.ADAPTER.decode(rcsPayloadBytes)
        assertEquals(expectedHash, decodedRcs.device_id?.android_id_hash)
        assertEquals(expectedHash, decodedRcs.device_info?.android_id_hash)
        assertFalse(String(rcsPayloadBytes, Charsets.ISO_8859_1).contains(rawAndroidId.toString()))
        assertNotNull(decodedRcs.event_metadata)
        assertEquals(AuditEventType.RCS_CONSENT_CHANGE, decodedRcs.event_metadata!!.event_type)
        assertEquals(AuditComponentType.ASTERISM_RCS, decodedRcs.event_metadata!!.component_info?.component_type)
        assertEquals(listOf(0, 1), decodedRcs.event_metadata!!.consent_details?.sim_slot_ids)

        val constPayloadBytes = AsterismConsentManager.buildAuditPayloadBytes(
            androidId = rawAndroidId,
            client = AsterismClient.CONSTELLATION,
            callingPackage = "com.google.android.gms",
            sessionId = uuid.toString(),
            timestampMillis = 1700000000000L,
            simSlotIds = listOf(0),
            language = "en",
            country = "us"
        )
        val decodedConst = AuditPayload.ADAPTER.decode(constPayloadBytes)
        assertEquals(AuditEventType.ASTERISM_CONSENT_CHANGE, decodedConst.event_metadata!!.event_type)
        assertEquals(AuditComponentType.ASTERISM_CONSTELLATION, decodedConst.event_metadata!!.component_info?.component_type)
    }
}
