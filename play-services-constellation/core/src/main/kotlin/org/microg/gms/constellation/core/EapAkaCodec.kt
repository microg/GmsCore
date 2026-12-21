/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * RFC 4187 EAP-AKA packet parser, key derivation helper, and response encoder.
 */
object EapAkaCodec {
    const val CODE_REQUEST = 1
    const val CODE_RESPONSE = 2
    const val TYPE_AKA = 23

    const val SUBTYPE_CHALLENGE = 1
    const val SUBTYPE_SYNC_FAILURE = 4
    const val SUBTYPE_NOTIFICATION = 12
    const val SUBTYPE_CLIENT_ERROR = 14

    const val AT_RAND = 1
    const val AT_AUTN = 2
    const val AT_RES = 3
    const val AT_AUTS = 4
    const val AT_MAC = 11

    const val UICC_TAG_SUCCESS = 0xDB
    const val UICC_TAG_SYNC_FAILURE = 0xDC

    data class ChallengePacket(
        val identifier: Int,
        val rand: ByteArray,
        val autn: ByteArray,
        val macOffset: Int,
        val macValue: ByteArray?,
        val rawPacket: ByteArray
    )

    sealed class UiccAuthResult {
        data class Success(val res: ByteArray, val ck: ByteArray, val ik: ByteArray) : UiccAuthResult()
        data class SyncFailure(val auts: ByteArray) : UiccAuthResult()
        data class Error(val reason: String) : UiccAuthResult()
    }

    data class DerivedKeys(
        val kEncr: ByteArray,
        val kAut: ByteArray,
        val msk: ByteArray,
        val emsk: ByteArray
    )

    fun parseChallengeRequest(packet: ByteArray): ChallengePacket? {
        if (packet.size < 8) return null
        val code = packet[0].toInt() and 0xFF
        val identifier = packet[1].toInt() and 0xFF
        val declaredLen = ((packet[2].toInt() and 0xFF) shl 8) or (packet[3].toInt() and 0xFF)
        if (code != CODE_REQUEST || declaredLen < 8 || declaredLen > packet.size) return null

        val type = packet[4].toInt() and 0xFF
        val subtype = packet[5].toInt() and 0xFF
        if (type != TYPE_AKA || subtype != SUBTYPE_CHALLENGE) return null

        var rand: ByteArray? = null
        var autn: ByteArray? = null
        var macOffset = -1
        var macValue: ByteArray? = null

        var offset = 8
        while (offset + 2 <= declaredLen) {
            val attrType = packet[offset].toInt() and 0xFF
            val attrLenWords = packet[offset + 1].toInt() and 0xFF
            val attrLenBytes = attrLenWords * 4
            if (attrLenWords <= 0 || offset + attrLenBytes > declaredLen) return null

            when (attrType) {
                AT_RAND -> {
                    if (attrLenBytes < 20) return null
                    rand = packet.copyOfRange(offset + 4, offset + 20)
                }
                AT_AUTN -> {
                    if (attrLenBytes < 20) return null
                    autn = packet.copyOfRange(offset + 4, offset + 20)
                }
                AT_MAC -> {
                    if (attrLenBytes < 20) return null
                    macOffset = offset + 4
                    macValue = packet.copyOfRange(offset + 4, offset + 20)
                }
            }
            offset += attrLenBytes
        }

        if (rand == null || autn == null) return null
        return ChallengePacket(
            identifier = identifier,
            rand = rand,
            autn = autn,
            macOffset = macOffset,
            macValue = macValue,
            rawPacket = packet.copyOfRange(0, declaredLen)
        )
    }

    fun buildUiccChallenge(rand: ByteArray, autn: ByteArray): ByteArray {
        require(rand.size == 16 && autn.size == 16) { "RAND and AUTN must each be 16 bytes" }
        val payload = ByteArray(1 + 16 + 1 + 16)
        payload[0] = 16
        System.arraycopy(rand, 0, payload, 1, 16)
        payload[17] = 16
        System.arraycopy(autn, 0, payload, 18, 16)
        return payload
    }

    fun parseUiccResponse(response: ByteArray): UiccAuthResult {
        if (response.size < 2) return UiccAuthResult.Error("UICC response truncated")
        return when (val tag = response[0].toInt() and 0xFF) {
            UICC_TAG_SUCCESS -> {
                var idx = 1
                if (idx >= response.size) return UiccAuthResult.Error("Missing RES length")
                val resLen = response[idx++].toInt() and 0xFF
                if (idx + resLen >= response.size) return UiccAuthResult.Error("Truncated RES")
                val res = response.copyOfRange(idx, idx + resLen)
                idx += resLen

                val ckLen = response[idx++].toInt() and 0xFF
                if (idx + ckLen >= response.size) return UiccAuthResult.Error("Truncated CK")
                val ck = response.copyOfRange(idx, idx + ckLen)
                idx += ckLen

                val ikLen = response[idx++].toInt() and 0xFF
                if (idx + ikLen > response.size) return UiccAuthResult.Error("Truncated IK")
                val ik = response.copyOfRange(idx, idx + ikLen)

                UiccAuthResult.Success(res = res, ck = ck, ik = ik)
            }
            UICC_TAG_SYNC_FAILURE -> {
                val autsLen = response[1].toInt() and 0xFF
                if (autsLen != 14 || response.size < 2 + autsLen) {
                    return UiccAuthResult.Error("Invalid AUTS length: $autsLen")
                }
                UiccAuthResult.SyncFailure(response.copyOfRange(2, 2 + autsLen))
            }
            else -> UiccAuthResult.Error("Unexpected UICC status tag: 0x${tag.toString(16)}")
        }
    }

