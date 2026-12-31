/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Bundle
import com.google.android.gms.common.internal.safeparcel.SafeParcelable
import com.google.android.gms.constellation.ConstellationFeatures
import com.google.android.gms.constellation.GetIidTokenRequest
import com.google.android.gms.constellation.GetIidTokenResponse
import com.google.android.gms.constellation.GetPnvCapabilitiesRequest
import com.google.android.gms.constellation.GetPnvCapabilitiesResponse
import com.google.android.gms.constellation.GetPnvCapabilitiesResponse.SimCapability
import com.google.android.gms.constellation.GetPnvCapabilitiesResponse.VerificationCapability
import com.google.android.gms.constellation.PhoneNumberInfo
import com.google.android.gms.constellation.VerifyPhoneNumberRequest
import com.google.android.gms.constellation.VerifyPhoneNumberRequest.IdTokenRequest
import com.google.android.gms.constellation.VerifyPhoneNumberRequest.ImsiRequest
import com.google.android.gms.constellation.VerifyPhoneNumberResponse
import com.google.android.gms.constellation.VerifyPhoneNumberResponse.PhoneNumberVerification
import com.google.android.gms.constellation.verificationMethods
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.microg.gms.constellation.core.proto.AsterismClient
import org.microg.gms.constellation.core.proto.ClientChallenge
import org.microg.gms.constellation.core.proto.Consent
import org.microg.gms.constellation.core.proto.ConsentVersion
import org.microg.gms.constellation.core.proto.OdsaOperation
import org.microg.gms.constellation.core.proto.ServerChallenge
import org.microg.gms.constellation.core.proto.ServiceEntitlementRequest
import org.microg.gms.constellation.core.proto.Ts43Challenge
import org.microg.gms.constellation.core.proto.Ts43ChallengeResponseError
import org.microg.gms.constellation.core.proto.VerificationMethod
import org.microg.gms.constellation.core.verification.Ts43SimIdentity
import org.microg.gms.constellation.core.verification.computeRegisteredSmsPayload
import org.microg.gms.constellation.core.verification.executeTs43Challenge
import org.microg.gms.constellation.core.verification.extractEntitlementAuthToken
import org.microg.gms.constellation.core.verification.ts43.EapAkaAuthenticator
import org.microg.gms.constellation.core.verification.ts43.Fips186Prf
import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.Signature
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class ConstellationProtocolAndTs43Test {

    @Test
    fun nistFips186_2Appendix5VectorAndRfc4187KeySlicing() {
        val seed = hexToBytes("bd029bbe7f51960bcf9edb2b61f06f0feb5a38b6")
        val output = Fips186Prf.generateFromSeed(seed, 40)
        assertEquals(
            "2070b3223dba372fde1c0ffc7b2e3b498b260614",
            bytesToHex(output.copyOfRange(0, 20))
        )
        assertEquals(
            "3c6c18bacb0f6c55babb13788e20d737a3275116",
            bytesToHex(output.copyOfRange(20, 40))
        )

        val identity = "0310260123456789@nai.epc.mnc260.mcc310.3gppnetwork.org"
            .toByteArray(StandardCharsets.UTF_8)
        val ik = ByteArray(16) { (it + 1).toByte() }
        val ck = ByteArray(16) { (it + 17).toByte() }
        val derived = Fips186Prf.deriveEapAkaKeys(identity, ik, ck)
        assertEquals(20, derived.masterKey.size)
        assertEquals(16, derived.kEncr.size)
        assertEquals(16, derived.kAut.size)
        assertEquals(64, derived.msk.size)
        assertEquals(64, derived.emsk.size)
    }

    @Test
    fun eapAkaIdentityChallengeAndValidServerMacRoundTrip() {
        assertEquals(
            "0404451234567890@nai.epc.mnc045.mcc404.3gppnetwork.org",
            EapAkaAuthenticator.buildPermanentIdentity("40445", "404451234567890")
        )
        assertEquals(
            "0310260123456789@nai.epc.mnc260.mcc310.3gppnetwork.org",
            EapAkaAuthenticator.buildPermanentIdentity("310260", "310260123456789")
        )

        val imsi = "404451234567890"
        val mccMnc = "40445"
        val identity = EapAkaAuthenticator.buildPermanentIdentity(mccMnc, imsi)
        val res = hexToBytes("1122334455667788")
        val ck = hexToBytes("000102030405060708090a0b0c0d0e0f")
        val ik = hexToBytes("f0e0d0c0b0a090807060504030201000")
        val rand = hexToBytes("a0a1a2a3a4a5a6a7a8a9aaabacadaeaf")
        val autn = hexToBytes("b0b1b2b3b4b5b6b7b8b9babbbcbdbebf")

        val auth = EapAkaAuthenticator { b64Challenge ->
            val decoded = b64Challenge.decodeBase64()!!.toByteArray()
            assertEquals(34, decoded.size)
            assertEquals(16, decoded[0].toInt())
            assertArrayEquals(rand, decoded.copyOfRange(1, 17))
            assertEquals(16, decoded[17].toInt())
            assertArrayEquals(autn, decoded.copyOfRange(18, 34))

            val simOut = ByteArray(1 + 1 + res.size + 1 + ck.size + 1 + ik.size)
            var idx = 0
            simOut[idx++] = EapAkaAuthenticator.SIM_TAG_SUCCESS
            simOut[idx++] = res.size.toByte()
            System.arraycopy(res, 0, simOut, idx, res.size); idx += res.size
            simOut[idx++] = ck.size.toByte()
            System.arraycopy(ck, 0, simOut, idx, ck.size); idx += ck.size
            simOut[idx++] = ik.size.toByte()
            System.arraycopy(ik, 0, simOut, idx, ik.size)
            simOut.toByteString().base64()
        }

        // Round 1: EAP-Request/AKA-Identity (Subtype 5) with AT_PERMANENT_ID_REQ (10)
        val idReq = ByteBuffer.allocate(12).apply {
            put(EapAkaAuthenticator.EAP_CODE_REQUEST.toByte())
            put(7.toByte())
            putShort(12)
            put(EapAkaAuthenticator.EAP_TYPE_AKA.toByte())
            put(EapAkaAuthenticator.EAP_AKA_SUBTYPE_IDENTITY.toByte())
            putShort(0)
            put(10.toByte())
            put(1.toByte())
            putShort(0)
        }.array()
        val idRespB64 = auth.processEapRequest(
            idReq.toByteString().base64(),
            imsi,
            mccMnc
        )
        assertNotNull(idRespB64)
        val idResp = idRespB64!!.decodeBase64()!!.toByteArray()
        assertEquals(EapAkaAuthenticator.EAP_CODE_RESPONSE, idResp[0].toInt() and 0xFF)
        assertEquals(7, idResp[1].toInt())
        assertEquals(EapAkaAuthenticator.EAP_AKA_SUBTYPE_IDENTITY, idResp[5].toInt() and 0xFF)
        assertEquals(EapAkaAuthenticator.AT_IDENTITY, idResp[8].toInt() and 0xFF)
        val actualIdByteLen = ((idResp[10].toInt() and 0xFF) shl 8) or (idResp[11].toInt() and 0xFF)
        assertEquals(identity.length, actualIdByteLen)
        assertEquals(identity, String(idResp, 12, actualIdByteLen, StandardCharsets.UTF_8))

        // Round 2: EAP-Request/AKA-Challenge (Subtype 1) signed with derived K_aut
        val derived = Fips186Prf.deriveEapAkaKeys(identity.toByteArray(StandardCharsets.UTF_8), ik, ck)
        val challengeReq = buildSignedAkaChallengeRequest(8.toByte(), rand, autn, derived.kAut)
        val challengeRespB64 = auth.processEapRequest(
            challengeReq.toByteString().base64(),
            imsi,
            mccMnc
        )
        assertNotNull(challengeRespB64)
        val challengeResp = challengeRespB64!!.decodeBase64()!!.toByteArray()
        assertEquals(EapAkaAuthenticator.EAP_CODE_RESPONSE, challengeResp[0].toInt() and 0xFF)
        assertEquals(8, challengeResp[1].toInt())
        assertEquals(EapAkaAuthenticator.EAP_AKA_SUBTYPE_CHALLENGE, challengeResp[5].toInt() and 0xFF)
        assertEquals(EapAkaAuthenticator.AT_RES, challengeResp[8].toInt() and 0xFF)
        val resBitLen = ((challengeResp[10].toInt() and 0xFF) shl 8) or (challengeResp[11].toInt() and 0xFF)
        assertEquals(64, resBitLen)
        assertArrayEquals(res, challengeResp.copyOfRange(12, 20))

        // Verify client AT_MAC
        assertEquals(EapAkaAuthenticator.AT_MAC, challengeResp[20].toInt() and 0xFF)
        val clientMac = challengeResp.copyOfRange(24, 40)
        val zeroedResp = challengeResp.copyOf().apply { fill(0, 24, 40) }
        val expectedClientMac = EapAkaAuthenticator.computeHmacSha1Truncated16(derived.kAut, zeroedResp)
        assertArrayEquals(expectedClientMac, clientMac)
    }

    @Test
    fun eapAkaRejectsForgedServerMacWithClientError() {
        val imsi = "404451234567890"
        val mccMnc = "40445"
        val res = hexToBytes("1122334455667788")
        val ck = ByteArray(16) { 0x33 }
        val ik = ByteArray(16) { 0x44 }
        val rand = ByteArray(16) { 0x55 }
        val autn = ByteArray(16) { 0x66 }

        val auth = EapAkaAuthenticator {
            val simOut = byteArrayOf(EapAkaAuthenticator.SIM_TAG_SUCCESS, 8) + res +
                byteArrayOf(16) + ck + byteArrayOf(16) + ik
            simOut.toByteString().base64()
        }

        val wrongKey = ByteArray(16) { 0x77 }
        val forgedReq = buildSignedAkaChallengeRequest(9.toByte(), rand, autn, wrongKey)
        val respB64 = auth.processEapRequest(
            forgedReq.toByteString().base64(),
            imsi,
            mccMnc
        )
        assertNotNull(respB64)
        val resp = respB64!!.decodeBase64()!!.toByteArray()
        assertEquals(12, resp.size)
        assertEquals(EapAkaAuthenticator.EAP_AKA_SUBTYPE_CLIENT_ERROR, resp[5].toInt() and 0xFF)
        assertEquals(EapAkaAuthenticator.AT_CLIENT_ERROR_CODE, resp[8].toInt() and 0xFF)
    }

    @Test
    fun eapAkaHandlesUsimSynchronizationFailure() {
        val auts = ByteArray(14) { (0xA0 + it).toByte() }
        val rand = ByteArray(16) { 0x11 }
        val autn = ByteArray(16) { 0x22 }
        val dummyMacKey = ByteArray(16) { 0x33 }

        val auth = EapAkaAuthenticator {
            val simOut = byteArrayOf(EapAkaAuthenticator.SIM_TAG_SYNC_FAILURE, 14) + auts
            simOut.toByteString().base64()
        }

        val req = buildSignedAkaChallengeRequest(3.toByte(), rand, autn, dummyMacKey)
        val respB64 = auth.processEapRequest(
            req.toByteString().base64(),
            "310260999999999",
            "310260"
        )
        assertNotNull(respB64)
        val resp = respB64!!.decodeBase64()!!.toByteArray()
        assertEquals(24, resp.size)
        assertEquals(EapAkaAuthenticator.EAP_AKA_SUBTYPE_SYNC_FAILURE, resp[5].toInt() and 0xFF)
        assertEquals(EapAkaAuthenticator.AT_AUTS, resp[8].toInt() and 0xFF)
        assertEquals(4, resp[9].toInt() and 0xFF)
        assertArrayEquals(auts, resp.copyOfRange(10, 24))
    }

    @Test
    fun ts43ThreeRoundEapAkaAndOdsaFlowWithRedactedHistory() {
        val imsi = "404459876543210"
        val mccMnc = "40445"
        val res = hexToBytes("abcdef0123456789")
        val ck = hexToBytes("101112131415161718191a1b1c1d1e1f")
        val ik = hexToBytes("202122232425262728292a2b2c2d2e2f")
        val rand = hexToBytes("303132333435363738393a3b3c3d3e3f")
        val autn = hexToBytes("404142434445464748494a4b4c4d4e4f")
        val identity = EapAkaAuthenticator.buildPermanentIdentity(mccMnc, imsi)
        val derived = Fips186Prf.deriveEapAkaKeys(identity.toByteArray(StandardCharsets.UTF_8), ik, ck)

        val idReqB64 = ByteBuffer.allocate(12).apply {
            put(1); put(1); putShort(12); put(23); put(5); putShort(0); put(10); put(1); putShort(0)
        }.array().toByteString().base64()
        val challengeReqB64 = buildSignedAkaChallengeRequest(2.toByte(), rand, autn, derived.kAut)
            .toByteString()
            .base64()

        val auth = EapAkaAuthenticator {
            val simOut = byteArrayOf(EapAkaAuthenticator.SIM_TAG_SUCCESS, 8) + res +
                byteArrayOf(16) + ck + byteArrayOf(16) + ik
            simOut.toByteString().base64()
        }

        val server = QueueHttpServer()
        server.enqueue(200, JSONObject().put("eap-relay-packet", idReqB64).toString())
        server.enqueue(200, JSONObject().put("eap-relay-packet", challengeReqB64).toString())
        server.enqueue(
            200,
            """<wap-provisioningdoc><characteristic type="TOKEN"><parm name="token" value="super-secret-ts43-token"/></characteristic></wap-provisioningdoc>"""
        )
        server.enqueue(200, """{"msisdn":"+919876543210"}""")
        server.start()

        try {
            val challenge = Ts43Challenge(
                entitlement_url = server.url("/ts43"),
                app_id = "ap2004",
                service_entitlement_request = ServiceEntitlementRequest(
                    entitlement_version = "12.0",
                    terminal_vendor = "Goog",
                    terminal_model = "Pixel",
                    terminal_software_version = "15",
                    app_name = "com.google.android.apps.messaging",
                    configuration_version = 0
                ),
                client_challenge = ClientChallenge(
                    operation = OdsaOperation(operation = "GetPhoneNumber", operation_type = 1)
                )
            )
            val simIdentity = Ts43SimIdentity(
                imsi = imsi,
                mccMnc = mccMnc,
                iccid = "8991000000000000001",
                terminalId = "351234567890123",
                packageVersion = "25.24.32"
            )

            val result = executeTs43Challenge(challenge, simIdentity, auth)
            val ts43Resp = result.ts43_challenge_response
            assertNotNull(ts43Resp)
            assertNull(ts43Resp!!.status)
            assertEquals("""{"msisdn":"+919876543210"}""", ts43Resp.client_challenge_response?.get_phone_number_response)

            // Verify sensitive values are never leaked into http_history
            val joinedHistory = ts43Resp.http_history.joinToString("\n")
            assertFalse(joinedHistory.contains(imsi))
            assertFalse(joinedHistory.contains("351234567890123"))
            assertFalse(joinedHistory.contains("super-secret-ts43-token"))
            assertTrue(joinedHistory.contains("REDACTED"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun ts43DoesNotLeakAuthTokenWhenOdsaFails() {
        val server = QueueHttpServer()
        server.enqueue(200, """{"Token":{"token":"intermediate-eap-auth-token"}}""")
        server.enqueue(502, "Bad Gateway")
        server.start()

        try {
            val challenge = Ts43Challenge(
                entitlement_url = server.url("/entitlement"),
                service_entitlement_request = ServiceEntitlementRequest(entitlement_version = "2.0"),
                server_challenge = ServerChallenge(
                    operation = OdsaOperation(operation = "AcquireTemporaryToken", operation_type = 2)
                )
            )
            val simIdentity = Ts43SimIdentity(imsi = "310260111222333", mccMnc = "310260")
            val auth = EapAkaAuthenticator { null }

            val result = executeTs43Challenge(challenge, simIdentity, auth)
            val ts43Resp = result.ts43_challenge_response
            assertNotNull(ts43Resp)
            assertNull(ts43Resp!!.server_challenge_response)
            assertNull(ts43Resp.client_challenge_response)
            assertEquals(
                Ts43ChallengeResponseError.Code.TS43_ERROR_CODE_HTTP_ERROR_STATUS,
                ts43Resp.status?.error?.error_code
            )
            assertEquals(502, ts43Resp.status?.error?.http_status)
            assertEquals(
                Ts43ChallengeResponseError.RequestType.TS43_REQUEST_TYPE_ACQUIRE_TEMPORARY_TOKEN_API,
                ts43Resp.status?.error?.request_type
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun xxePayloadIsBlockedInXmlTokenParserAndRegisteredSmsHashDeterministic() {
        val xxeXml = """
            <?xml version="1.0"?>
            <!DOCTYPE foo [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
            <wap-provisioningdoc><parm name="token" value="&xxe;"/></wap-provisioningdoc>
        """.trimIndent()
        assertNull(extractEntitlementAuthToken(xxeXml))

        val validXml = """<wap-provisioningdoc><parm name="token" value="valid-xml-tok"/></wap-provisioningdoc>"""
        assertEquals("valid-xml-tok", extractEntitlementAuthToken(validXml))

        val h1 = computeRegisteredSmsPayload(1735603200000L, "+15551234567", "GOOGLE", "Your code is 123456")
        val h2 = computeRegisteredSmsPayload(1735603200000L, "+15551234567", "GOOGLE", "Your code is 123456")
        assertEquals(64, h1.size)
        assertArrayEquals(h1, h2)
    }

    @Test
    fun safeParcelableWireTagsEcdsaAndStateStorePersistence() {
        val context: Context = InMemoryPrefsContext()
        assertEquals(8, ConstellationFeatures.ALL_FEATURES.size)

        // Verify SafeParcelable @Field wire tags and generated Creators across all Constellation parcels
        assertFieldTags(VerifyPhoneNumberRequest::class.java, setOf(1, 2, 3, 4, 5, 6, 7, 8))
        assertFieldTags(IdTokenRequest::class.java, setOf(1, 2))
        assertFieldTags(ImsiRequest::class.java, setOf(1, 2))
        assertFieldTags(VerifyPhoneNumberResponse::class.java, setOf(1, 2))
        assertFieldTags(PhoneNumberVerification::class.java, setOf(1, 2, 3, 4, 5, 6, 7, 8))
        assertFieldTags(GetIidTokenRequest::class.java, setOf(1))
        assertFieldTags(GetIidTokenResponse::class.java, setOf(1, 2, 3, 4))
        assertFieldTags(GetPnvCapabilitiesRequest::class.java, setOf(1, 2, 3))
        assertFieldTags(GetPnvCapabilitiesResponse::class.java, setOf(1))
        assertFieldTags(SimCapability::class.java, setOf(1, 2, 3, 4, 5))
        assertFieldTags(VerificationCapability::class.java, setOf(1, 2))
        assertFieldTags(PhoneNumberInfo::class.java, setOf(1, 2, 3, 4))

        assertNotNull(VerifyPhoneNumberRequest.CREATOR)
        assertNotNull(VerifyPhoneNumberResponse.CREATOR)
        assertNotNull(GetIidTokenRequest.CREATOR)
        assertNotNull(GetIidTokenResponse.CREATOR)
        assertNotNull(GetPnvCapabilitiesRequest.CREATOR)
        assertNotNull(GetPnvCapabilitiesResponse.CREATOR)
        assertNotNull(PhoneNumberInfo.CREATOR)

        val req = VerifyPhoneNumberRequest(
            "rcs_provisioning",
            120L,
            IdTokenRequest("cert_sha1", "nonce_123"),
            Bundle(),
            listOf(ImsiRequest("310260123456789", "+15551234567")),
            true,
            2,
            listOf(1, 2, 9)
        )
        assertEquals("rcs_provisioning", req.policyId)
        assertEquals(120L, req.timeout)
        assertEquals("cert_sha1", req.idTokenRequest?.idToken)
        assertEquals("nonce_123", req.idTokenRequest?.subscriberHash)
        assertEquals("+15551234567", req.targetedSims[0].phoneNumberHint)
        assertTrue(req.includeUnverified)
        assertEquals(2, req.apiVersion)
        assertEquals(
            listOf(
                VerificationMethod.MO_SMS,
                VerificationMethod.MT_SMS,
                VerificationMethod.TS43
            ),
            req.verificationMethods
        )

        val resp = VerifyPhoneNumberResponse(
            arrayOf(
                PhoneNumberVerification(
                    "+15551234567",
                    1700000000000L,
                    9,
                    0,
                    "jwt_token_xyz",
                    Bundle(),
                    1,
                    0L
                )
            ),
            Bundle()
        )
        assertEquals(1, resp.verifications.size)
        assertEquals("+15551234567", resp.verifications[0].phoneNumber)
        assertEquals("jwt_token_xyz", resp.verifications[0].verificationToken)
        assertEquals(9, resp.verifications[0].verificationMethod)
        assertEquals(1, resp.verifications[0].verificationStatus)

        val iidReq = GetIidTokenRequest(496232013492L)
        assertEquals(496232013492L, iidReq.projectNumber)

        val authManager = AuthManager.get(context)
        val (sig, ts) = authManager.signIidTokenCompat("iid_test_token", 1735600000123L)
        assertTrue(sig.isNotEmpty())
        val verifier = Signature.getInstance("SHA256withECDSA").apply {
            initVerify(authManager.getOrCreateKeyPair().public)
            update("iid_test_token:1735600000:123000000".toByteArray(StandardCharsets.UTF_8))
        }
        assertTrue(verifier.verify(sig))

        val iidResp = GetIidTokenResponse("iid_test_token", "fid_123", sig, ts)
        assertEquals("iid_test_token", iidResp.iidToken)
        assertArrayEquals(sig, iidResp.signature)

        val capReq = GetPnvCapabilitiesRequest("rcs", listOf(9), listOf(0))
        assertEquals("rcs", capReq.policyId)
        val capResp = GetPnvCapabilitiesResponse(
            listOf(SimCapability(0, "digest", 1234, "Carrier", listOf(VerificationCapability(9, 1))))
        )
        assertEquals(1, capResp.simCapabilities.size)
        assertEquals(9, capResp.simCapabilities[0].verificationCapabilities[0].verificationMethod)

        val pni = PhoneNumberInfo(1, "+15550001111", 12345L, null)
        assertEquals("+15550001111", pni.phoneNumber)

        // StateStore persistence & TTL expiration
        ConstellationStateStore.storeDroidGuardTokenRaw(context, "dg_valid", System.currentTimeMillis() + 60_000L)
        assertEquals("dg_valid", ConstellationStateStore.loadDroidGuardToken(context))
        ConstellationStateStore.clearDroidGuardToken(context)
        assertNull(ConstellationStateStore.loadDroidGuardToken(context))

        ConstellationStateStore.storeCachedAsterismConsent(
            context,
            AsterismClient.RCS,
            Consent.CONSENTED,
            ConsentVersion.RCS_CONSENT
        )
        val cached = ConstellationStateStore.loadCachedAsterismConsent(context, AsterismClient.RCS)
        assertNotNull(cached)
        assertEquals(Consent.CONSENTED, cached?.consent)
        assertEquals(ConsentVersion.RCS_CONSENT, cached?.consentVersion)
    }

    private fun assertFieldTags(clazz: Class<*>, expectedTags: Set<Int>) {
        val actualTags = clazz.declaredFields
            .mapNotNull { it.getAnnotation(SafeParcelable.Field::class.java)?.value }
            .toSet()
        assertEquals("Mismatched @Field tags on ${clazz.simpleName}", expectedTags, actualTags)
    }

    private fun buildSignedAkaChallengeRequest(
        identifier: Byte,
        rand: ByteArray,
        autn: ByteArray,
        kAut: ByteArray
    ): ByteArray {
        val totalLen = 8 + 20 + 20 + 20
        val buf = ByteBuffer.allocate(totalLen)
        buf.put(EapAkaAuthenticator.EAP_CODE_REQUEST.toByte())
        buf.put(identifier)
        buf.putShort(totalLen.toShort())
        buf.put(EapAkaAuthenticator.EAP_TYPE_AKA.toByte())
        buf.put(EapAkaAuthenticator.EAP_AKA_SUBTYPE_CHALLENGE.toByte())
        buf.putShort(0)

        buf.put(EapAkaAuthenticator.AT_RAND.toByte())
        buf.put(5.toByte())
        buf.putShort(0)
        buf.put(rand)

        buf.put(EapAkaAuthenticator.AT_AUTN.toByte())
        buf.put(5.toByte())
        buf.putShort(0)
        buf.put(autn)

        buf.put(EapAkaAuthenticator.AT_MAC.toByte())
        buf.put(5.toByte())
        buf.putShort(0)
        val macPos = buf.position()
        buf.put(ByteArray(16))

        val packet = buf.array()
        val mac = EapAkaAuthenticator.computeHmacSha1Truncated16(kAut, packet)!!
        System.arraycopy(mac, 0, packet, macPos, 16)
        return packet
    }

    private fun hexToBytes(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    private fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}

private class QueueHttpServer {
    private data class QueuedResponse(val code: Int, val body: ByteArray)

    private val responses = ArrayDeque<QueuedResponse>()
    private val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val running = AtomicBoolean(true)
    private var acceptThread: Thread? = null

    fun enqueue(code: Int, body: String) {
        synchronized(responses) {
            responses.addLast(QueuedResponse(code, body.toByteArray(StandardCharsets.UTF_8)))
        }
    }

    fun start() {
        acceptThread = Thread {
            while (running.get() && !serverSocket.isClosed) {
                val client = try {
                    serverSocket.accept()
                } catch (_: Exception) {
                    break
                }
                client.use { socket ->
                    socket.soTimeout = 5_000
                    val input = BufferedInputStream(socket.getInputStream())
                    var contentLength = 0
                    while (true) {
                        val line = readAsciiLine(input) ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Content-Length:", ignoreCase = true)) {
                            contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                        }
                    }
                    var remaining = contentLength
                    val drainBuf = ByteArray(1024)
                    while (remaining > 0) {
                        val n = input.read(drainBuf, 0, minOf(drainBuf.size, remaining))
                        if (n <= 0) break
                        remaining -= n
                    }

                    val next = synchronized(responses) {
                        responses.pollFirst()
                            ?: QueuedResponse(500, "No queued response".toByteArray(StandardCharsets.UTF_8))
                    }
                    val reason = if (next.code in 200..299) "OK" else "Error"
                    val header = buildString {
                        append("HTTP/1.1 ${next.code} $reason\r\n")
                        append("Content-Type: application/json\r\n")
                        append("Content-Length: ${next.body.size}\r\n")
                        append("Connection: close\r\n\r\n")
                    }.toByteArray(StandardCharsets.US_ASCII)

                    val out = socket.getOutputStream()
                    out.write(header)
                    out.write(next.body)
                    out.flush()
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        var sawByte = false
        while (true) {
            val b = input.read()
            if (b == -1) return if (sawByte) sb.toString() else null
            sawByte = true
            if (b == '\n'.code) {
                if (sb.isNotEmpty() && sb[sb.length - 1] == '\r') {
                    sb.setLength(sb.length - 1)
                }
                return sb.toString()
            }
            sb.append(b.toChar())
        }
    }

    fun url(path: String): String = "http://127.0.0.1:${serverSocket.localPort}$path"

    fun shutdown() {
        running.set(false)
        runCatching { serverSocket.close() }
        acceptThread?.join(1_000)
    }
}

private class InMemoryPrefsContext : ContextWrapper(null) {
    private val stores = ConcurrentHashMap<String, InMemorySharedPreferences>()

    override fun getApplicationContext(): Context = this

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        stores.getOrPut(name) { InMemorySharedPreferences() }
}

private class InMemorySharedPreferences : SharedPreferences {
    private val data = ConcurrentHashMap<String, Any>()

    override fun getAll(): MutableMap<String, *> = HashMap(data)
    override fun getString(key: String, defValue: String?): String? = data[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        (data[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String, defValue: Int): Int = data[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long): Long = data[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = data[key] as? Float ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
    override fun contains(key: String): Boolean = data.containsKey(key)
    override fun edit(): SharedPreferences.Editor = EditorImpl()
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

    private inner class EditorImpl : SharedPreferences.Editor {
        private val staged = LinkedHashMap<String, Any?>()
        private var clearAll = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply { staged[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor =
            apply { staged[key] = values?.toSet() }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { staged[key] = value }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { staged[key] = value }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { staged[key] = value }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { staged[key] = value }
        override fun remove(key: String): SharedPreferences.Editor = apply { staged[key] = null }
        override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
        override fun commit(): Boolean {
            if (clearAll) data.clear()
            for ((k, v) in staged) {
                if (v == null) data.remove(k) else data[k] = v
            }
            return true
        }
        override fun apply() {
            commit()
        }
    }
}
