/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.finsky.securedatatransfer

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

/**
 * Wraps an AES-GCM decryption key for the caller's AndroidKeyStore `PURPOSE_WRAP_KEY` RSA key in KeyMint
 * `SecureKeyWrapper` ASN.1 DER format (`IKeyMintDevice.aidl#importWrappedKey`).
 */
internal object SecureKeyWrapperEncoder {
    private const val WRAPPER_FORMAT_VERSION = 0
    private const val KEY_FORMAT_RAW = 3

    private const val TAG_PURPOSE = 1
    private const val TAG_ALGORITHM = 2
    private const val TAG_KEY_SIZE = 3
    private const val TAG_BLOCK_MODE = 4
    private const val TAG_PADDING = 6
    private const val TAG_MIN_MAC_LENGTH = 8
    private const val TAG_NO_AUTH_REQUIRED = 503
    private const val PURPOSE_DECRYPT = 1
    private const val ALGORITHM_AES = 32
    private const val BLOCK_MODE_GCM = 32
    private const val PADDING_NONE = 1
    private const val GCM_TAG_BITS = 128

    private const val TRANSPORT_KEY_BYTES = 32
    private const val IV_BYTES = 12
    private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8

    fun wrap(aesKey: ByteArray, wrappingSpki: ByteArray, random: SecureRandom = SecureRandom()): ByteArray {
        require(aesKey.size == 16 || aesKey.size == 24 || aesKey.size == 32) { "Invalid AES key size: ${aesKey.size} bytes" }
        val wrappingKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(wrappingSpki))
        val transportKey = ByteArray(TRANSPORT_KEY_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val keyDescription = keyDescription(aesKey.size * 8)

        val encryptedTransportKey = Cipher.getInstance("RSA/ECB/OAEPPadding").run {
            init(
                Cipher.ENCRYPT_MODE,
                wrappingKey,
                OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT),
            )
            doFinal(transportKey)
        }
        val sealed = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(transportKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            updateAAD(keyDescription)
            doFinal(aesKey)
        }
        val encryptedKey = sealed.copyOfRange(0, sealed.size - GCM_TAG_BYTES)
        val tag = sealed.copyOfRange(sealed.size - GCM_TAG_BYTES, sealed.size)

        return Der.sequence(
            Der.integer(WRAPPER_FORMAT_VERSION),
            Der.octetString(encryptedTransportKey),
            Der.octetString(iv),
            keyDescription,
            Der.octetString(encryptedKey),
            Der.octetString(tag),
        )
    }

    internal fun keyDescription(keySizeBits: Int): ByteArray = Der.sequence(
        Der.integer(KEY_FORMAT_RAW),
        Der.sequence(
            Der.explicit(TAG_PURPOSE, Der.set(Der.integer(PURPOSE_DECRYPT))),
            Der.explicit(TAG_ALGORITHM, Der.integer(ALGORITHM_AES)),
            Der.explicit(TAG_KEY_SIZE, Der.integer(keySizeBits)),
            Der.explicit(TAG_BLOCK_MODE, Der.set(Der.integer(BLOCK_MODE_GCM))),
            Der.explicit(TAG_PADDING, Der.set(Der.integer(PADDING_NONE))),
            Der.explicit(TAG_MIN_MAC_LENGTH, Der.integer(GCM_TAG_BITS)),
            Der.explicit(TAG_NO_AUTH_REQUIRED, Der.NULL),
        ),
    )

    private object Der {
        val NULL = byteArrayOf(0x05, 0x00)

        fun integer(value: Int): ByteArray = tlv(0x02, BigInteger.valueOf(value.toLong()).toByteArray())
        fun octetString(value: ByteArray): ByteArray = tlv(0x04, value)
        fun sequence(vararg items: ByteArray): ByteArray = tlv(0x30, concat(items))
        fun set(vararg items: ByteArray): ByteArray = tlv(0x31, concat(items))

        fun explicit(number: Int, content: ByteArray): ByteArray {
            val identifier = ByteArrayOutputStream()
            if (number < 0x1f) {
                identifier.write(0xa0 or number)
            } else {
                identifier.write(0xbf)
                var shift = (31 - Integer.numberOfLeadingZeros(number)) / 7 * 7
                while (shift > 0) {
                    identifier.write(0x80 or ((number ushr shift) and 0x7f))
                    shift -= 7
                }
                identifier.write(number and 0x7f)
            }
            return identifier.toByteArray() + length(content.size) + content
        }

        private fun tlv(tag: Int, content: ByteArray): ByteArray = byteArrayOf(tag.toByte()) + length(content.size) + content

        private fun length(size: Int): ByteArray {
            if (size < 0x80) return byteArrayOf(size.toByte())
            val bytes = BigInteger.valueOf(size.toLong()).toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
            return byteArrayOf((0x80 or bytes.size).toByte()) + bytes
        }

        private fun concat(items: Array<out ByteArray>): ByteArray =
            ByteArrayOutputStream().apply { items.forEach { write(it) } }.toByteArray()
    }
}