    fun deriveKeys(eapIdentity: String, ik: ByteArray, ck: ByteArray): DerivedKeys {
        val sha1 = MessageDigest.getInstance("SHA-1")
        sha1.update(eapIdentity.toByteArray(Charsets.UTF_8))
        sha1.update(ik)
        sha1.update(ck)
        val mk = sha1.digest()
        val keyMaterial = Fips186Prf.derive(mk, 160)
        return DerivedKeys(
            kEncr = keyMaterial.copyOfRange(0, 16),
            kAut = keyMaterial.copyOfRange(16, 32),
            msk = keyMaterial.copyOfRange(32, 96),
            emsk = keyMaterial.copyOfRange(96, 160)
        )
    }

    /**
     * Verifies AT_MAC on an inbound EAP-Request/AKA-Challenge per RFC 4187 Section 10.15.
     */
    fun verifyRequestMac(challenge: ChallengePacket, kAut: ByteArray): Boolean {
        val receivedMac = challenge.macValue ?: return false
        if (challenge.macOffset < 8 || challenge.macOffset + 16 > challenge.rawPacket.size) {
            return false
        }
        val zeroed = challenge.rawPacket.copyOf()
        for (i in 0 until 16) {
            zeroed[challenge.macOffset + i] = 0
        }
        val expectedMac = computeAtMac(kAut, zeroed)
        return MessageDigest.isEqual(expectedMac, receivedMac)
    }

    fun buildChallengeResponse(identifier: Int, res: ByteArray, kAut: ByteArray): ByteArray {
        val resAttrBytes = ((4 + res.size + 3) / 4) * 4
        val resAttrWords = resAttrBytes / 4
        val macAttrBytes = 20
        val totalLen = 8 + resAttrBytes + macAttrBytes

        val packet = ByteArray(totalLen)
        packet[0] = CODE_RESPONSE.toByte()
        packet[1] = identifier.toByte()
        packet[2] = ((totalLen ushr 8) and 0xFF).toByte()
        packet[3] = (totalLen and 0xFF).toByte()
        packet[4] = TYPE_AKA.toByte()
        packet[5] = SUBTYPE_CHALLENGE.toByte()

        // AT_RES
        var offset = 8
        packet[offset] = AT_RES.toByte()
        packet[offset + 1] = resAttrWords.toByte()
        val resBits = res.size * 8
        packet[offset + 2] = ((resBits ushr 8) and 0xFF).toByte()
        packet[offset + 3] = (resBits and 0xFF).toByte()
        System.arraycopy(res, 0, packet, offset + 4, res.size)
        offset += resAttrBytes

        // AT_MAC (zeroed while computing HMAC)
        packet[offset] = AT_MAC.toByte()
        packet[offset + 1] = 5 // 20 bytes
        val mac = computeAtMac(kAut, packet)
        System.arraycopy(mac, 0, packet, offset + 4, 16)
        return packet
    }

    fun buildSyncFailureResponse(identifier: Int, auts: ByteArray): ByteArray {
        require(auts.size == 14) { "AUTS must be 14 bytes, got ${auts.size}" }
        val totalLen = 8 + 16 // header(8) + AT_AUTS(16, no reserved bytes per RFC 4187 10.9)
        val packet = ByteArray(totalLen)
        packet[0] = CODE_RESPONSE.toByte()
        packet[1] = identifier.toByte()
        packet[2] = ((totalLen ushr 8) and 0xFF).toByte()
        packet[3] = (totalLen and 0xFF).toByte()
        packet[4] = TYPE_AKA.toByte()
        packet[5] = SUBTYPE_SYNC_FAILURE.toByte()

        packet[8] = AT_AUTS.toByte()
        packet[9] = 4 // 16 bytes
        System.arraycopy(auts, 0, packet, 10, 14)
        return packet
    }

    fun buildPermanentIdentity(imsi: String, mccMnc: String?, customRealm: String?): String {
        val realm = if (!customRealm.isNullOrBlank()) {
            customRealm.trim()
        } else {
            val cleaned = mccMnc?.trim().orEmpty()
            val mcc = if (cleaned.length >= 3) cleaned.substring(0, 3) else imsi.take(3)
            val rawMnc = if (cleaned.length > 3) cleaned.substring(3) else imsi.drop(3).take(2)
            val mnc = rawMnc.padStart(3, '0')
            "wlan.mnc$mnc.mcc$mcc.3gppnetwork.org"
        }
        return "0$imsi@$realm"
    }

    internal fun computeAtMac(kAut: ByteArray, packetWithZeroMac: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(kAut, "HmacSHA1"))
        val full = mac.doFinal(packetWithZeroMac)
        return full.copyOfRange(0, 16)
    }
}
