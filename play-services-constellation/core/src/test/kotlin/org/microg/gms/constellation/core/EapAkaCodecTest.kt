/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EapAkaCodecTest {

    @Test
    fun parseChallengeAndVerifyAtMacRoundTrip() {
        val identity = EapAkaCodec.buildPermanentIdentity("310260123456789", "310260", null)
        assertEquals("0310260123456789@wlan.mnc260.mcc310.3gppnetwork.org", identity)

        val rand = ByteArray(16) { (0x10 + it).toByte() }
        val autn = ByteArray(16) { (0x20 + it).toByte() }
        val ik = ByteArray(16) { (0x30 + it).toByte() }
        val ck = ByteArray(16) { (0x40 + it).toByte() }
        val keys = EapAkaCodec.deriveKeys(identity, ik, ck)

        // Build valid EAP-Request/AKA-Challenge (8B header + 20B AT_RAND + 20B AT_AUTN + 20B AT_MAC = 68B)
        val packet = ByteArray(68)
        packet[0] = EapAkaCodec.CODE_REQUEST.toByte()
        packet[1] = 0x07
        packet[2] = 0x00
        packet[3] = 68
        packet[4] = EapAkaCodec.TYPE_AKA.toByte()
        packet[5] = EapAkaCodec.SUBTYPE_CHALLENGE.toByte()

        // AT_RAND at 8
        packet[8] = EapAkaCodec.AT_RAND.toByte()
        packet[9] = 5
        System.arraycopy(rand, 0, packet, 12, 16)

        // AT_AUTN at 28
        packet[28] = EapAkaCodec.AT_AUTN.toByte()
        packet[29] = 5
        System.arraycopy(autn, 0, packet, 32, 16)

        // AT_MAC at 48 (zeroed before computing HMAC)
        packet[48] = EapAkaCodec.AT_MAC.toByte()
        packet[49] = 5
        val computedMac = EapAkaCodec.computeAtMac(keys.kAut, packet)
        System.arraycopy(computedMac, 0, packet, 52, 16)

        val parsed = EapAkaCodec.parseChallengeRequest(packet)
        assertNotNull(parsed)
        assertEquals(7, parsed!!.identifier)
        assertArrayEquals(rand, parsed.rand)
        assertArrayEquals(autn, parsed.autn)
        assertTrue(EapAkaCodec.verifyRequestMac(parsed, keys.kAut))

        // Flip 1 bit in AT_RAND -> AT_MAC verification must fail
        val tampered = packet.copyOf()
        tampered[12] = (tampered[12].toInt() xor 0x01).toByte()
        val parsedTampered = EapAkaCodec.parseChallengeRequest(tampered)!!
        assertFalse(EapAkaCodec.verifyRequestMac(parsedTampered, keys.kAut))

        // Flip 1 bit in AT_MAC -> AT_MAC verification must fail
        val tamperedMac = packet.copyOf()
        tamperedMac[52] = (tamperedMac[52].toInt() xor 0x80).toByte()
        val parsedTamperedMac = EapAkaCodec.parseChallengeRequest(tamperedMac)!!
        assertFalse(EapAkaCodec.verifyRequestMac(parsedTamperedMac, keys.kAut))
    }

    @Test
    fun uiccChallengeAndResponseParsing() {
        val rand = ByteArray(16) { 0x11 }
        val autn = ByteArray(16) { 0x22 }
        val uiccChallenge = EapAkaCodec.buildUiccChallenge(rand, autn)
        assertEquals(34, uiccChallenge.size)
        assertEquals(16, uiccChallenge[0].toInt())
        assertEquals(16, uiccChallenge[17].toInt())

        val res = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val ck = ByteArray(16) { 0xAA.toByte() }
        val ik = ByteArray(16) { 0xBB.toByte() }
        val successBytes = byteArrayOf(0xDB.toByte(), res.size.toByte()) + res +
            byteArrayOf(ck.size.toByte()) + ck +
            byteArrayOf(ik.size.toByte()) + ik
        val success = EapAkaCodec.parseUiccResponse(successBytes)
        assertTrue(success is EapAkaCodec.UiccAuthResult.Success)
        success as EapAkaCodec.UiccAuthResult.Success
        assertArrayEquals(res, success.res)
        assertArrayEquals(ck, success.ck)
        assertArrayEquals(ik, success.ik)

        val auts = ByteArray(14) { (0x50 + it).toByte() }
        val syncBytes = byteArrayOf(0xDC.toByte(), 14) + auts
        val sync = EapAkaCodec.parseUiccResponse(syncBytes)
        assertTrue(sync is EapAkaCodec.UiccAuthResult.SyncFailure)
        assertArrayEquals(auts, (sync as EapAkaCodec.UiccAuthResult.SyncFailure).auts)

        assertTrue(EapAkaCodec.parseUiccResponse(byteArrayOf(0xDB.toByte(), 8, 1, 2)) is EapAkaCodec.UiccAuthResult.Error)
        assertTrue(EapAkaCodec.parseUiccResponse(byteArrayOf(0xFF.toByte())) is EapAkaCodec.UiccAuthResult.Error)
    }

    @Test
    fun buildChallengeAndSyncFailureResponses() {
        val res = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val kAut = ByteArray(16) { 0x7F }
        val resp = EapAkaCodec.buildChallengeResponse(identifier = 42, res = res, kAut = kAut)
        // Header(8) + AT_RES(12) + AT_MAC(20) = 40
        assertEquals(40, resp.size)
        assertEquals(EapAkaCodec.CODE_RESPONSE, resp[0].toInt() and 0xFF)
        assertEquals(42, resp[1].toInt() and 0xFF)
        assertEquals(40, ((resp[2].toInt() and 0xFF) shl 8) or (resp[3].toInt() and 0xFF))
        assertEquals(EapAkaCodec.TYPE_AKA, resp[4].toInt() and 0xFF)
        assertEquals(EapAkaCodec.SUBTYPE_CHALLENGE, resp[5].toInt() and 0xFF)
        assertEquals(EapAkaCodec.AT_RES, resp[8].toInt() and 0xFF)
        assertEquals(3, resp[9].toInt() and 0xFF)
        assertEquals(64, ((resp[10].toInt() and 0xFF) shl 8) or (resp[11].toInt() and 0xFF))
        assertEquals(EapAkaCodec.AT_MAC, resp[20].toInt() and 0xFF)
        assertEquals(5, resp[21].toInt() and 0xFF)

        // Independently verify AT_MAC on outbound response
        val zeroed = resp.copyOf()
        for (i in 24 until 40) zeroed[i] = 0
        val expectedMac = EapAkaCodec.computeAtMac(kAut, zeroed)
        assertArrayEquals(expectedMac, resp.copyOfRange(24, 40))

        // Sync failure response (no AT_MAC, AT_AUTS immediately starts at offset 10)
        val auts = ByteArray(14) { it.toByte() }
        val syncResp = EapAkaCodec.buildSyncFailureResponse(identifier = 42, auts = auts)
        assertEquals(24, syncResp.size)
        assertEquals(EapAkaCodec.SUBTYPE_SYNC_FAILURE, syncResp[5].toInt() and 0xFF)
        assertEquals(EapAkaCodec.AT_AUTS, syncResp[8].toInt() and 0xFF)
        assertEquals(4, syncResp[9].toInt() and 0xFF)
        assertArrayEquals(auts, syncResp.copyOfRange(10, 24))
    }

    @Test
    fun permanentIdentityHandlesTwoDigitMncAndCustomRealm() {
        assertEquals(
            "026201123456789@wlan.mnc001.mcc262.3gppnetwork.org",
            EapAkaCodec.buildPermanentIdentity("26201123456789", "26201", null)
        )
        assertEquals(
            "0310260123456789@nai.epc.mnc260.mcc310.3gppnetwork.org",
            EapAkaCodec.buildPermanentIdentity("310260123456789", "310260", "nai.epc.mnc260.mcc310.3gppnetwork.org")
        )
        assertNull(EapAkaCodec.parseChallengeRequest(byteArrayOf(1, 2, 3)))
    }
}
