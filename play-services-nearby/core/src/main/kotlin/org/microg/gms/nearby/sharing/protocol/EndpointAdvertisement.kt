/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.protocol

import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

enum class PeerDeviceType(val code: Int) {
    UNKNOWN(0),
    PHONE(1),
    TABLET(2),
    LAPTOP(3),
    CAR(4),
    FOLDABLE(5),
    XR(6);

    companion object {
        fun fromCode(code: Int): PeerDeviceType =
            values().firstOrNull { it.code == code } ?: UNKNOWN
    }
}

enum class QuickShareVisibility(val code: Int) {
    EVERYONE(0),
    CONTACTS(1),
    HIDDEN(2);

    companion object {
        fun fromCode(code: Int): QuickShareVisibility =
            values().firstOrNull { it.code == code } ?: EVERYONE
    }
}

internal object Base64UrlCodec {
    fun encodeNoPadding(bytes: ByteArray): String =
        bytes.toByteString().base64Url().trimEnd('=')

    fun decode(encoded: String): ByteArray? {
        if (encoded.isEmpty()) return null
        val standard = encoded.replace('-', '+').replace('_', '/')
        val pad = (4 - (standard.length % 4)) % 4
        return (standard + "=".repeat(pad)).decodeBase64()?.toByteArray()
    }
}

/**
 * Nearby Share / Quick Share EndpointInfo binary codec matching google/nearby Advertisement.
 */
data class QuickShareEndpointInfo(
    val version: Int = 0,
    val isVisible: Boolean = true,
    val deviceType: PeerDeviceType = PeerDeviceType.PHONE,
    val saltAndKey: ByteArray = ByteArray(16).apply { SecureRandom().nextBytes(this) },
    val deviceName: String? = null,
    val qrCodeData: ByteArray? = null,
    val vendorId: Int = 0
) {
    init {
        require(saltAndKey.size == 16) { "saltAndKey must be exactly 16 bytes" }
    }

    fun encode(): ByteArray {
        val nameBytes = if (isVisible && !deviceName.isNullOrEmpty()) {
            SafeFileNaming.truncateUtf8(deviceName, 255).toByteArray(Charsets.UTF_8)
        } else {
            ByteArray(0)
        }
        val effectiveVisible = nameBytes.isNotEmpty()
        val versionBits = (version and 0x07) shl 5
        val visibilityBit = if (effectiveVisible) 0 else 0x10
        val typeBits = (deviceType.code and 0x07) shl 1
        val byte0 = (versionBits or visibilityBit or typeBits).toByte()

        val out = ByteArrayOutputStream(64)
        out.write(byte0.toInt())
        out.write(saltAndKey)
        if (effectiveVisible) {
            out.write(nameBytes.size and 0xFF)
            out.write(nameBytes)
        }
        if (qrCodeData != null && qrCodeData.isNotEmpty() && qrCodeData.size <= 255) {
            out.write(TLV_QR_CODE)
            out.write(qrCodeData.size)
            out.write(qrCodeData)
        }
        if (vendorId != 0) {
            out.write(TLV_VENDOR_ID)
            out.write(1)
            out.write(vendorId and 0xFF)
        }
        return out.toByteArray()
    }

    fun toBase64Url(): String = Base64UrlCodec.encodeNoPadding(encode())

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QuickShareEndpointInfo) return false
        return version == other.version &&
            isVisible == other.isVisible &&
            deviceType == other.deviceType &&
            saltAndKey.contentEquals(other.saltAndKey) &&
            deviceName == other.deviceName &&
            qrCodeData.contentEqualsNullable(other.qrCodeData) &&
            vendorId == other.vendorId
    }

    override fun hashCode(): Int {
        var result = version
        result = 31 * result + isVisible.hashCode()
        result = 31 * result + deviceType.hashCode()
        result = 31 * result + saltAndKey.contentHashCode()
        result = 31 * result + (deviceName?.hashCode() ?: 0)
        result = 31 * result + (qrCodeData?.contentHashCode() ?: 0)
        result = 31 * result + vendorId
        return result
    }

    companion object {
        private const val MIN_SIZE = 17
        private const val TLV_QR_CODE = 1
        private const val TLV_VENDOR_ID = 2

        fun decode(data: ByteArray): QuickShareEndpointInfo? {
            if (data.size < MIN_SIZE) return null
            val byte0 = data[0].toInt() and 0xFF
            val version = (byte0 ushr 5) and 0x07
            if (version > 1) return null
            val hasName = (byte0 and 0x10) == 0
            val deviceType = PeerDeviceType.fromCode((byte0 ushr 1) and 0x07)
            val saltAndKey = data.copyOfRange(1, 17)

            var offset = 17
            var deviceName: String? = null
            if (hasName) {
                if (offset >= data.size) return null
                val nameLen = data[offset++].toInt() and 0xFF
                if (nameLen == 0 || offset + nameLen > data.size) return null
                deviceName = String(data, offset, nameLen, Charsets.UTF_8)
                offset += nameLen
            }

            var qrCodeData: ByteArray? = null
            var vendorId = 0
            while (offset + 2 <= data.size) {
                val tlvType = data[offset++].toInt() and 0xFF
                val tlvLen = data[offset++].toInt() and 0xFF
                if (offset + tlvLen > data.size) return null
                when (tlvType) {
                    TLV_QR_CODE -> qrCodeData = data.copyOfRange(offset, offset + tlvLen)
                    TLV_VENDOR_ID -> if (tlvLen == 1) vendorId = data[offset].toInt() and 0xFF
                }
                offset += tlvLen
            }

            return QuickShareEndpointInfo(
                version = version,
                isVisible = hasName,
                deviceType = deviceType,
                saltAndKey = saltAndKey,
                deviceName = deviceName,
                qrCodeData = qrCodeData,
                vendorId = vendorId
            )
        }

        fun decodeBase64Url(encoded: String): QuickShareEndpointInfo? =
            Base64UrlCodec.decode(encoded)?.let(::decode)
    }
}

