/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

/**
 * FIPS 186-2 (Change Notice 1, Appendix 3.1) SHA-1 general-purpose pseudo-random
 * function as mandated by RFC 4187 Section 7 for EAP-AKA key derivation.
 */
object Fips186Prf {
    private const val H0 = 0x67452301
    private const val H1 = 0xEFCDAB89.toInt()
    private const val H2 = 0x98BADCFE.toInt()
    private const val H3 = 0x10325476
    private const val H4 = 0xC3D2E1F0.toInt()

    /**
     * Generates [outputBytes] (must be a multiple of 20) from the 20-byte master key [seed].
     * For EAP-AKA, 160 bytes produce K_encr(16) || K_aut(16) || MSK(64) || EMSK(64).
     */
    fun derive(seed: ByteArray, outputBytes: Int = 160): ByteArray {
        require(seed.size == 20) { "FIPS 186-2 PRF seed must be 20 bytes, got ${seed.size}" }
        require(outputBytes > 0 && outputBytes % 20 == 0) {
            "Output length must be a positive multiple of 20 bytes, got $outputBytes"
        }

        val xkey = seed.copyOf()
        val output = ByteArray(outputBytes)
        val blocks = outputBytes / 20
        var outOffset = 0

        for (block in 0 until blocks) {
            val w = sha1CompressionG(xkey)
            System.arraycopy(w, 0, output, outOffset, 20)
            outOffset += 20
            addMod2To160InPlace(xkey, w)
        }
        return output
    }

    /**
     * Evaluates G(t, c) where t is the standard FIPS 180-1 SHA-1 IV and c is a 160-bit
     * value zero-padded on the right to a single 512-bit message block without SHA-1 length padding.
     */
    internal fun sha1CompressionG(input20: ByteArray): ByteArray {
        val w = IntArray(80)
        for (i in 0 until 5) {
            val base = i * 4
            w[i] = ((input20[base].toInt() and 0xFF) shl 24) or
                ((input20[base + 1].toInt() and 0xFF) shl 16) or
                ((input20[base + 2].toInt() and 0xFF) shl 8) or
                (input20[base + 3].toInt() and 0xFF)
        }
        for (i in 16 until 80) {
            val x = w[i - 3] xor w[i - 8] xor w[i - 14] xor w[i - 16]
            w[i] = (x shl 1) or (x ushr 31)
        }

        var a = H0
        var b = H1
        var c = H2
        var d = H3
        var e = H4

        for (i in 0 until 80) {
            val f: Int
            val k: Int
            when {
                i < 20 -> {
                    f = (b and c) or (b.inv() and d)
                    k = 0x5A827999
                }
                i < 40 -> {
                    f = b xor c xor d
                    k = 0x6ED9EBA1
                }
                i < 60 -> {
                    f = (b and c) or (b and d) or (c and d)
                    k = 0x8F1BBCDC.toInt()
                }
                else -> {
                    f = b xor c xor d
                    k = 0xCA62C1D6.toInt()
                }
            }
            val temp = ((a shl 5) or (a ushr 27)) + f + e + k + w[i]
            e = d
            d = c
            c = (b shl 30) or (b ushr 2)
            b = a
            a = temp
        }

        val out = ByteArray(20)
        writeIntBigEndian(out, 0, H0 + a)
        writeIntBigEndian(out, 4, H1 + b)
        writeIntBigEndian(out, 8, H2 + c)
        writeIntBigEndian(out, 12, H3 + d)
        writeIntBigEndian(out, 16, H4 + e)
        return out
    }

    private fun addMod2To160InPlace(xkey: ByteArray, w: ByteArray) {
        var carry = 1
        for (i in 19 downTo 0) {
            val sum = (xkey[i].toInt() and 0xFF) + (w[i].toInt() and 0xFF) + carry
            xkey[i] = (sum and 0xFF).toByte()
            carry = sum ushr 8
        }
    }

    private fun writeIntBigEndian(dest: ByteArray, offset: Int, value: Int) {
        dest[offset] = (value ushr 24).toByte()
        dest[offset + 1] = (value ushr 16).toByte()
        dest[offset + 2] = (value ushr 8).toByte()
        dest[offset + 3] = value.toByte()
    }
}
