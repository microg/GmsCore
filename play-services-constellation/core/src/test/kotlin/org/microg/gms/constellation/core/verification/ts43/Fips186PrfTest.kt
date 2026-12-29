/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core.verification.ts43

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Tests for the FIPS 186-2 PRF used by the TS.43 / EAP-AKA' key derivation
 * (RFC 4187 section 7 slicing). Pure JVM logic, no device needed.
 *
 * The fixed vector below is a regression vector captured from the current
 * implementation; it is not an RFC test vector. It exists so that any
 * accidental change to the derivation is caught in review.
 */
class Fips186PrfTest {

    private val identity = "0user@example.com".toByteArray(Charsets.UTF_8)
    private val ik = ByteArray(16) { it.toByte() }
    private val ck = ByteArray(16) { (it + 16).toByte() }

    @Test
    fun derivesAllFourKeysWithRfc4187Sizes() {
        val keys = Fips186Prf.deriveKeys(identity, ik, ck)
        assertEquals(setOf("K_encr", "K_aut", "MSK", "EMSK"), keys.keys)
        assertEquals(16, keys.getValue("K_encr").size)
        assertEquals(16, keys.getValue("K_aut").size)
        assertEquals(64, keys.getValue("MSK").size)
        assertEquals(64, keys.getValue("EMSK").size)
    }

    @Test
    fun derivationIsDeterministic() {
        val first = Fips186Prf.deriveKeys(identity, ik, ck)
        val second = Fips186Prf.deriveKeys(identity, ik, ck)
        for (name in first.keys) {
            assertArrayEquals(first.getValue(name), second.getValue(name))
        }
    }

    @Test
    fun differentInputsDeriveDifferentKeys() {
        val base = Fips186Prf.deriveKeys(identity, ik, ck)
        val otherIdentity = Fips186Prf.deriveKeys("1user@example.com".toByteArray(), ik, ck)
        val otherIk = Fips186Prf.deriveKeys(identity, ck, ck)
        val otherCk = Fips186Prf.deriveKeys(identity, ik, ik)
        for (other in listOf(otherIdentity, otherIk, otherCk)) {
            assertFalse(base.getValue("MSK").contentEquals(other.getValue("MSK")))
            assertFalse(base.getValue("K_encr").contentEquals(other.getValue("K_encr")))
        }
    }

    @Test
    fun keySlicesDoNotOverlap() {
        val keys = Fips186Prf.deriveKeys(identity, ik, ck)
        val slices = listOf("K_encr", "K_aut", "MSK", "EMSK").map { keys.getValue(it) }
        for (i in slices.indices) {
            for (j in i + 1 until slices.size) {
                assertFalse(slices[i].contentEquals(slices[j]))
            }
        }
    }

    @Test
    fun emptyInputsStillDeriveKeys() {
        val keys = Fips186Prf.deriveKeys(ByteArray(0), ByteArray(0), ByteArray(0))
        assertEquals(64, keys.getValue("MSK").size)
    }

    @Test
    fun regressionVector() {
        val keys = Fips186Prf.deriveKeys(identity, ik, ck)
        assertEquals(REGRESSION_K_ENCR, keys.getValue("K_encr").toHex())
        assertEquals(REGRESSION_K_AUT, keys.getValue("K_aut").toHex())
        assertEquals(REGRESSION_MSK, keys.getValue("MSK").toHex())
        assertEquals(REGRESSION_EMSK, keys.getValue("EMSK").toHex())
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private companion object {
        const val REGRESSION_K_ENCR = "0c205d3b4b4d63afa058b405d14603c8"
        const val REGRESSION_K_AUT = "db8444e5f8c34f38a36028289e80bcd2"
        const val REGRESSION_MSK = "4a86021a73d70fb5003b070b0b1d3cb8df831c897c2660686d4fc37e5d759f98cbae21508f7ea131147976a969f9f1fb5664b15bddde1d4d2eff50c104343171"
        const val REGRESSION_EMSK = "45dd84ec73498cf56c43c0cf2a6804cc681f6686e73f094ba8f5fca6332b44205a139d5347757104e2744d46913460651ed8937e1d24819d2ad8eaced3ad7e58"
    }
}
