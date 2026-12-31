/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core.verification.ts43

import android.os.Build
import android.telephony.TelephonyManager
import android.util.Log
import androidx.annotation.RequiresApi
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private const val TAG = "EapAkaAuth"

fun interface SimAkaBackend {
    /**
     * Executes a 3GPP TS 31.102 USIM EAP-AKA challenge (`[16][RAND][16][AUTN]`, Base64-encoded)
     * and returns the Base64-encoded USIM response (`[0xDB][L][RES][L][CK][L][IK]` or `[0xDC][L][AUTS]`).
     */
    fun authenticate(base64Challenge: String): String?
}

/**
 * RFC 4187 EAP-AKA packet processor supporting multi-round Identity (`Subtype 5`),
 * Challenge (`Subtype 1`) with mandatory incoming server `AT_MAC` verification,
 * Synchronization-Failure (`Subtype 4`), Notification (`Subtype 12`), and Client-Error (`Subtype 14`).
 */
class EapAkaAuthenticator(private val simBackend: SimAkaBackend) {

    companion object {
        const val EAP_CODE_REQUEST = 1
        const val EAP_CODE_RESPONSE = 2

        const val EAP_TYPE_AKA = 23

        const val EAP_AKA_SUBTYPE_CHALLENGE = 1
        const val EAP_AKA_SUBTYPE_AUTH_REJECT = 2
        const val EAP_AKA_SUBTYPE_SYNC_FAILURE = 4
        const val EAP_AKA_SUBTYPE_IDENTITY = 5
        const val EAP_AKA_SUBTYPE_NOTIFICATION = 12
        const val EAP_AKA_SUBTYPE_CLIENT_ERROR = 14

        const val AT_RAND = 1
        const val AT_AUTN = 2
        const val AT_RES = 3
        const val AT_AUTS = 4
        const val AT_MAC = 11
        const val AT_IDENTITY = 14
        const val AT_CLIENT_ERROR_CODE = 22

        const val SIM_TAG_SUCCESS = 0xDB.toByte()
        const val SIM_TAG_SYNC_FAILURE = 0xDC.toByte()

        @RequiresApi(Build.VERSION_CODES.N)
        fun fromTelephonyManager(telephonyManager: TelephonyManager): EapAkaAuthenticator {
            return EapAkaAuthenticator { base64Challenge ->
                telephonyManager.getIccAuthentication(
                    TelephonyManager.APPTYPE_USIM,
                    TelephonyManager.AUTHTYPE_EAP_AKA,
                    base64Challenge
                )
            }
        }

        fun buildPermanentIdentity(mccMnc: String, imsi: String, realm: String? = null): String {
            require(mccMnc.length >= 5) { "Invalid MCC/MNC length" }
            val mcc = mccMnc.substring(0, 3)
            val rawMnc = mccMnc.substring(3)
            val mnc = if (rawMnc.length == 2) "0$rawMnc" else rawMnc
            val defaultRealm = "nai.epc.mnc$mnc.mcc$mcc.3gppnetwork.org"
            val effectiveRealm = when {
                realm.isNullOrBlank() || realm == "nai.epc" -> defaultRealm
                else -> realm
            }
            return "0$imsi@$effectiveRealm"
        }

        internal fun computeHmacSha1Truncated16(key: ByteArray, packetWithZeroedMac: ByteArray): ByteArray? {
            return try {
                val full = Mac.getInstance("HmacSHA1").run {
                    init(SecretKeySpec(key, "HmacSHA1"))
                    doFinal(packetWithZeroedMac)
                }
                full.copyOf(16)
            } catch (_: Exception) {
                null
            }
        }
    }

    fun processEapRequest(
        eapRelayBase64: String,
        imsi: String,
        mccMnc: String,
        realm: String? = null
    ): String? {
        if (mccMnc.length < 5 || imsi.isBlank()) return null
        val rawPacket = eapRelayBase64.decodeBase64()?.toByteArray() ?: return null
        if (rawPacket.size < 8) return null

        val code = rawPacket[0].toInt() and 0xFF
        val eapIdentifier = rawPacket[1]
        val declaredLen = ((rawPacket[2].toInt() and 0xFF) shl 8) or (rawPacket[3].toInt() and 0xFF)
        val eapType = rawPacket[4].toInt() and 0xFF
        val subtype = rawPacket[5].toInt() and 0xFF

        if (code != EAP_CODE_REQUEST || eapType != EAP_TYPE_AKA || declaredLen < 8 || declaredLen > rawPacket.size) {
            Log.w(TAG, "Malformed EAP-AKA packet header: code=$code type=$eapType subtype=$subtype len=$declaredLen/${rawPacket.size}")
            return null
        }

        val eapPacket = if (declaredLen == rawPacket.size) rawPacket else rawPacket.copyOf(declaredLen)
        val identity = buildPermanentIdentity(mccMnc, imsi, realm)

        val responseBytes = when (subtype) {
            EAP_AKA_SUBTYPE_IDENTITY -> buildIdentityResponse(eapIdentifier, identity)
            EAP_AKA_SUBTYPE_NOTIFICATION -> buildNotificationResponse(eapIdentifier)
            EAP_AKA_SUBTYPE_CHALLENGE -> handleAkaChallenge(eapPacket, eapIdentifier, identity)
            else -> {
                Log.w(TAG, "Unsupported EAP-AKA request subtype=$subtype")
                null
            }
        } ?: return null

        return responseBytes.toByteString().base64()
    }

