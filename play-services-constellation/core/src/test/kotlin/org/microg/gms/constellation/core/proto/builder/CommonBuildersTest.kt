/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core.proto.builder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.microg.gms.constellation.core.proto.AuditToken
import org.microg.gms.constellation.core.proto.Param
import org.microg.gms.constellation.core.proto.UnverifiedInfo
import org.microg.gms.constellation.core.proto.Verification
import org.microg.gms.constellation.core.proto.VerificationInfo
import org.microg.gms.constellation.core.proto.VerificationMethod

/**
 * Pure-logic tests for the proto builders / generated proto types.
 * The Bundle-backed part of [Param.getList] needs an Android runtime and
 * is intentionally not covered here; only the null-extras path is.
 */
class CommonBuildersTest {

    @Test
    fun paramListFromNullExtrasIsEmpty() {
        assertTrue(Param.getList(null).isEmpty())
    }

    @Test
    fun auditTokenGenerateProducesUniqueUuids() {
        val first = AuditToken.generate()
        val second = AuditToken.generate()
        val firstUuid = first.metadata?.uuid
        val secondUuid = second.metadata?.uuid
        assertNotNull(firstUuid)
        assertNotNull(secondUuid)
        assertNotEquals(firstUuid, secondUuid)
    }

    @Test
    fun paramSurvivesWireRoundTrip() {
        val param = Param(key = "verification_method", value_ = "9")
        assertEquals(param, Param.ADAPTER.decode(Param.ADAPTER.encode(param)))
    }

    @Test
    fun verificationSurvivesWireRoundTrip() {
        val verification = Verification(
            status = Verification.Status.STATUS_VERIFIED,
            verification_info = VerificationInfo(
                phone_number = "+15551234567",
                challenge_method = VerificationMethod.TS43
            ),
            api_params = listOf(Param(key = "k", value_ = "v"))
        )
        assertEquals(verification, Verification.ADAPTER.decode(Verification.ADAPTER.encode(verification)))
    }

    @Test
    fun unverifiedInfoSurvivesWireRoundTrip() {
        val info = UnverifiedInfo(
            reason = UnverifiedInfo.Reason.THROTTLED,
            challenge_method = VerificationMethod.MO_SMS
        )
        assertEquals(info, UnverifiedInfo.ADAPTER.decode(UnverifiedInfo.ADAPTER.encode(info)))
    }
}