private fun ByteArray?.contentEqualsNullable(other: ByteArray?): Boolean = when {
    this == null && other == null -> true
    this != null && other != null -> this.contentEquals(other)
    else -> false
}

/**
 * Nearby Connections mDNS service name codec ([PCP:1][EndpointId:4][ServiceHash:3][0x00, 0x00]).
 */
object QuickShareServiceName {
    private const val ENDPOINT_ID_ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"

    fun generateEndpointId(random: SecureRandom = SecureRandom()): String {
        val sb = StringBuilder(4)
        repeat(4) {
            sb.append(ENDPOINT_ID_ALPHABET[random.nextInt(ENDPOINT_ID_ALPHABET.length)])
        }
        return sb.toString()
    }

    fun encode(endpointId: String): String {
        val idBytes = endpointId.toByteArray(Charsets.US_ASCII)
        require(idBytes.size == 4) { "Endpoint ID must be 4 ASCII chars" }
        val raw = ByteArray(10)
        raw[0] = QuickShareConstants.PCP_BYTE
        System.arraycopy(idBytes, 0, raw, 1, 4)
        System.arraycopy(QuickShareConstants.SERVICE_ID_HASH, 0, raw, 5, 3)
        return Base64UrlCodec.encodeNoPadding(raw)
    }

    fun decodeEndpointId(serviceName: String): String? {
        val raw = Base64UrlCodec.decode(serviceName) ?: return null
        if (raw.size != 10) return null
        if (raw[0] != QuickShareConstants.PCP_BYTE) return null
        for (i in 0 until 3) {
            if (raw[5 + i] != QuickShareConstants.SERVICE_ID_HASH[i]) return null
        }
        return String(raw, 1, 4, Charsets.US_ASCII)
    }
}

/**
 * Nearby Fast Initiation BLE advertisement (Service UUID 0xFE2C, Model ID FC 12 8E).
 * Wakes nearby Quick Share receivers so they advertise mDNS / Wi-Fi Direct.
 */
object FastInitBeacon {
    enum class Type(val bits: Int) {
        NOTIFY(0),
        SILENT(1)
    }

    private const val TOTAL_SERVICE_DATA_BYTES = 24

    fun buildServiceData(
        type: Type = Type.SILENT,
        adjustedTxPower: Byte = 0x42,
        random: SecureRandom = SecureRandom()
    ): ByteArray {
        val data = ByteArray(TOTAL_SERVICE_DATA_BYTES)
        System.arraycopy(QuickShareConstants.FAST_INIT_MODEL_ID, 0, data, 0, 3)
        // [version(3 bits=0) | type(3 bits) | uwb(1 bit=0) | sender_cert(1 bit=0)]
        data[3] = ((type.bits and 0x07) shl 3).toByte()
        data[4] = adjustedTxPower
        // Bytes 5..13 are zero (UWB metadata + address placeholder); trailing 10 bytes are random salt/hash.
        val tail = ByteArray(10).apply { random.nextBytes(this) }
        System.arraycopy(tail, 0, data, 14, 10)
        return data
    }