    private fun handleAkaChallenge(
        eapPacket: ByteArray,
        eapIdentifier: Byte,
        identity: String
    ): ByteArray? {
        var rand: ByteArray? = null
        var autn: ByteArray? = null
        var incomingMac: ByteArray? = null
        var incomingMacValueOffset = -1

        var offset = 8
        while (offset + 4 <= eapPacket.size) {
            val attrType = eapPacket[offset].toInt() and 0xFF
            val attrByteLen = (eapPacket[offset + 1].toInt() and 0xFF) * 4
            if (attrByteLen < 4 || offset + attrByteLen > eapPacket.size) {
                return buildClientErrorResponse(eapIdentifier, 0)
            }

            when (attrType) {
                AT_RAND -> {
                    if (attrByteLen < 20) return buildClientErrorResponse(eapIdentifier, 0)
                    rand = eapPacket.copyOfRange(offset + 4, offset + 20)
                }
                AT_AUTN -> {
                    if (attrByteLen < 20) return buildClientErrorResponse(eapIdentifier, 0)
                    autn = eapPacket.copyOfRange(offset + 4, offset + 20)
                }
                AT_MAC -> {
                    if (attrByteLen < 20) return buildClientErrorResponse(eapIdentifier, 0)
                    incomingMacValueOffset = offset + 4
                    incomingMac = eapPacket.copyOfRange(offset + 4, offset + 20)
                }
            }
            offset += attrByteLen
        }

        if (rand == null || autn == null) {
            Log.w(TAG, "EAP-AKA Challenge missing AT_RAND or AT_AUTN")
            return buildClientErrorResponse(eapIdentifier, 0)
        }

        val usimInput = ByteArray(34).apply {
            this[0] = 16
            System.arraycopy(rand, 0, this, 1, 16)
            this[17] = 16
            System.arraycopy(autn, 0, this, 18, 16)
        }
        val usimInputB64 = usimInput.toByteString().base64()

        val usimOutputB64 = try {
            simBackend.authenticate(usimInputB64)
        } catch (e: SecurityException) {
            Log.w(TAG, "Missing privilege for USIM EAP-AKA authentication", e)
            return null
        } ?: return null

        val usimBytes = usimOutputB64.decodeBase64()?.toByteArray() ?: return null
        if (usimBytes.isEmpty()) return null

        return when (usimBytes[0]) {
            SIM_TAG_SUCCESS -> {
                val res = readLengthPrefixedField(usimBytes, 1) ?: return null
                val ckOffset = 1 + 1 + res.size
                val ck = readLengthPrefixedField(usimBytes, ckOffset) ?: return null
                val ikOffset = ckOffset + 1 + ck.size
                val ik = readLengthPrefixedField(usimBytes, ikOffset) ?: return null

                val derived = Fips186Prf.deriveEapAkaKeys(
                    identityBytes = identity.toByteArray(StandardCharsets.UTF_8),
                    ik = ik,
                    ck = ck
                )

                // RFC 4187 Section 10.15: verify incoming AT_MAC before transmitting AT_RES.
                if (incomingMac == null || incomingMacValueOffset < 0) {
                    Log.w(TAG, "Rejecting EAP-AKA Challenge without server AT_MAC")
                    return buildClientErrorResponse(eapIdentifier, 0)
                }
                val zeroedRequest = eapPacket.copyOf()
                zeroedRequest.fill(0, incomingMacValueOffset, incomingMacValueOffset + 16)
                val expectedMac = computeHmacSha1Truncated16(derived.kAut, zeroedRequest)
                    ?: return null
                if (!MessageDigest.isEqual(incomingMac, expectedMac)) {
                    Log.w(TAG, "Server AT_MAC verification failed on EAP-AKA Challenge")
                    return buildClientErrorResponse(eapIdentifier, 0)
                }

                buildChallengeResponse(eapIdentifier, res, derived.kAut)
            }

            SIM_TAG_SYNC_FAILURE -> {
                val auts = readLengthPrefixedField(usimBytes, 1) ?: return null
                buildSyncFailureResponse(eapIdentifier, auts)
            }

            else -> {
                Log.w(TAG, "USIM rejected AUTN (tag=0x${(usimBytes[0].toInt() and 0xFF).toString(16)})")
                buildAuthRejectResponse(eapIdentifier)
            }
        }
    }

