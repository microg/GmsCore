/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.finsky.securedatatransfer

import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class SecureDataTransferClientTest {
    private val client = SecureDataTransferClient
    private val apps = listOf("Com.Example.App" to 12, "org.sample" to 100)

    @Test
    fun requestHashMatchesPhonesky() {
        assertEquals(
            "e8964485bd67febd21a4a0e8665774afd1fedf4a8de0c253ed0752c169f9e26aedca068abed61c71f9c86df8d1a1968b65d3bbb836d90ad22f9adb4db0c5566b",
            client.computeRequestHash(0x0102030405060708L, null, apps),
        )
        assertEquals(
            "e2e8482b7fe5eaaf90e0325864278ce651e4764421d60ac16469d0bf2f4734b5a0457f32765cafdce400454d7d563df82f7cd717c25976b566d3a8cc49262820",
            client.computeRequestHash(0x0102030405060708L, ByteArray(16) { it.toByte() }, apps),
        )
        assertEquals(
            "26f24781078c51157d6316c50629fa779ba36830123b02f23c785affe2462299689bff8628af37e65b7dee6dd4ccab8c6c88fea2ecaf006ce3b506a25b615000",
            client.computeRequestHash(-1234L, null, listOf("com.feverup.fever" to 1477)),
        )
    }

    @Test
    fun requestHashIgnoresAppOrderAndTreatsEmptySpkiAsNone() {
        val hash = client.computeRequestHash(42L, null, apps)
        assertEquals(hash, client.computeRequestHash(42L, null, apps.reversed()))
        assertEquals(hash, client.computeRequestHash(42L, ByteArray(0), apps))
        assertNotEquals(hash, client.computeRequestHash(42L, byteArrayOf(0), apps))
        assertNotEquals(hash, client.computeRequestHash(43L, null, apps))
        assertTrue(Regex("[0-9a-f]{128}").matches(hash))
    }

    @Test
    fun decryptsKeyPayload() {
        val protectionKey = SecretKeySpec(ByteArray(32).also(SecureRandom()::nextBytes), "AES")
        val vmKey = ByteArray(32).also(SecureRandom()::nextBytes)
        val payload = encryptPayload(protectionKey, vmKey)
        assertEquals(12 + 32 + 16, payload.size)
        assertArrayEquals(vmKey, client.decryptKeyPayload(payload, protectionKey))

        val tampered = payload.copyOf().also { it[20] = (it[20].toInt() xor 1).toByte() }
        assertThrows(GeneralSecurityException::class.java) { client.decryptKeyPayload(tampered, protectionKey) }
        assertThrows(GeneralSecurityException::class.java) { client.decryptKeyPayload(payload.copyOf(28), protectionKey) }
        val otherKey = SecretKeySpec(ByteArray(32), "AES")
        assertThrows(GeneralSecurityException::class.java) { client.decryptKeyPayload(payload, otherKey) }
    }

    @Test
    fun framesUnaryRequest() {
        assertEquals("0000000003616263", client.encodeGrpcFrame("abc".toByteArray()).toHex())
        assertEquals("0000000000", client.encodeGrpcFrame(ByteArray(0)).toHex())
    }

    @Test
    fun parsesSuccessfulResponse() {
        val keyData = AntiTamperEncryptionKeyData.Builder()
            .status(SecureDataTransferClient.STATUS_SUCCESS)
            .encrypted_key_payload(ByteArray(60) { 7 }.toByteString())
            .unwrapped_protection_key(ByteArray(32) { 9 }.toByteString())
            .build()
        val response = GetApplicationsSecureDataResponse.Builder()
            .responses(
                listOf(
                    ApplicationSecureDataResponse.Builder()
                        .package_name("com.feverup.fever")
                        .version_code(1477)
                        .anti_tamper_key_data(keyData)
                        .build()
                )
            )
            .build()
        val body = client.encodeGrpcFrame(response.encode())
        val message = client.decodeUnaryResponse(200, body, grpcStatus = "0", grpcMessage = null)
        val parsed = GetApplicationsSecureDataResponse.ADAPTER.decode(message).responses.single()
        assertEquals("com.feverup.fever", parsed.package_name)
        assertEquals(1477, parsed.version_code)
        assertEquals(keyData, parsed.anti_tamper_key_data)
        assertEquals("unwrapped", client.protectionKeyMode(parsed.anti_tamper_key_data!!))
        assertArrayEquals(message, client.decodeUnaryResponse(200, body, grpcStatus = null, grpcMessage = null))
    }

    @Test
    fun protectionKeyFieldsAreAOneof() {
        val wrapped = AntiTamperEncryptionKeyData.Builder()
            .unwrapped_protection_key(ByteArray(1).toByteString())
            .wrapped_protection_key(ByteArray(2).toByteString())
            .build()
        assertEquals("wrapped", client.protectionKeyMode(wrapped))
        assertEquals(null, wrapped.unwrapped_protection_key)
        assertEquals("none", client.protectionKeyMode(AntiTamperEncryptionKeyData.Builder().status(2).build()))
        val encoded = AntiTamperEncryptionKeyData.Builder()
            .status(1)
            .encrypted_key_payload(byteArrayOf(0x11).toByteString())
            .unwrapped_protection_key(byteArrayOf(0x22).toByteString())
            .build()
            .encode()
        assertEquals("0801" + "120111" + "320122", encoded.toHex())
    }

    @Test
    fun requestUsesPhoneskyFieldNumbers() {
        val request = GetApplicationsSecureDataRequest.Builder()
            .requests(
                listOf(
                    ApplicationSecureDataRequest.Builder()
                        .package_name("a.b")
                        .version_code(5)
                        .anti_tamper_key_request(AntiTamperEncryptionKeyRequest())
                        .build()
                )
            )
            .wrapping_key(byteArrayOf(0x33).toByteString())
            .integrity_token("t")
            .build()
        assertEquals("0a09" + "0a03612e62" + "1005" + "2200" + "120133" + "1a0174", request.encode().toHex())
    }

    @Test
    fun refusesFailedResponses() {
        val body = client.encodeGrpcFrame(byteArrayOf(1, 2, 3))
        val denied = assertThrows(SecureDataTransferException::class.java) {
            client.decodeUnaryResponse(200, ByteArray(0), grpcStatus = "7", grpcMessage = "Caller%20not%20allowed%3A%20%E2%9C%93")
        }
        assertEquals(7, denied.grpcStatus)
        assertTrue(denied.message!!.endsWith("Caller not allowed: ✓"))
        assertThrows(SecureDataTransferException::class.java) { client.decodeUnaryResponse(400, body, null, null) }
        assertThrows(SecureDataTransferException::class.java) { client.decodeUnaryResponse(200, ByteArray(0), "0", null) }
        assertThrows(SecureDataTransferException::class.java) { client.decodeUnaryResponse(200, body.copyOf(6), "0", null) }
        val compressed = body.copyOf().also { it[0] = 1 }
        assertThrows(SecureDataTransferException::class.java) { client.decodeUnaryResponse(200, compressed, "0", null) }
    }

    @Test
    fun decodesGrpcMessage() {
        assertEquals("a b%c", client.decodeGrpcMessage("a%20b%25c"))
        assertEquals("100%zz", client.decodeGrpcMessage("100%zz"))
        assertEquals("trailing %2", client.decodeGrpcMessage("trailing %2"))
        assertEquals("", client.decodeGrpcMessage(null))
    }

    @Test
    fun gatewayHeadersCarryRawRequestHeader() {
        val play = mapOf(
            "X-PS-RH" to "gzipped",
            "Connection" to "Keep-Alive",
            "User-Agent" to "Finsky",
            "Authorization" to "Bearer token",
            "X-DFE-Device-Id" to "2a",
        )
        val headers = client.gatewayHeaders(play, byteArrayOf(0xfb.toByte(), 0xff.toByte()))
        assertFalse(headers.containsKey("X-PS-RH"))
        assertFalse(headers.containsKey("Connection"))
        assertEquals("Bearer token", headers["Authorization"])
        assertEquals("Finsky", headers["User-Agent"])
        assertEquals("2a", headers["X-DFE-Device-Id"])
        assertEquals("trailers", headers["te"])
        assertEquals("+/8", headers[SecureDataTransferClient.REQUEST_HEADER_EXTENSION])
    }

    private fun encryptPayload(key: SecretKeySpec, plaintext: ByteArray): ByteArray {
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        return iv + cipher.doFinal(plaintext)
    }
}
