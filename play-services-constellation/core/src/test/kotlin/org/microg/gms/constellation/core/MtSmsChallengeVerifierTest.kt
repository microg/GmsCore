/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class MtSmsChallengeVerifierTest {

    @Test
    fun assembleMultipartCombinesSegmentsBySenderInOrder() {
        val parts = listOf(
            "+15550001" to "Google verification ",
            "+15550002" to "Unrelated promo",
            "+15550001" to "code: ABC12345"
        )
        val assembled = MtSmsChallengeVerifier.assembleMultipartMessages(parts)
        assertEquals(2, assembled.size)
        assertEquals("+15550001" to "Google verification code: ABC12345", assembled[0])
        assertEquals("+15550002" to "Unrelated promo", assembled[1])
    }

    @Test
    fun matchesDirectSubstringRegexAndFallbackCode() {
        val messages = listOf(
            "+15550002" to "Your package has arrived",
            "+15550001" to "Google is verifying this device. Code: XY98Z7"
        )

        val exact = MtSmsChallengeVerifier.matchChallengeSms("XY98Z7", messages)
        assertNotNull(exact)
        assertEquals("+15550001", exact!!.first)

        val regex = MtSmsChallengeVerifier.matchChallengeSms("Code:\\s+[A-Z0-9]{6}", messages)
        assertNotNull(regex)
        assertEquals("+15550001", regex!!.first)

        val fallbackToken = MtSmsChallengeVerifier.matchChallengeSms("Verify with token XY98Z7 on phone", messages)
        assertNotNull(fallbackToken)
        assertEquals("+15550001", fallbackToken!!.first)

        val noMatch = MtSmsChallengeVerifier.matchChallengeSms(
            "EXACT_MISSING_999999",
            listOf("+15550002" to "Weekly newsletter without codes")
        )
        assertNull(noMatch)
    }

    @Test
    fun registeredSmsSenderHashMatching() {
        val sender = "+15551234567"
        val hash = MessageDigest.getInstance("SHA-256").digest(sender.toByteArray(Charsets.UTF_8))
        assertTrue(RegisteredSmsChallengeVerifier.matchesVerifiedSender(sender, listOf(hash)))
        assertFalse(RegisteredSmsChallengeVerifier.matchesVerifiedSender("+15559999999", listOf(hash)))
    }
}
