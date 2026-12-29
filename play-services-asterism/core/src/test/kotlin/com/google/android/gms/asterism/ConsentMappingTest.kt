/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.asterism

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.microg.gms.constellation.core.proto.AsterismClient
import org.microg.gms.constellation.core.proto.AsterismConsent.DeviceConsentVersion
import org.microg.gms.constellation.core.proto.Consent
import org.microg.gms.constellation.core.proto.ConsentSource
import org.microg.gms.constellation.core.proto.ConsentVersion

/**
 * Pure-logic tests for the Asterism consent request/response mappings.
 * The RPC handlers need a device/account and are not covered here.
 */
class ConsentMappingTest {

    private fun request(
        asterismClientValue: Int = AsterismClient.RCS.value,
        consentValue: Int = Consent.CONSENTED.value,
        statusValue: Int = SetAsterismConsentRequestStatus.RCS.value,
        consentVersionValue: Int = ConsentVersion.RCS_CONSENT.value,
        deviceConsentSourceValue: Int = 0,
        deviceConsentVersionValue: Int = 0
    ): SetAsterismConsentRequest = SetAsterismConsentRequest(
        /* requestCode = */ 1,
        asterismClientValue,
        /* flowContextValue = */ 0,
        /* tosResourceIds = */ null,
        /* timestamp = */ null,
        consentValue,
        /* extras = */ null,
        statusValue,
        /* clientVersion = */ null,
        /* locale = */ null,
        /* field11 = */ null,
        /* field12 = */ null,
        /* field13 = */ null,
        /* accountName = */ null,
        /* consentVariant = */ null,
        /* consentTrigger = */ null,
        consentVersionValue,
        deviceConsentSourceValue,
        deviceConsentVersionValue
    )

    @Test
    fun requestStatusFromValue() {
        assertEquals(
            SetAsterismConsentRequestStatus.RESOURCE_TOS,
            SetAsterismConsentRequestStatus.fromValue(0)
        )
        assertEquals(
            SetAsterismConsentRequestStatus.STATIC_STRING,
            SetAsterismConsentRequestStatus.fromValue(1)
        )
        assertEquals(SetAsterismConsentRequestStatus.RCS, SetAsterismConsentRequestStatus.fromValue(2))
        assertEquals(
            SetAsterismConsentRequestStatus.ON_DEMAND,
            SetAsterismConsentRequestStatus.fromValue(3)
        )
        assertEquals(
            SetAsterismConsentRequestStatus.RESOURCE_TOS_FALLBACK,
            SetAsterismConsentRequestStatus.fromValue(4)
        )
    }

    @Test
    fun requestStatusFromUnknownValueFallsBack() {
        assertEquals(
            SetAsterismConsentRequestStatus.RESOURCE_TOS_FALLBACK,
            SetAsterismConsentRequestStatus.fromValue(-1)
        )
        assertEquals(
            SetAsterismConsentRequestStatus.RESOURCE_TOS_FALLBACK,
            SetAsterismConsentRequestStatus.fromValue(99)
        )
    }

    @Test
    fun requestEnumPropertiesMapKnownValues() {
        val request = request()
        assertEquals(AsterismClient.RCS, request.asterismClient)
        assertEquals(Consent.CONSENTED, request.consent)
        assertEquals(ConsentVersion.RCS_CONSENT, request.consentVersion)
        assertEquals(SetAsterismConsentRequestStatus.RCS, request.status)
    }

    @Test
    fun requestEnumPropertiesDefaultOnUnknownValues() {
        val request = request(
            asterismClientValue = 99,
            consentValue = 99,
            consentVersionValue = 99,
            deviceConsentSourceValue = 99,
            deviceConsentVersionValue = 99
        )
        assertEquals(AsterismClient.UNKNOWN_CLIENT, request.asterismClient)
        assertEquals(Consent.CONSENT_UNKNOWN, request.consent)
        assertNull(request.consentVersion)
        assertEquals(ConsentSource.SOURCE_UNSPECIFIED, request.deviceConsentSource)
        assertEquals(DeviceConsentVersion.PHONE_VERIFICATION_DEFAULT, request.deviceConsentVersion)
    }

    @Test
    fun deviceConsentVersionDefaultsWhenUnknownOrUnset() {
        assertEquals(
            DeviceConsentVersion.PHONE_VERIFICATION_DEFAULT,
            request(deviceConsentVersionValue = DeviceConsentVersion.UNKNOWN.value)
                .deviceConsentVersion
        )
        assertEquals(
            DeviceConsentVersion.PHONE_VERIFICATION_MESSAGES_CALLS_V1,
            request(
                deviceConsentVersionValue =
                    DeviceConsentVersion.PHONE_VERIFICATION_MESSAGES_CALLS_V1.value
            ).deviceConsentVersion
        )
    }

    @Test
    fun isDevicePnvrFlowRequiresConstellationClientAndDeviceFields() {
        assertTrue(
            request(
                asterismClientValue = AsterismClient.CONSTELLATION.value,
                deviceConsentSourceValue = ConsentSource.ANDROID_DEVICE_SETTINGS.value,
                deviceConsentVersionValue = DeviceConsentVersion.PHONE_VERIFICATION_DEFAULT.value
            ).isDevicePnvrFlow()
        )
        // Wrong client.
        assertFalse(
            request(
                asterismClientValue = AsterismClient.RCS.value,
                deviceConsentSourceValue = 1,
                deviceConsentVersionValue = 1
            ).isDevicePnvrFlow()
        )
        // Missing device consent source / version.
        assertFalse(
            request(
                asterismClientValue = AsterismClient.CONSTELLATION.value,
                deviceConsentSourceValue = 0,
                deviceConsentVersionValue = 1
            ).isDevicePnvrFlow()
        )
        assertFalse(
            request(
                asterismClientValue = AsterismClient.CONSTELLATION.value,
                deviceConsentSourceValue = 1,
                deviceConsentVersionValue = 0
            ).isDevicePnvrFlow()
        )
    }

    @Test
    fun getConsentResponsePassesThroughConsentedAndUnknown() {
        val consented = getAsterismConsentResponse(
            requestCode = 7,
            consentState = Consent.CONSENTED,
            gmscoreIidToken = "iid",
            fid = "fid",
            consentVersion = ConsentVersion.RCS_CONSENT
        )
        assertEquals(7, consented.requestCode)
        assertEquals(Consent.CONSENTED.value, consented.consentStateValue)
        assertEquals("iid", consented.gmscoreIidToken)
        assertEquals("fid", consented.fid)
        assertEquals(ConsentVersion.RCS_CONSENT.value, consented.consentTypeValue)

        val unknown = getAsterismConsentResponse(
            requestCode = 7,
            consentState = Consent.CONSENT_UNKNOWN,
            gmscoreIidToken = null,
            fid = null,
            consentVersion = ConsentVersion.CONSENT_VERSION_UNSPECIFIED
        )
        assertEquals(Consent.CONSENT_UNKNOWN.value, unknown.consentStateValue)
    }

    @Test
    fun getConsentResponseCollapsesOtherStatesToNoConsent() {
        for (state in listOf(Consent.NO_CONSENT, Consent.EXPIRED)) {
            val response = getAsterismConsentResponse(
                requestCode = 1,
                consentState = state,
                gmscoreIidToken = null,
                fid = null,
                consentVersion = ConsentVersion.RCS_CONSENT
            )
            assertEquals(Consent.NO_CONSENT.value, response.consentStateValue)
        }
    }
}