    fun isFastInitServiceData(serviceData: ByteArray?): Boolean {
        if (serviceData == null || serviceData.size < 5) return false
        return serviceData[0] == QuickShareConstants.FAST_INIT_MODEL_ID[0] &&
            serviceData[1] == QuickShareConstants.FAST_INIT_MODEL_ID[1] &&
            serviceData[2] == QuickShareConstants.FAST_INIT_MODEL_ID[2]
    }

    fun parseType(serviceData: ByteArray): Type? {
        if (!isFastInitServiceData(serviceData)) return null
        val typeBits = (serviceData[3].toInt() ushr 3) and 0x07
        return if (typeBits == Type.SILENT.bits) Type.SILENT else Type.NOTIFY
    }
}

/**
 * Quick Share QR pairing URI, TLV payload encryption, and IEEE-P1363 ECDSA verification.
 * Spec: https://quickshare.google/qrcode#key=<base64url([0x00, 0x00, 0x02/0x03, X_32])>
 */
object QuickShareQrCodec {
    private val ADVERTISING_INFO = "advertisingContext".toByteArray(Charsets.UTF_8)
    private val ENCRYPTION_INFO = "encryptionKey".toByteArray(Charsets.UTF_8)
    private const val GCM_IV_LEN = 12
    private const val GCM_TAG_BITS = 128
    private const val GCM_TAG_LEN = 16

    fun generateQrKeyPair(random: SecureRandom = SecureRandom()): KeyPair =
        Ukey2Crypto.generateP256KeyPair(random)

    fun encodePublicKeyBytes(publicKey: ECPublicKey): ByteArray {
        val xUnsigned = toFixed32Unsigned(publicKey.w.affineX)
        val prefix: Byte = if (publicKey.w.affineY.testBit(0)) 0x03 else 0x02
        return byteArrayOf(0x00, 0x00, prefix) + xUnsigned
    }

    fun encodeQrUrl(publicKey: ECPublicKey): String =
        QuickShareConstants.QR_CODE_URL_PREFIX + Base64UrlCodec.encodeNoPadding(encodePublicKeyBytes(publicKey))

    fun parseQrUrlKeyBytes(urlOrKey: String): ByteArray? {
        val keyParam = when {
            urlOrKey.startsWith(QuickShareConstants.QR_CODE_URL_PREFIX) ->
                urlOrKey.removePrefix(QuickShareConstants.QR_CODE_URL_PREFIX)
            urlOrKey.contains("#key=") ->
                urlOrKey.substringAfter("#key=").substringBefore('&')
            else -> urlOrKey
        }.trim()
        val decoded = Base64UrlCodec.decode(keyParam) ?: return null
        if (decoded.size != 35) return null
        if (decoded[0] != 0.toByte() || decoded[1] != 0.toByte()) return null
        val parityByte = decoded[2]
        if (parityByte != 0x02.toByte() && parityByte != 0x03.toByte()) return null
        return decoded
    }

    fun deriveAdvertisingToken(qrKeyBytes: ByteArray): ByteArray =
        Ukey2Crypto.hkdfSha256(qrKeyBytes, ByteArray(0), ADVERTISING_INFO, 16)

    fun deriveNameEncryptionKey(qrKeyBytes: ByteArray): ByteArray =
        Ukey2Crypto.hkdfSha256(qrKeyBytes, ByteArray(0), ENCRYPTION_INFO, 16)