    private fun readLengthPrefixedField(data: ByteArray, lengthIndex: Int): ByteArray? {
        if (lengthIndex < 0 || lengthIndex >= data.size) return null
        val len = data[lengthIndex].toInt() and 0xFF
        if (len == 0 || lengthIndex + 1 + len > data.size) return null
        return data.copyOfRange(lengthIndex + 1, lengthIndex + 1 + len)
    }

    internal fun buildIdentityResponse(identifier: Byte, identity: String): ByteArray {
        val idBytes = identity.toByteArray(StandardCharsets.UTF_8)
        val attrLen = ((4 + idBytes.size + 3) / 4) * 4
        val totalLen = 8 + attrLen
        val buf = ByteBuffer.allocate(totalLen)
        buf.put(EAP_CODE_RESPONSE.toByte())
        buf.put(identifier)
        buf.putShort(totalLen.toShort())
        buf.put(EAP_TYPE_AKA.toByte())
        buf.put(EAP_AKA_SUBTYPE_IDENTITY.toByte())
        buf.putShort(0)

        // RFC 4187 Section 10.5: AT_IDENTITY carries Actual Identity Length in BYTES (not bits).
        buf.put(AT_IDENTITY.toByte())
        buf.put((attrLen / 4).toByte())
        buf.putShort(idBytes.size.toShort())
        buf.put(idBytes)
        val pad = attrLen - 4 - idBytes.size
        if (pad > 0) buf.put(ByteArray(pad))
        return buf.array()
    }

    internal fun buildChallengeResponse(identifier: Byte, res: ByteArray, kAut: ByteArray): ByteArray? {
        val resAttrLen = ((4 + res.size + 3) / 4) * 4
        val totalLen = 8 + resAttrLen + 20
        val buf = ByteBuffer.allocate(totalLen)

        buf.put(EAP_CODE_RESPONSE.toByte())
        buf.put(identifier)
        buf.putShort(totalLen.toShort())
        buf.put(EAP_TYPE_AKA.toByte())
        buf.put(EAP_AKA_SUBTYPE_CHALLENGE.toByte())
        buf.putShort(0)

        // RFC 4187 Section 10.8: AT_RES carries RES Length in BITS.
        buf.put(AT_RES.toByte())
        buf.put((resAttrLen / 4).toByte())
        buf.putShort((res.size * 8).toShort())
        buf.put(res)
        val pad = resAttrLen - 4 - res.size
        if (pad > 0) buf.put(ByteArray(pad))

        buf.put(AT_MAC.toByte())
        buf.put(5.toByte())
        buf.putShort(0)
        val macOffset = buf.position()
        buf.put(ByteArray(16))

        val packet = buf.array()
        val mac = computeHmacSha1Truncated16(kAut, packet) ?: return null
        System.arraycopy(mac, 0, packet, macOffset, 16)
        return packet
    }

    internal fun buildSyncFailureResponse(identifier: Byte, auts: ByteArray): ByteArray {
        val attrLen = ((2 + auts.size + 3) / 4) * 4
        val totalLen = 8 + attrLen
        val buf = ByteBuffer.allocate(totalLen)
        buf.put(EAP_CODE_RESPONSE.toByte())
        buf.put(identifier)
        buf.putShort(totalLen.toShort())
        buf.put(EAP_TYPE_AKA.toByte())
        buf.put(EAP_AKA_SUBTYPE_SYNC_FAILURE.toByte())
        buf.putShort(0)

        // RFC 4187 Section 10.9: AT_AUTS has no reserved bytes; 14-byte AUTS immediately follows length.
        buf.put(AT_AUTS.toByte())
        buf.put((attrLen / 4).toByte())
        buf.put(auts)
        val pad = attrLen - 2 - auts.size
        if (pad > 0) buf.put(ByteArray(pad))
        return buf.array()
    }

    internal fun buildAuthRejectResponse(identifier: Byte): ByteArray {
        return ByteBuffer.allocate(8).apply {
            put(EAP_CODE_RESPONSE.toByte())
            put(identifier)
            putShort(8)
            put(EAP_TYPE_AKA.toByte())
            put(EAP_AKA_SUBTYPE_AUTH_REJECT.toByte())
            putShort(0)
        }.array()
    }

    internal fun buildNotificationResponse(identifier: Byte): ByteArray {
        return ByteBuffer.allocate(8).apply {
            put(EAP_CODE_RESPONSE.toByte())
            put(identifier)
            putShort(8)
            put(EAP_TYPE_AKA.toByte())
            put(EAP_AKA_SUBTYPE_NOTIFICATION.toByte())
            putShort(0)
        }.array()
    }

    internal fun buildClientErrorResponse(identifier: Byte, errorCode: Int): ByteArray {
        return ByteBuffer.allocate(12).apply {
            put(EAP_CODE_RESPONSE.toByte())
            put(identifier)
            putShort(12)
            put(EAP_TYPE_AKA.toByte())
            put(EAP_AKA_SUBTYPE_CLIENT_ERROR.toByte())
            putShort(0)
            put(AT_CLIENT_ERROR_CODE.toByte())
            put(1.toByte())
            putShort(errorCode.toShort())
        }.array()
    }
}
