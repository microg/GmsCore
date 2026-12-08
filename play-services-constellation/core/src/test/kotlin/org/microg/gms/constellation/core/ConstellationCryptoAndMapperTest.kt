/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.microg.gms.constellation.core.proto.UnverifiedInfo
import org.microg.gms.constellation.core.proto.Verification
import org.microg.gms.constellation.core.proto.VerificationMethod
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec

class ConstellationCryptoAndMapperTest {

    @Test
    fun ecdsaP256SigningRoundTripAndTamperRejection() {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        val keyPair = generator.generateKeyPair()

        val iidToken = "sample-iid-token-abc123"
        val ts = VerificationStatusMapper.timestampFromMillis(1700000000123L)
        assertEquals(1700000000L, ts.seconds)
        assertEquals(123_000_000, ts.nanos)
        assertEquals(1700000000123L, VerificationStatusMapper.timestampToMillis(ts))
        assertEquals("sample-iid-token-abc123:1700000000:123000000", ConstellationCredentials.formatSigningInput(iidToken, ts))

        val sig = ConstellationCredentials.signIidString(keyPair, iidToken, ts)
        assertTrue(ConstellationCredentials.verifyIidSignature(keyPair, iidToken, ts, sig))
        assertFalse(ConstellationCredentials.verifyIidSignature(keyPair, "different-token", ts, sig))
        assertFalse(
            ConstellationCredentials.verifyIidSignature(
                keyPair,
                iidToken,
                VerificationStatusMapper.timestampFromMillis(1700000000124L),
                sig
            )
        )
    }

    @Test
    fun droidGuardIidHashIs32CharUnpaddedBase64() {
        val hash = ConstellationCredentials.computeDroidGuardIidHash("test-iid-token")
        assertEquals(32, hash.length)
        assertFalse(hash.contains("="))
        assertFalse(hash.contains("\n"))
    }

    @Test
    fun verificationMethodAndStatusMappingsMatchWireSpec() {
        assertEquals(0, VerificationStatusMapper.toClientMethod(VerificationMethod.UNKNOWN))
        assertEquals(1, VerificationStatusMapper.toClientMethod(VerificationMethod.MO_SMS))
        assertEquals(2, VerificationStatusMapper.toClientMethod(VerificationMethod.MT_SMS))
        assertEquals(3, VerificationStatusMapper.toClientMethod(VerificationMethod.CARRIER_ID))
        assertEquals(7, VerificationStatusMapper.toClientMethod(VerificationMethod.REGISTERED_SMS))
        assertEquals(9, VerificationStatusMapper.toClientMethod(VerificationMethod.TS43))

        assertEquals(VerificationMethod.TS43, VerificationStatusMapper.fromClientMethod(9))
        assertEquals(VerificationMethod.MT_SMS, VerificationStatusMapper.fromClientMethod(2))
        assertEquals(VerificationMethod.UNKNOWN, VerificationStatusMapper.fromClientMethod(999))

        assertEquals(0, VerificationStatusMapper.toClientStatus(Verification.Status.STATUS_UNKNOWN))
        assertEquals(0, VerificationStatusMapper.toClientStatus(Verification.Status.STATUS_NONE))
        assertEquals(1, VerificationStatusMapper.toClientStatus(Verification.Status.STATUS_VERIFIED))
        assertEquals(2, VerificationStatusMapper.toClientStatus(Verification.Status.STATUS_FAILED))
        assertEquals(3, VerificationStatusMapper.toClientStatus(Verification.Status.STATUS_THROTTLED))
        assertEquals(4, VerificationStatusMapper.toClientStatus(Verification.Status.STATUS_SKIPPED))
        assertEquals(5, VerificationStatusMapper.toClientStatus(Verification.Status.STATUS_NOT_REQUIRED))
        assertEquals(6, VerificationStatusMapper.toClientStatus(Verification.Status.STATUS_PENDING))
        assertEquals(7, VerificationStatusMapper.toClientStatus(Verification.Status.STATUS_PHONE_NUMBER_ENTRY_REQUIRED))
        assertEquals(8, VerificationStatusMapper.toClientStatus(Verification.Status.STATUS_INELIGIBLE))
        assertEquals(9, VerificationStatusMapper.toClientStatus(Verification.Status.STATUS_DENIED))
        assertEquals(10, VerificationStatusMapper.toClientStatus(Verification.Status.STATUS_NOT_IN_SERVICE))

        assertEquals(3, VerificationStatusMapper.fromUnverifiedReason(UnverifiedInfo.Reason.THROTTLED))
        assertEquals(9, VerificationStatusMapper.fromUnverifiedReason(UnverifiedInfo.Reason.DENIED))
    }
}
