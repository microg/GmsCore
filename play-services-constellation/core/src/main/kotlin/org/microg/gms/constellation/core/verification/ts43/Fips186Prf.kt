/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core.verification.ts43

import java.security.MessageDigest

/**
 * NIST FIPS 186-2 Appendix 3.1 / 3.3 (Change Notice 1, omitting `mod q`) pseudo-random function
 * used by RFC 4187 Section 7 & Appendix A for EAP-AKA key derivation.
 *
 * `G(t, c)` evaluates the 80-round SHA-1 block compression function directly over a 512-bit
 * zero-extended `XVAL` (`c || 0^352`) without Merkle-Damgard `0x80` / message-length padding.
 */
object Fips186Prf {

    data class DerivedKeys(
        val masterKey: ByteArray,
        val kEncr: ByteArray,
        val kAut: ByteArray,
        val msk: ByteArray,
        val emsk: ByteArray
    )

    fun computeMasterKey(identityBytes: ByteArray, ik: ByteArray, ck: ByteArray): ByteArray {
        val sha1 = MessageDigest.getInstance("SHA-1")
        sha1.update(identityBytes)
        sha1.update(ik)
        sha1.update(ck)
        return sha1.digest()
    }

    fun generateFromSeed(xKeySeed: ByteArray, outputByteLength: Int = 160): ByteArray {
        require(xKeySeed.size == 20) { "FIPS 186-2 XKEY must be 160 bits (20 bytes)" }
        require(outputByteLength >= 0) { "outputByteLength must be non-negative" }
        if (outputByteLength == 0) return ByteArray(0)

        val blocks = (outputByteLength + 19) / 20
        val out = ByteArray(blocks * 20)
        val xKey = xKeySeed.copyOf()
        var outOffset = 0

        repeat(blocks) {
            val wi = sha1CompressWithoutPadding(xKey)
            System.arraycopy(wi, 0, out, outOffset, 20)
            outOffset += 20

            // XKEY = (1 + XKEY + w_i) mod 2^160
            var carry = 1
            for (idx in 19 downTo 0) {
                val sum = (xKey[idx].toInt() and 0xFF) + (wi[idx].toInt() and 0xFF) + carry
                xKey[idx] = sum.toByte()
                carry = sum ushr 8
            }
        }

        return if (out.size == outputByteLength) out else out.copyOf(outputByteLength)
    }

    fun deriveEapAkaKeys(
        identityBytes: ByteArray,
        ik: ByteArray,
        ck: ByteArray
    ): DerivedKeys {
        val mk = computeMasterKey(identityBytes, ik, ck)
        val prfBytes = generateFromSeed(mk, 160)
        return DerivedKeys(
            masterKey = mk,
            kEncr = prfBytes.copyOfRange(0, 16),
            kAut = prfBytes.copyOfRange(16, 32),
            msk = prfBytes.copyOfRange(32, 96),
            emsk = prfBytes.copyOfRange(96, 160)
        )
    }

    internal fun sha1CompressWithoutPadding(input20Bytes: ByteArray): ByteArray {
        val w = IntArray(80)
        for (i in 0 until 5) {
            val base = i * 4
            w[i] = ((input20Bytes[base].toInt() and 0xFF) shl 24) or
                ((input20Bytes[base + 1].toInt() and 0xFF) shl 16) or
                ((input20Bytes[base + 2].toInt() and 0xFF) shl 8) or
                (input20Bytes[base + 3].toInt() and 0xFF)
        }
        // w[5..15] remain 0 (zero-padding XVAL from 160 bits to 512 bits per FIPS 186-2 Appendix 3.3)
        for (t in 16 until 80) {
            val x = w[t - 3] xor w[t - 8] xor w[t - 14] xor w[t - 16]
            w[t] = (x shl 1) or (x ushr 31)
        }

        val h0 = 0x67452301
        val h1 = 0xEFCDAB89.toInt()
        val h2 = 0x98BADCFE.toInt()
        val h3 = 0x10325476
        val h4 = 0xC3D2E1F0.toInt()

        var a = h0
        var b = h1
        var c = h2
        var d = h3
        var e = h4

        for (t in 0 until 80) {
            val f: Int
            val k: Int
            when {
                t < 20 -> {
                    f = (b and c) or (b.inv() and d)
                    k = 0x5A827999
                }
                t < 40 -> {
                    f = b xor c xor d
                    k = 0x6ED9EBA1
                }
                t < 60 -> {
                    f = (b and c) or (b and d) or (c and d)
                    k = 0x8F1BBCDC.toInt()
                }
                else -> {
                    f = b xor c xor d
                    k = 0xCA62C1D6.toInt()
                }
            }
            val temp = ((a shl 5) or (a ushr 27)) + f + e + k + w[t]
            e = d
            d = c
            c = (b shl 30) or (b ushr 2)
            b = a
            a = temp
        }

        val out = ByteArray(20)
        writeBigEndianInt(out, 0, h0 + a)
        writeBigEndianInt(out, 4, h1 + b)
        writeBigEndianInt(out, 8, h2 + c)
        writeBigEndianInt(out, 12, h3 + d)
        writeBigEndianInt(out, 16, h4 + e)
        return out
    }

    private fun writeBigEndianInt(dest: ByteArray, offset: Int, value: Int) {
        dest[offset] = (value ushr 24).toByte()
        dest[offset + 1] = (value ushr 16).toByte()
        dest[offset + 2] = (value ushr 8).toByte()
        dest[offset + 3] = value.toByte()
    }
}
