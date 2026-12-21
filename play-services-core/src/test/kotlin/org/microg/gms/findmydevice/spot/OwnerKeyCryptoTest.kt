/**
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.findmydevice.spot

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class OwnerKeyCryptoTest {
    private val key = ByteArray(32) { it.toByte() }
    private val iv = ByteArray(12) { (0x40 + it).toByte() }
    private val plain = ByteArray(32) { (0x80 + it).toByte() }

    private fun encrypt(plain: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return iv + cipher.doFinal(plain)
    }

    @Test
    fun decryptsIvPrefixedAesGcm() {
        assertArrayEquals(plain, OwnerKeyCrypto.decrypt(encrypt(plain, key, iv), key))
    }

    @Test
    fun acceptsAllAesKeySizes() {
        for (size in intArrayOf(16, 24, 32)) {
            val k = ByteArray(size) { (it + 1).toByte() }
            assertNotNull(OwnerKeyCrypto.decrypt(encrypt(plain, k, iv), k))
        }
    }

    @Test
    fun rejectsTamperedCiphertext() {
        val data = encrypt(plain, key, iv)
        data[20] = (data[20].toInt() xor 1).toByte()
        assertNull(OwnerKeyCrypto.decrypt(data, key))
    }

    @Test
    fun rejectsTamperedTag() {
        val data = encrypt(plain, key, iv)
        data[data.size - 1] = (data[data.size - 1].toInt() xor 1).toByte()
        assertNull(OwnerKeyCrypto.decrypt(data, key))
    }

    @Test
    fun rejectsWrongKey() {
        val other = key.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertNull(OwnerKeyCrypto.decrypt(encrypt(plain, key, iv), other))
    }

    @Test
    fun rejectsInvalidKeyLength() {
        assertNull(OwnerKeyCrypto.decrypt(encrypt(plain, key, iv), ByteArray(15)))
        assertNull(OwnerKeyCrypto.decrypt(encrypt(plain, key, iv), ByteArray(0)))
    }

    @Test
    fun rejectsTooShortInput() {
        // IV (12) + tag (16) is the minimum, an empty ciphertext is not a valid owner key.
        assertNull(OwnerKeyCrypto.decrypt(ByteArray(0), key))
        assertNull(OwnerKeyCrypto.decrypt(ByteArray(12), key))
        assertNull(OwnerKeyCrypto.decrypt(ByteArray(28), key))
    }
}
