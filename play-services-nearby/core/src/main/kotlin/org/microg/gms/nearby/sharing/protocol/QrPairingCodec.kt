/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.protocol

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class QrSenderKeyContext(
    val keyPair: KeyPair,
    val rawKeyBytes: ByteArray,
    val qrUrl: String,
    val advertisingToken: ByteArray,
    val nameEncryptionKey: ByteArray,
) {
    fun signAuthStringP1363(authString: ByteArray): ByteArray {
        val sig = Signature.getInstance("SHA256withECDSA")
        sig.initSign(keyPair.private as ECPrivateKey)
        sig.update(authString)
        val der = sig.sign()
        return QrPairingCodec.derToP1363(der)
    }

    fun decryptHiddenEndpointName(tlvPayload: ByteArray): String? {
        if (tlvPayload.size == advertisingToken.size &&
            MessageDigest.isEqual(tlvPayload, advertisingToken)
        ) {
            return null
        }
        if (tlvPayload.size < 12 + 16) return null
        return try {
            val iv = tlvPayload.copyOfRange(0, 12)
            val cipherAndTag = tlvPayload.copyOfRange(12, tlvPayload.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(nameEncryptionKey, "AES"),
                GCMParameterSpec(128, iv),
            )
            cipher.updateAAD(advertisingToken)
            val plain = cipher.doFinal(cipherAndTag)
            String(plain, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun matchesReceiverTlv(tlvPayload: ByteArray): Boolean {
        if (tlvPayload.size == advertisingToken.size &&
            MessageDigest.isEqual(tlvPayload, advertisingToken)
        ) {
            return true
        }
        return decryptHiddenEndpointName(tlvPayload) != null
    }
}

data class QrReceiverKeyContext(
    val senderPublicKey: ECPublicKey,
    val rawKeyBytes: ByteArray,
    val qrUrl: String,
    val advertisingToken: ByteArray,
    val nameEncryptionKey: ByteArray,
) {
    fun buildTlvPayload(deviceName: String, isVisible: Boolean): ByteArray {
        if (isVisible) {
            return advertisingToken.copyOf()
        }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(nameEncryptionKey, "AES"),
            GCMParameterSpec(128, iv),
        )
        cipher.updateAAD(advertisingToken)
        val ciphertext = cipher.doFinal(deviceName.toByteArray(Charsets.UTF_8))
        return ByteArray(iv.size + ciphertext.size).also {
            System.arraycopy(iv, 0, it, 0, iv.size)
            System.arraycopy(ciphertext, 0, it, iv.size, ciphertext.size)
        }
    }

    fun verifyAuthStringSignatureP1363(authString: ByteArray, signatureP1363: ByteArray?): Boolean {
        if (signatureP1363 == null || signatureP1363.size != 64) return false
        return try {
            val der = QrPairingCodec.p1363ToDer(signatureP1363)
            val sig = Signature.getInstance("SHA256withECDSA")
            sig.initVerify(senderPublicKey)
            sig.update(authString)
            sig.verify(der)
        } catch (_: Exception) {
            false
        }
    }
}

object QrPairingCodec {
    private val P = BigInteger("FFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFF", 16)
    private val A = BigInteger("FFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFC", 16)
    private val B = BigInteger("5AC635D8AA3A93E7B3EBBD55769886BC651D06B0CC53B0F63BCE3C3E27D2604B", 16)
    // Since P ≡ 3 (mod 4), modular square root is rhs^((P + 1) / 4) mod P.
    private val SQRT_EXP = P.add(BigInteger.ONE).shiftRight(2)

    fun generateSenderKeyContext(): QrSenderKeyContext {
        val kp = P256KeyCodec.generateKeyPair()
        val pub = kp.public as ECPublicKey
        val raw = encodeCompressedKey35(pub)
        val url = QuickShareConstants.QR_URL_PREFIX + Base64UrlCodec.encodeNoPad(raw)
        val advToken = HkdfSha256.derive(
            ikm = raw,
            salt = null,
            info = "advertisingContext".toByteArray(Charsets.UTF_8),
            length = 16,
        )
        val encKey = HkdfSha256.derive(
            ikm = raw,
            salt = null,
            info = "encryptionKey".toByteArray(Charsets.UTF_8),
            length = 16,
        )
        return QrSenderKeyContext(
            keyPair = kp,
            rawKeyBytes = raw,
            qrUrl = url,
            advertisingToken = advToken,
            nameEncryptionKey = encKey,
        )
    }

    fun parseQrUrl(qrUrlOrKey: String): QrReceiverKeyContext? {
        val trimmed = qrUrlOrKey.trim()
        val fragmentIdx = trimmed.indexOf("key=")
        val encodedKey = when {
            fragmentIdx >= 0 -> trimmed.substring(fragmentIdx + 4).substringBefore('&')
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> return null
            else -> trimmed
        }
        val raw = Base64UrlCodec.decode(encodedKey) ?: return null
        if (raw.size != 35) return null
        val pub = decodeCompressedKey35(raw) ?: return null
        val advToken = HkdfSha256.derive(
            ikm = raw,
            salt = null,
            info = "advertisingContext".toByteArray(Charsets.UTF_8),
            length = 16,
        )
        val encKey = HkdfSha256.derive(
            ikm = raw,
            salt = null,
            info = "encryptionKey".toByteArray(Charsets.UTF_8),
            length = 16,
        )
        return QrReceiverKeyContext(
            senderPublicKey = pub,
            rawKeyBytes = raw,
            qrUrl = QuickShareConstants.QR_URL_PREFIX + Base64UrlCodec.encodeNoPad(raw),
            advertisingToken = advToken,
            nameEncryptionKey = encKey,
        )
    }

    fun encodeCompressedKey35(publicKey: ECPublicKey): ByteArray {
        val x = publicKey.w.affineX
        val y = publicKey.w.affineY
        val out = ByteArray(35)
        out[0] = 0x00
        out[1] = 0x00
        out[2] = if (y.testBit(0)) 0x03 else 0x02
        val xUnsigned = toFixedUnsigned32(x)
        System.arraycopy(xUnsigned, 0, out, 3, 32)
        return out
    }

    fun decodeCompressedKey35(raw: ByteArray): ECPublicKey? {
        if (raw.size != 35) return null
        if (raw[0].toInt() != 0 || raw[1].toInt() != 0) return null
        val parity = raw[2].toInt() and 0xFF
        if (parity != 0x02 && parity != 0x03) return null
        val wantOdd = parity == 0x03
        val x = BigInteger(1, raw.copyOfRange(3, 35))
        if (x <= BigInteger.ZERO || x >= P) return null
        val rhs = x.modPow(BigInteger.valueOf(3), P)
            .add(A.multiply(x))
            .add(B)
            .mod(P)
        var y = rhs.modPow(SQRT_EXP, P)
        if (y.multiply(y).mod(P) != rhs) return null
        if (y.testBit(0) != wantOdd) {
            y = P.subtract(y)
        }
        return try {
            P256KeyCodec.validatePointOnCurve(x, y)
            val spec = ECPublicKeySpec(ECPoint(x, y), P256KeyCodec.curveSpec)
            KeyFactory.getInstance("EC").generatePublic(spec) as ECPublicKey
        } catch (_: Exception) {
            null
        }
    }

    fun derToP1363(der: ByteArray): ByteArray {
        if (der.size < 8 || der[0] != 0x30.toByte()) {
            throw IllegalArgumentException("Invalid ASN.1 DER ECDSA signature")
        }
        var idx = 2
        if ((der[1].toInt() and 0x80) != 0) {
            val lenBytes = der[1].toInt() and 0x7F
            idx = 2 + lenBytes
        }
        if (der[idx] != 0x02.toByte()) throw IllegalArgumentException("Expected INTEGER r")
        val rLen = der[idx + 1].toInt() and 0xFF
        val r = BigInteger(1, der.copyOfRange(idx + 2, idx + 2 + rLen))
        idx += 2 + rLen
        if (der[idx] != 0x02.toByte()) throw IllegalArgumentException("Expected INTEGER s")
        val sLen = der[idx + 1].toInt() and 0xFF
        val s = BigInteger(1, der.copyOfRange(idx + 2, idx + 2 + sLen))

        val out = ByteArray(64)
        System.arraycopy(toFixedUnsigned32(r), 0, out, 0, 32)
        System.arraycopy(toFixedUnsigned32(s), 0, out, 32, 32)
        return out
    }

    fun p1363ToDer(p1363: ByteArray): ByteArray {
        require(p1363.size == 64) { "IEEE P1363 P-256 signature must be 64 bytes" }
        val r = BigInteger(1, p1363.copyOfRange(0, 32)).toByteArray()
        val s = BigInteger(1, p1363.copyOfRange(32, 64)).toByteArray()
        val bodyLen = 2 + r.size + 2 + s.size
        val out = ByteArrayOutputStream(2 + bodyLen)
        out.write(0x30)
        out.write(bodyLen)
        out.write(0x02)
        out.write(r.size)
        out.write(r)
        out.write(0x02)
        out.write(s.size)
        out.write(s)
        return out.toByteArray()
    }

    private fun toFixedUnsigned32(n: BigInteger): ByteArray {
        val raw = n.toByteArray()
        val out = ByteArray(32)
        if (raw.size == 32) {
            System.arraycopy(raw, 0, out, 0, 32)
        } else if (raw.size > 32) {
            // Leading sign byte 0x00
            System.arraycopy(raw, raw.size - 32, out, 0, 32)
        } else {
            System.arraycopy(raw, 0, out, 32 - raw.size, raw.size)
        }
        return out
    }
}

/**
 * Dependency-free ISO/IEC 18004 QR Code matrix generator (Byte mode, ECC Level L, Versions 1..10).
 * Supports 86+ character Quick Share URLs cleanly (Version 5-L holds up to 106 bytes).
 */
object QrMatrixGenerator {
    private val TOTAL_CODEWORDS = intArrayOf(0, 26, 44, 70, 100, 134, 172, 196, 242, 292, 346)
    private val ECC_CODEWORDS_L = intArrayOf(0, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18)
    private val NUM_BLOCKS_L = intArrayOf(0, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4)

    private val ALIGNMENT_CENTERS = arrayOf(
        intArrayOf(),
        intArrayOf(),
        intArrayOf(6, 18),
        intArrayOf(6, 22),
        intArrayOf(6, 26),
        intArrayOf(6, 30),
        intArrayOf(6, 34),
        intArrayOf(6, 22, 38),
        intArrayOf(6, 24, 42),
        intArrayOf(6, 26, 46),
        intArrayOf(6, 28, 50),
    )

    fun encode(text: String): Array<BooleanArray> {
        val payload = text.toByteArray(Charsets.UTF_8)
        var version = 1
        while (version <= 10) {
            val dataCapBits = dataCodewords(version) * 8
            val headerBits = 4 + (if (version <= 9) 8 else 16)
            if (headerBits + payload.size * 8 <= dataCapBits) break
            version++
        }
        require(version <= 10) { "QR payload exceeds Version 10-L capacity (${payload.size} bytes)" }

        val dataCw = buildDataCodewords(version, payload)
        val finalMessage = interleaveWithEcc(version, dataCw)

        val size = version * 4 + 17
        val modules = Array(size) { BooleanArray(size) }
        val isFunction = Array(size) { BooleanArray(size) }

        drawFunctionPatterns(version, modules, isFunction)
        drawCodewords(finalMessage, modules, isFunction)

        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        for (mask in 0..7) {
            val candidate = Array(size) { r -> modules[r].copyOf() }
            applyMask(mask, candidate, isFunction)
            drawFormatBits(mask, candidate, isFunction)
            if (version >= 7) drawVersionBits(version, candidate)
            val p = computePenalty(candidate)
            if (p < bestPenalty) {
                bestPenalty = p
                bestMask = mask
            }
        }

        applyMask(bestMask, modules, isFunction)
        drawFormatBits(bestMask, modules, isFunction)
        if (version >= 7) drawVersionBits(version, modules)
        return modules
    }

    private fun dataCodewords(version: Int): Int =
        TOTAL_CODEWORDS[version] - ECC_CODEWORDS_L[version] * NUM_BLOCKS_L[version]

    private fun buildDataCodewords(version: Int, payload: ByteArray): ByteArray {
        val capCodewords = dataCodewords(version)
        val capBits = capCodewords * 8
        val bits = ArrayList<Int>(capBits)

        fun appendBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                bits.add((value ushr i) and 1)
            }
        }

        appendBits(0b0100, 4) // Byte mode
        appendBits(payload.size, if (version <= 9) 8 else 16)
        for (b in payload) {
            appendBits(b.toInt() and 0xFF, 8)
        }
        val terminator = minOf(4, capBits - bits.size)
        appendBits(0, terminator)
        while (bits.size % 8 != 0) bits.add(0)

        val out = ByteArray(capCodewords)
        var byteIdx = 0
        var bitIdx = 0
        while (bitIdx < bits.size) {
            var v = 0
            for (j in 0 until 8) {
                v = (v shl 1) or bits[bitIdx + j]
            }
            out[byteIdx++] = v.toByte()
            bitIdx += 8
        }
        var padToggle = true
        while (byteIdx < capCodewords) {
            out[byteIdx++] = (if (padToggle) 0xEC else 0x11).toByte()
            padToggle = !padToggle
        }
        return out
    }

    private fun interleaveWithEcc(version: Int, data: ByteArray): ByteArray {
        val numBlocks = NUM_BLOCKS_L[version]
        val eccLen = ECC_CODEWORDS_L[version]
        val rawCodewords = TOTAL_CODEWORDS[version]
        val numShortBlocks = numBlocks - (rawCodewords % numBlocks)
        val shortBlockTotalLen = rawCodewords / numBlocks
        val shortDataLen = shortBlockTotalLen - eccLen

        val dataBlocks = Array(numBlocks) { ByteArray(0) }
        val eccBlocks = Array(numBlocks) { ByteArray(0) }
        val gen = rsGeneratorPoly(eccLen)

        var offset = 0
        for (i in 0 until numBlocks) {
            val dLen = shortDataLen + (if (i < numShortBlocks) 0 else 1)
            val block = data.copyOfRange(offset, offset + dLen)
            offset += dLen
            dataBlocks[i] = block
            eccBlocks[i] = rsComputeRemainder(block, gen)
        }

        val out = ByteArray(rawCodewords)
        var idx = 0
        val maxDataLen = shortDataLen + (if (numShortBlocks < numBlocks) 1 else 0)
        for (col in 0 until maxDataLen) {
            for (b in 0 until numBlocks) {
                if (col < dataBlocks[b].size) {
                    out[idx++] = dataBlocks[b][col]
                }
            }
        }
        for (col in 0 until eccLen) {
            for (b in 0 until numBlocks) {
                out[idx++] = eccBlocks[b][col]
            }
        }
        return out
    }

    private fun gfMul(x: Int, y: Int): Int {
        var z = 0
        for (i in 7 downTo 0) {
            z = (z shl 1) xor ((z ushr 7) * 0x11D)
            z = z xor (((y ushr i) and 1) * x)
        }
        return z
    }

    private fun rsGeneratorPoly(degree: Int): ByteArray {
        val result = ByteArray(degree)
        result[degree - 1] = 1
        var root = 1
        for (i in 0 until degree) {
            for (j in 0 until degree) {
                result[j] = gfMul(result[j].toInt() and 0xFF, root).toByte()
                if (j + 1 < degree) {
                    result[j] = ((result[j].toInt() and 0xFF) xor (result[j + 1].toInt() and 0xFF)).toByte()
                }
            }
            root = gfMul(root, 0x02)
        }
        return result
    }

    private fun rsComputeRemainder(data: ByteArray, generator: ByteArray): ByteArray {
        val result = ByteArray(generator.size)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor (result[0].toInt() and 0xFF)
            System.arraycopy(result, 1, result, 0, result.size - 1)
            result[result.size - 1] = 0
            for (i in generator.indices) {
                result[i] = ((result[i].toInt() and 0xFF) xor gfMul(generator[i].toInt() and 0xFF, factor)).toByte()
            }
        }
        return result
    }

    private fun drawFunctionPatterns(
        version: Int,
        modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
    ) {
        val size = modules.size
        fun setFunc(x: Int, y: Int, dark: Boolean) {
            if (x in 0 until size && y in 0 until size) {
                modules[y][x] = dark
                isFunction[y][x] = true
            }
        }

        // Timing patterns
        for (i in 0 until size) {
            setFunc(6, i, i % 2 == 0)
            setFunc(i, 6, i % 2 == 0)
        }

        // Finder patterns + separators
        fun drawFinder(cx: Int, cy: Int) {
            for (dy in -4..4) {
                for (dx in -4..4) {
                    val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    setFunc(cx + dx, cy + dy, dist != 2 && dist != 4)
                }
            }
        }
        drawFinder(3, 3)
        drawFinder(size - 4, 3)
        drawFinder(3, size - 4)

        // Alignment patterns
        val centers = ALIGNMENT_CENTERS[version]
        for (i in centers.indices) {
            for (j in centers.indices) {
                if ((i == 0 && j == 0) ||
                    (i == 0 && j == centers.lastIndex) ||
                    (i == centers.lastIndex && j == 0)
                ) continue
                val cx = centers[j]
                val cy = centers[i]
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        setFunc(cx + dx, cy + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1)
                    }
                }
            }
        }

        // Reserve format bits + dark module
        for (i in 0..8) {
            if (i != 6) {
                setFunc(8, i, false)
                setFunc(i, 8, false)
            }
        }
        for (i in 0..7) {
            setFunc(size - 1 - i, 8, false)
            setFunc(8, size - 1 - i, false)
        }
        setFunc(8, size - 8, true)

        if (version >= 7) {
            for (i in 0 until 18) {
                val a = size - 11 + i % 3
                val b = i / 3
                setFunc(a, b, false)
                setFunc(b, a, false)
            }
        }
    }

    private fun drawCodewords(
        data: ByteArray,
        modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
    ) {
        val size = modules.size
        var bitIdx = 0
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until size) {
                for (j in 0..1) {
                    val x = right - j
                    val upward = ((right + 1) and 2) == 0
                    val y = if (upward) size - 1 - vert else vert
                    if (!isFunction[y][x] && bitIdx < data.size * 8) {
                        val dark = ((data[bitIdx ushr 3].toInt() ushr (7 - (bitIdx and 7))) and 1) != 0
                        modules[y][x] = dark
                        bitIdx++
                    }
                }
            }
            right -= 2
        }
    }

    private fun applyMask(
        mask: Int,
        modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
    ) {
        val size = modules.size
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (isFunction[y][x]) continue
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> (y / 2 + x / 3) % 2 == 0
                    5 -> (x * y) % 2 + (x * y) % 3 == 0
                    6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
                    7 -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
                    else -> false
                }
                if (invert) modules[y][x] = !modules[y][x]
            }
        }
    }

    private fun drawFormatBits(
        mask: Int,
        modules: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
    ) {
        val size = modules.size
        // ECC Level L format bits = 01
        val data = (0b01 shl 3) or mask
        var rem = data
        for (i in 0 until 10) {
            rem = (rem shl 1) xor ((rem ushr 9) * 0x537)
        }
        val bits = ((data shl 10) or rem) xor 0x5412

        fun bit(i: Int): Boolean = ((bits ushr i) and 1) != 0

        for (i in 0..5) {
            modules[i][8] = bit(i)
            isFunction[i][8] = true
        }
        modules[7][8] = bit(6)
        modules[8][8] = bit(7)
        modules[8][7] = bit(8)
        for (i in 9..14) {
            modules[8][14 - i] = bit(i)
        }

        for (i in 0..7) {
            modules[8][size - 1 - i] = bit(i)
        }
        for (i in 8..14) {
            modules[size - 15 + i][8] = bit(i)
        }
        modules[size - 8][8] = true
    }

    private fun drawVersionBits(version: Int, modules: Array<BooleanArray>) {
        val size = modules.size
        var rem = version
        for (i in 0 until 12) {
            rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25)
        }
        val bits = (version shl 12) or rem
        for (i in 0 until 18) {
            val dark = ((bits ushr i) and 1) != 0
            val a = size - 11 + i % 3
            val b = i / 3
            modules[b][a] = dark
            modules[a][b] = dark
        }
    }

    private fun computePenalty(modules: Array<BooleanArray>): Int {
        val size = modules.size
        var penalty = 0
        // Horizontal runs
        for (y in 0 until size) {
            var runColor = modules[y][0]
            var runLen = 1
            for (x in 1 until size) {
                if (modules[y][x] == runColor) {
                    runLen++
                    if (runLen == 5) penalty += 3 else if (runLen > 5) penalty += 1
                } else {
                    runColor = modules[y][x]
                    runLen = 1
                }
            }
        }
        // Vertical runs
        for (x in 0 until size) {
            var runColor = modules[0][x]
            var runLen = 1
            for (y in 1 until size) {
                if (modules[y][x] == runColor) {
                    runLen++
                    if (runLen == 5) penalty += 3 else if (runLen > 5) penalty += 1
                } else {
                    runColor = modules[y][x]
                    runLen = 1
                }
            }
        }
        // 2x2 blocks
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val c = modules[y][x]
                if (c == modules[y][x + 1] && c == modules[y + 1][x] && c == modules[y + 1][x + 1]) {
                    penalty += 3
                }
            }
        }
        return penalty
    }
}
