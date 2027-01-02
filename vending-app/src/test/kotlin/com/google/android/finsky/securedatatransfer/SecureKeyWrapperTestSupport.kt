/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.finsky.securedatatransfer

import java.security.PrivateKey
import java.security.spec.MGF1ParameterSpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

internal class Tlv(val identifier: ByteArray, val content: ByteArray, val encoded: ByteArray) {
    val children: List<Tlv> get() = TestDer.parseAll(content)
    val tag: String get() = identifier.toHex()
}

internal object TestDer {
    fun parse(bytes: ByteArray): Tlv {
        val (tlv, end) = parseAt(bytes, 0)
        require(end == bytes.size) { "Trailing bytes after DER element" }
        return tlv
    }

    fun parseAll(bytes: ByteArray): List<Tlv> {
        val items = mutableListOf<Tlv>()
        var offset = 0
        while (offset < bytes.size) {
            val (tlv, end) = parseAt(bytes, offset)
            items += tlv
            offset = end
        }
        return items
    }

    private fun parseAt(bytes: ByteArray, start: Int): Pair<Tlv, Int> {
        var i = start
        val first = bytes[i++].toInt() and 0xff
        if (first and 0x1f == 0x1f) {
            while (bytes[i++].toInt() and 0x80 != 0) Unit
        }
        val identifier = bytes.copyOfRange(start, i)
        var length = bytes[i++].toInt() and 0xff
        if (length and 0x80 != 0) {
            val count = length and 0x7f
            require(count in 1..3) { "Unsupported DER length" }
            length = 0
            repeat(count) { length = (length shl 8) or (bytes[i++].toInt() and 0xff) }
            require(length >= 0x80) { "Non-minimal DER length" }
        }
        require(i + length <= bytes.size) { "Truncated DER element" }
        return Tlv(identifier, bytes.copyOfRange(i, i + length), bytes.copyOfRange(start, i + length)) to i + length
    }
}

internal fun unwrapSecureKeyWrapper(wrapper: ByteArray, wrappingKey: PrivateKey): ByteArray {
    val fields = TestDer.parse(wrapper).children
    require(fields.size == 6) { "SecureKeyWrapper has ${fields.size} fields" }
    val transportKey = Cipher.getInstance("RSA/ECB/OAEPPadding").run {
        init(
            Cipher.DECRYPT_MODE,
            wrappingKey,
            OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT),
        )
        doFinal(fields[1].content)
    }
    return Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.DECRYPT_MODE, SecretKeySpec(transportKey, "AES"), GCMParameterSpec(128, fields[2].content))
        updateAAD(fields[3].encoded)
        doFinal(fields[4].content + fields[5].content)
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

internal fun hex(value: String): ByteArray =
    value.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
