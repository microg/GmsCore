/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import org.junit.Assert.assertEquals
import org.junit.Test
import org.microg.gms.constellation.core.proto.PendingVerificationInfo
import org.microg.gms.constellation.core.proto.UnverifiedInfo
import org.microg.gms.constellation.core.proto.Verification
import org.microg.gms.constellation.core.proto.VerificationInfo
import org.microg.gms.constellation.core.proto.VerificationMethod

/**
 * Pure-logic tests for the proto -> client status/method mappings.
 * These do not need a device, SIM or network.
 */
class VerificationMappingsTest {

    @Test
    fun unverifiedReasonMapsToStatus() {
        val expected = mapOf(
            UnverifiedInfo.Reason.UNKNOWN_REASON to Verification.Status.STATUS_UNKNOWN,
            UnverifiedInfo.Reason.THROTTLED to Verification.Status.STATUS_THROTTLED,
            UnverifiedInfo.Reason.FAILED to Verification.Status.STATUS_FAILED,
            UnverifiedInfo.Reason.SKIPPED to Verification.Status.STATUS_SKIPPED,
            UnverifiedInfo.Reason.NOT_REQUIRED to Verification.Status.STATUS_NOT_REQUIRED,
            UnverifiedInfo.Reason.PHONE_NUMBER_ENTRY_REQUIRED to
                Verification.Status.STATUS_PHONE_NUMBER_ENTRY_REQUIRED,
            UnverifiedInfo.Reason.INELIGIBLE to Verification.Status.STATUS_INELIGIBLE,
            UnverifiedInfo.Reason.DENIED to Verification.Status.STATUS_DENIED,
            UnverifiedInfo.Reason.NOT_IN_SERVICE to Verification.Status.STATUS_NOT_IN_SERVICE
        )
        // Guard against a new Reason being added without a mapping decision.
        assertEquals(expected.keys, UnverifiedInfo.Reason.values().toSet())
        for ((reason, status) in expected) {
            assertEquals(status, reason.toVerificationStatus())
        }
    }

    @Test
    fun stateIsDerivedFromWhichInfoIsSet() {
        assertEquals(Verification.State.UNKNOWN, Verification().state)
        assertEquals(
            Verification.State.VERIFIED,
            Verification(verification_info = VerificationInfo(phone_number = "+15551234567")).state
        )
        assertEquals(
            Verification.State.PENDING,
            Verification(pending_verification_info = PendingVerificationInfo()).state
        )
        assertEquals(
            Verification.State.NONE,
            Verification(unverified_info = UnverifiedInfo()).state
        )
    }

    @Test
    fun statePrecedenceIsVerifiedThenPendingThenNone() {
        val all = Verification(
            verification_info = VerificationInfo(phone_number = "+15551234567"),
            pending_verification_info = PendingVerificationInfo(),
            unverified_info = UnverifiedInfo()
        )
        assertEquals(Verification.State.VERIFIED, all.state)
        assertEquals(
            Verification.State.PENDING,
            Verification(
                pending_verification_info = PendingVerificationInfo(),
                unverified_info = UnverifiedInfo()
            ).state
        )
    }

    @Test
    fun effectiveStatusForVerifiedAndUnknown() {
        assertEquals(
            Verification.Status.STATUS_VERIFIED,
            Verification(verification_info = VerificationInfo(phone_number = "+1")).effectiveStatus
        )
        assertEquals(Verification.Status.STATUS_UNKNOWN, Verification().effectiveStatus)
    }

    @Test
    fun effectiveStatusForPendingKeepsExplicitStatus() {
        assertEquals(
            Verification.Status.STATUS_PENDING,
            Verification(pending_verification_info = PendingVerificationInfo()).effectiveStatus
        )
        assertEquals(
            Verification.Status.STATUS_THROTTLED,
            Verification(
                status = Verification.Status.STATUS_THROTTLED,
                pending_verification_info = PendingVerificationInfo()
            ).effectiveStatus
        )
    }

    @Test
    fun effectiveStatusForNoneComesFromUnverifiedReason() {
        assertEquals(
            Verification.Status.STATUS_DENIED,
            Verification(
                unverified_info = UnverifiedInfo(reason = UnverifiedInfo.Reason.DENIED)
            ).effectiveStatus
        )
        assertEquals(
            Verification.Status.STATUS_UNKNOWN,
            Verification(
                unverified_info = UnverifiedInfo(reason = UnverifiedInfo.Reason.UNKNOWN_REASON)
            ).effectiveStatus
        )
    }

    @Test
    fun statusMapsToClientStatus() {
        val expected = mapOf(
            Verification.Status.STATUS_UNKNOWN to 0,
            Verification.Status.STATUS_NONE to 0,
            Verification.Status.STATUS_VERIFIED to 1,
            Verification.Status.STATUS_FAILED to 2,
            Verification.Status.STATUS_THROTTLED to 3,
            Verification.Status.STATUS_SKIPPED to 4,
            Verification.Status.STATUS_NOT_REQUIRED to 5,
            Verification.Status.STATUS_PENDING to 6,
            Verification.Status.STATUS_PHONE_NUMBER_ENTRY_REQUIRED to 7,
            Verification.Status.STATUS_INELIGIBLE to 8,
            Verification.Status.STATUS_DENIED to 9,
            Verification.Status.STATUS_NOT_IN_SERVICE to 10
        )
        assertEquals(expected.keys, Verification.Status.values().toSet())
        for ((status, clientStatus) in expected) {
            assertEquals(clientStatus, status.toClientStatus())
        }
    }

    @Test
    fun methodMapsToClientMethod() {
        assertEquals(0, VerificationMethod.UNKNOWN.toClientMethod())
        // TS.43 is proto value 11 but public client method 9.
        assertEquals(11, VerificationMethod.TS43.value)
        assertEquals(9, VerificationMethod.TS43.toClientMethod())
        // All other methods pass their proto value through unchanged.
        for (method in VerificationMethod.values()) {
            if (method != VerificationMethod.UNKNOWN && method != VerificationMethod.TS43) {
                assertEquals(method.value, method.toClientMethod())
            }
        }
    }
}
