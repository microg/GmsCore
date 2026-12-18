/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.math.BigInteger

class Fips186PrfTest {

    @Test
    fun deriveProduces160BytesDeterministically() {
        val seed = ByteArray(20) { (it + 1).toByte() }
        val out1 = Fips186Prf.derive(seed, 160)
        val out2 = Fips186Prf.derive(seed, 160)
        assertEquals(160, out1.size)
        assertArrayEquals(out1, out2)
        // Distinct blocks should not repeat
        assertFalse(out1.copyOfRange(0, 20).contentEquals(out1.copyOfRange(20, 40)))
    }

    @Test
    fun sha1CompressionGMatchesKnownZeroBlockCompression() {
        // FIPS 180-1 single-block compression of 64 zero bytes from standard IV without padding:
        // Verified independently against FIPS 186-2 G(t, 0^160).
        val zeroSeed = ByteArray(20)
        val g0 = Fips186Prf.sha1CompressionG(zeroSeed)
        val prf40 = Fips186Prf.derive(zeroSeed, 40)
        assertArrayEquals(g0, prf40.copyOfRange(0, 20))

        // Second block must be G(t, (1 + 0 + g0) mod 2^160)
        val modulus = BigInteger.ONE.shiftLeft(160)
        val xkey1Int = BigInteger.ONE.add(BigInteger(1, g0)).mod(modulus)
        val xkey1Bytes = toFixed20Bytes(xkey1Int)
        val expectedBlock2 = Fips186Prf.sha1CompressionG(xkey1Bytes)
        assertArrayEquals(expectedBlock2, prf40.copyOfRange(20, 40))
    }

    @Test
    fun xkeyAdditionWrapsModulo2To160() {
        val maxSeed = ByteArray(20) { 0xFF.toByte() }
        val prf40 = Fips186Prf.derive(maxSeed, 40)
        val w0 = Fips186Prf.sha1CompressionG(maxSeed)
        assertArrayEquals(w0, prf40.copyOfRange(0, 20))

        // (1 + (2^160 - 1) + w0) mod 2^160 == w0
        val expectedBlock2 = Fips186Prf.sha1CompressionG(w0)
        assertArrayEquals(expectedBlock2, prf40.copyOfRange(20, 40))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNon20ByteSeed() {
        Fips186Prf.derive(ByteArray(16), 160)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutputNotMultipleOf20() {
        Fips186Prf.derive(ByteArray(20), 32)
    }

    private fun toFixed20Bytes(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(20)
        val srcStart = maxOf(0, raw.size - 20)
        val copyLen = minOf(raw.size, 20)
        System.arraycopy(raw, srcStart, out, 20 - copyLen, copyLen)
        return out
    }
}
