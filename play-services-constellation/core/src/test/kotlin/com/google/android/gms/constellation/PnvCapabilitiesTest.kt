/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.constellation

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure-logic tests for the PNV capability status mapping used by
 * getPnvCapabilities. The TelephonyManager-backed handler itself needs a
 * device and is not covered here.
 */
class PnvCapabilitiesTest {

    @Test
    fun verificationStatusValuesAreStable() {
        assertEquals(1, VerificationStatus.SUPPORTED.value)
        assertEquals(2, VerificationStatus.UNSUPPORTED_CARRIER.value)
        assertEquals(3, VerificationStatus.UNSUPPORTED_API_VERSION.value)
        assertEquals(4, VerificationStatus.UNSUPPORTED_SIM_NOT_READY.value)
    }

    @Test
    fun fromIntMapsKnownValues() {
        assertEquals(VerificationStatus.UNSUPPORTED_CARRIER, VerificationStatus.fromInt(2))
        assertEquals(VerificationStatus.UNSUPPORTED_API_VERSION, VerificationStatus.fromInt(3))
        assertEquals(VerificationStatus.UNSUPPORTED_SIM_NOT_READY, VerificationStatus.fromInt(4))
    }

    @Test
    fun fromIntDefaultsToSupported() {
        // Documenting current behaviour: 1 and any unknown value read as SUPPORTED.
        assertEquals(VerificationStatus.SUPPORTED, VerificationStatus.fromInt(1))
        assertEquals(VerificationStatus.SUPPORTED, VerificationStatus.fromInt(0))
        assertEquals(VerificationStatus.SUPPORTED, VerificationStatus.fromInt(-1))
        assertEquals(VerificationStatus.SUPPORTED, VerificationStatus.fromInt(99))
    }

    @Test
    fun verificationCapabilityCarriesMethodAndStatus() {
        val capability = verificationCapability(9, VerificationStatus.UNSUPPORTED_SIM_NOT_READY)
        assertEquals(9, capability.verificationMethod)
        assertEquals(VerificationStatus.UNSUPPORTED_SIM_NOT_READY.value, capability.statusValue)
        assertEquals(VerificationStatus.UNSUPPORTED_SIM_NOT_READY, capability.status)
    }
}