    fun encryptHiddenDeviceName(
        deviceName: String,
        qrKeyBytes: ByteArray,
        random: SecureRandom = SecureRandom()
    ): ByteArray {
        val encKey = deriveNameEncryptionKey(qrKeyBytes)
        val aad = deriveAdvertisingToken(qrKeyBytes)
        val iv = ByteArray(GCM_IV_LEN).apply { random.nextBytes(this) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(encKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        val encryptedWithTag = cipher.doFinal(deviceName.toByteArray(Charsets.UTF_8))
        return iv + encryptedWithTag
    }

    fun decryptHiddenDeviceName(tlvData: ByteArray, qrKeyBytes: ByteArray): String? {
        if (tlvData.size < GCM_IV_LEN + GCM_TAG_LEN + 1) return null
        val encKey = deriveNameEncryptionKey(qrKeyBytes)
        val aad = deriveAdvertisingToken(qrKeyBytes)
        val iv = tlvData.copyOfRange(0, GCM_IV_LEN)
        val cipherTextWithTag = tlvData.copyOfRange(GCM_IV_LEN, tlvData.size)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(encKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad)
            String(cipher.doFinal(cipherTextWithTag), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun matchQrAdvertisement(
        endpointInfo: QuickShareEndpointInfo,
        qrKeyBytes: ByteArray
    ): String? {
        val tlv = endpointInfo.qrCodeData ?: return null
        val expectedToken = deriveAdvertisingToken(qrKeyBytes)
        if (endpointInfo.isVisible && tlv.contentEquals(expectedToken)) {
            return endpointInfo.deviceName
        }
        return decryptHiddenDeviceName(tlv, qrKeyBytes)
    }

    /**
     * Signs UKEY2 authString using SHA256withECDSA and formats as 64-byte IEEE-P1363 (R || S).
     */
    fun signAuthTokenP1363(authString: ByteArray, privateKey: PrivateKey): ByteArray {
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(privateKey)
        signer.update(authString)
        return derToP1363(signer.sign())
    }

    fun verifyAuthTokenP1363(
        authString: ByteArray,
        qrKeyBytes: ByteArray,
        signatureP1363: ByteArray
    ): Boolean {
        if (signatureP1363.size != 64) return false
        return try {
            val pubKey = decompressPublicKey(qrKeyBytes)
            val der = p1363ToDer(signatureP1363)
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(pubKey)
            verifier.update(authString)
            verifier.verify(der)
        } catch (_: Exception) {
            false
        }
    }

    internal fun decompressPublicKey(qrKeyBytes: ByteArray): ECPublicKey {
        require(qrKeyBytes.size == 35) { "Invalid compressed QR key length: ${qrKeyBytes.size}" }
        val isOddY = qrKeyBytes[2] == 0x03.toByte()
        val x = BigInteger(1, qrKeyBytes.copyOfRange(3, 35))
        val p = Ukey2Crypto.ecP256Prime
        val curve = Ukey2Crypto.ecP256Spec.curve
        require(x < p) { "X coordinate outside P-256 field" }

        // y^2 = x^3 + ax + b (mod p), and for P-256 p % 4 == 3 so sqrt(rhs) = rhs^((p + 1) / 4) mod p
        val rhs = x.multiply(x).mod(p).add(curve.a).multiply(x).mod(p).add(curve.b).mod(p)
        val exp = p.add(BigInteger.ONE).shiftRight(2)
        var y = rhs.modPow(exp, p)
        if (y.testBit(0) != isOddY) {
            y = p.subtract(y).mod(p)
        }
        Ukey2Crypto.validateEcP256Point(x, y)
        return KeyFactory.getInstance("EC")
            .generatePublic(ECPublicKeySpec(ECPoint(x, y), Ukey2Crypto.ecP256Spec)) as ECPublicKey
    }

    private fun toFixed32Unsigned(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(32)
        when {
            raw.size == 32 -> return raw
            raw.size > 32 -> System.arraycopy(raw, raw.size - 32, out, 0, 32)
            else -> System.arraycopy(raw, 0, out, 32 - raw.size, raw.size)
        }
        return out
    }

    private fun derToP1363(der: ByteArray): ByteArray {
        require(der.size >= 8 && der[0] == 0x30.toByte()) { "Invalid DER ECDSA signature" }
        var offset = 2
        if ((der[1].toInt() and 0x80) != 0) {
            offset = 2 + (der[1].toInt() and 0x7F)
        }
        require(der[offset] == 0x02.toByte()) { "Missing R integer tag" }
        val rLen = der[offset + 1].toInt() and 0xFF
        val rBytes = der.copyOfRange(offset + 2, offset + 2 + rLen)
        offset += 2 + rLen
        require(der[offset] == 0x02.toByte()) { "Missing S integer tag" }
        val sLen = der[offset + 1].toInt() and 0xFF
        val sBytes = der.copyOfRange(offset + 2, offset + 2 + sLen)

        val out = ByteArray(64)
        val rFixed = toFixed32Unsigned(BigInteger(1, rBytes))
        val sFixed = toFixed32Unsigned(BigInteger(1, sBytes))
        System.arraycopy(rFixed, 0, out, 0, 32)
        System.arraycopy(sFixed, 0, out, 32, 32)
        return out
    }

    private fun p1363ToDer(p1363: ByteArray): ByteArray {
        require(p1363.size == 64) { "Invalid P1363 signature length" }
        val rInt = BigInteger(1, p1363.copyOfRange(0, 32)).toByteArray()
        val sInt = BigInteger(1, p1363.copyOfRange(32, 64)).toByteArray()
        val totalLen = 2 + rInt.size + 2 + sInt.size
        val out = ByteArrayOutputStream(totalLen + 2)
        out.write(0x30)
        out.write(totalLen)
        out.write(0x02)
        out.write(rInt.size)
        out.write(rInt)
        out.write(0x02)
        out.write(sInt.size)
        out.write(sInt)
        return out.toByteArray()
    }
}
