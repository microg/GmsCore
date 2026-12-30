/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.protocol

import java.io.ByteArrayOutputStream
import java.security.SecureRandom

data class EndpointInfo(
    val version: Int = 0,
    val isVisible: Boolean,
    val deviceType: Int,
    val deviceToken: ByteArray,
    val deviceName: String?,
    val tlvs: Map<Int, ByteArray> = emptyMap(),
) {
    fun encode(): ByteArray {
        require(deviceToken.size == QuickShareConstants.DEVICE_TOKEN_LENGTH) {
            "deviceToken must be 16 bytes"
        }
        val nameBytes = if (isVisible && !deviceName.isNullOrBlank()) {
            truncateUtf8AtCodepointBoundary(deviceName.trim(), QuickShareConstants.MAX_DEVICE_NAME_UTF8_BYTES)
        } else {
            null
        }
        val visibilityBit = if (nameBytes != null && nameBytes.isNotEmpty()) 0 else 1
        val header = (((version and 0x07) shl 5) or
                (visibilityBit shl 4) or
                ((deviceType and 0x07) shl 1)) and 0xFF

        val out = ByteArrayOutputStream()
        out.write(header)
        out.write(deviceToken)
        if (visibilityBit == 0 && nameBytes != null) {
            out.write(nameBytes.size and 0xFF)
            out.write(nameBytes)
        }
        for ((type, value) in tlvs) {
            if (value.size <= 255) {
                out.write(type and 0xFF)
                out.write(value.size and 0xFF)
                out.write(value)
            }
        }
        return out.toByteArray()
    }

    fun compactHiddenForLegacyBle(): ByteArray {
        val header = (((version and 0x07) shl 5) or
                (1 shl 4) or
                ((deviceType and 0x07) shl 1)) and 0xFF
        val out = ByteArray(1 + QuickShareConstants.DEVICE_TOKEN_LENGTH)
        out[0] = header.toByte()
        System.arraycopy(deviceToken, 0, out, 1, QuickShareConstants.DEVICE_TOKEN_LENGTH)
        return out
    }

    companion object {
        private val random = SecureRandom()

        fun randomDeviceToken(): ByteArray = ByteArray(QuickShareConstants.DEVICE_TOKEN_LENGTH).also {
            random.nextBytes(it)
        }

        fun decode(bytes: ByteArray): EndpointInfo? {
            if (bytes.size < 1 + QuickShareConstants.DEVICE_TOKEN_LENGTH) return null
            val header = bytes[0].toInt() and 0xFF
            val version = (header ushr 5) and 0x07
            if (version > 1) return null
            val visibilityBit = (header ushr 4) and 0x01
            val deviceType = (header ushr 1) and 0x07
            val token = bytes.copyOfRange(1, 1 + QuickShareConstants.DEVICE_TOKEN_LENGTH)
            var offset = 1 + QuickShareConstants.DEVICE_TOKEN_LENGTH

            var name: String? = null
            if (visibilityBit == 0) {
                if (offset >= bytes.size) return null
                val nameLen = bytes[offset].toInt() and 0xFF
                offset += 1
                if (offset + nameLen > bytes.size) return null
                name = String(bytes, offset, nameLen, Charsets.UTF_8)
                offset += nameLen
            }

            val tlvs = LinkedHashMap<Int, ByteArray>()
            while (offset + 2 <= bytes.size) {
                val type = bytes[offset].toInt() and 0xFF
                val len = bytes[offset + 1].toInt() and 0xFF
                offset += 2
                if (offset + len > bytes.size) break
                tlvs[type] = bytes.copyOfRange(offset, offset + len)
                offset += len
            }

            return EndpointInfo(
                version = version,
                isVisible = visibilityBit == 0,
                deviceType = deviceType,
                deviceToken = token,
                deviceName = name,
                tlvs = tlvs,
            )
        }

        fun truncateUtf8AtCodepointBoundary(text: String, maxBytes: Int): ByteArray {
            val full = text.toByteArray(Charsets.UTF_8)
            if (full.size <= maxBytes) return full
            var end = maxBytes
            while (end > 0 && (full[end].toInt() and 0xC0) == 0x80) {
                end--
            }
            return full.copyOf(end)
        }
    }
}

data class DecodedTransportAdvertisement(
    val version: Int,
    val pcp: Int,
    val endpointId: String,
    val endpointInfoBytes: ByteArray?,
    val endpointInfo: EndpointInfo?,
    val bluetoothMacAddress: String? = null,
)

object TransportAdvertisementCodec {
    private const val HEADER_V1_P2P = ((1 shl 5) or QuickShareConstants.PCP_P2P_POINT_TO_POINT) // 0x23
    private val NSD_COLLISION_SUFFIX = Regex(" \\(\\d+\\)$")

    fun encodeMdnsInstanceName(endpointId: String): String {
        val epBytes = requireValidEndpointId(endpointId)
        val raw = ByteArray(10)
        raw[0] = HEADER_V1_P2P.toByte()
        System.arraycopy(epBytes, 0, raw, 1, 4)
        System.arraycopy(QuickShareConstants.SERVICE_ID_HASH, 0, raw, 5, 3)
        raw[8] = 0x00
        raw[9] = 0x00
        return Base64UrlCodec.encodeNoPad(raw)
    }

    fun decodeMdnsInstanceName(serviceName: String): String? {
        val stripped = serviceName.replace(NSD_COLLISION_SUFFIX, "").trim()
        val raw = Base64UrlCodec.decode(stripped) ?: return null
        if (raw.size < 8) return null
        val header = raw[0].toInt() and 0xFF
        val version = (header ushr 5) and 0x07
        val pcp = header and 0x1F
        if (version != 1 || pcp != QuickShareConstants.PCP_P2P_POINT_TO_POINT) return null
        if (!matchesServiceIdHash(raw, 5)) return null
        return String(raw, 1, 4, Charsets.US_ASCII)
    }

    fun encodeMdnsTxtEndpointInfo(endpointInfo: EndpointInfo): String {
        return Base64UrlCodec.encodeNoPad(endpointInfo.encode())
    }

    fun decodeMdnsTxtEndpointInfo(encodedTxtValue: String): EndpointInfo? {
        val bytes = Base64UrlCodec.decode(encodedTxtValue) ?: return null
        return EndpointInfo.decode(bytes)
    }

    fun encodeBluetoothDeviceName(endpointId: String, endpointInfo: EndpointInfo): String {
        val epBytes = requireValidEndpointId(endpointId)
        val infoBytes = endpointInfo.encode()
        require(infoBytes.size <= 131) { "EndpointInfo too large for BluetoothDeviceName" }
        val raw = ByteArray(16 + infoBytes.size)
        raw[0] = HEADER_V1_P2P.toByte()
        System.arraycopy(epBytes, 0, raw, 1, 4)
        System.arraycopy(QuickShareConstants.SERVICE_ID_HASH, 0, raw, 5, 3)
        raw[8] = 0x00
        // bytes 9..14 reserved zero
        raw[15] = (infoBytes.size and 0xFF).toByte()
        System.arraycopy(infoBytes, 0, raw, 16, infoBytes.size)
        return Base64UrlCodec.encodeNoPad(raw)
    }

    fun decodeBluetoothDeviceName(deviceName: String?): DecodedTransportAdvertisement? {
        if (deviceName.isNullOrBlank()) return null
        val raw = Base64UrlCodec.decode(deviceName) ?: return null
        if (raw.size < 16) return null
        val header = raw[0].toInt() and 0xFF
        val version = (header ushr 5) and 0x07
        val pcp = header and 0x1F
        if (version != 1 || pcp != QuickShareConstants.PCP_P2P_POINT_TO_POINT) return null
        if (!matchesServiceIdHash(raw, 5)) return null
        val endpointId = String(raw, 1, 4, Charsets.US_ASCII)
        val infoLen = raw[15].toInt() and 0xFF
        if (16 + infoLen > raw.size) return null
        val infoBytes = raw.copyOfRange(16, 16 + infoLen)
        return DecodedTransportAdvertisement(
            version = version,
            pcp = pcp,
            endpointId = endpointId,
            endpointInfoBytes = infoBytes,
            endpointInfo = EndpointInfo.decode(infoBytes),
        )
    }

    /**
     * Encodes Nearby BLE Fast Advertisement (0xFEF3 service data):
     * [1B 0x23][4B endpointId][1B infoLen][infoBytes]
     * Falls back to 17-byte hidden token header if full info exceeds legacy 31-byte BLE PDU budget.
     */
    fun encodeBleFastAdvertisement(endpointId: String, endpointInfo: EndpointInfo, allowExtended: Boolean = false): ByteArray {
        val epBytes = requireValidEndpointId(endpointId)
        val fullInfo = endpointInfo.encode()
        val infoBytes = if (!allowExtended && fullInfo.size > 17) {
            endpointInfo.compactHiddenForLegacyBle()
        } else {
            fullInfo
        }
        val out = ByteArray(6 + infoBytes.size)
        out[0] = HEADER_V1_P2P.toByte()
        System.arraycopy(epBytes, 0, out, 1, 4)
        out[5] = (infoBytes.size and 0xFF).toByte()
        System.arraycopy(infoBytes, 0, out, 6, infoBytes.size)
        return out
    }

    /**
     * Encodes full Nearby BLE Advertisement (with 3-byte SERVICE_ID_HASH and optional 6-byte BT MAC).
     */
    fun encodeBleFullAdvertisement(
        endpointId: String,
        endpointInfo: EndpointInfo,
        bluetoothMac: String? = null,
    ): ByteArray {
        val epBytes = requireValidEndpointId(endpointId)
        val infoBytes = endpointInfo.encode()
        val macBytes = parseMacBytes(bluetoothMac)
        val out = ByteArrayOutputStream()
        out.write(HEADER_V1_P2P)
        out.write(epBytes)
        out.write(QuickShareConstants.SERVICE_ID_HASH)
        out.write(infoBytes.size and 0xFF)
        out.write(infoBytes)
        if (macBytes != null) {
            out.write(macBytes)
            out.write(0x00) // UWB address len
            out.write(0x00) // extra field
        }
        return out.toByteArray()
    }

    fun decodeBleAdvertisement(serviceData: ByteArray?): DecodedTransportAdvertisement? {
        if (serviceData == null || serviceData.size < 6) return null
        val header = serviceData[0].toInt() and 0xFF
        val version = (header ushr 5) and 0x07
        val pcp = header and 0x1F
        if (version != 1 || pcp != QuickShareConstants.PCP_P2P_POINT_TO_POINT) return null
        val endpointId = String(serviceData, 1, 4, Charsets.US_ASCII)
        if (!endpointId.all { it.isLetterOrDigit() }) return null

        // Full advertisement has 3-byte SERVICE_ID_HASH at offset 5..7
        if (serviceData.size >= 9 && matchesServiceIdHash(serviceData, 5)) {
            val infoLen = serviceData[8].toInt() and 0xFF
            if (9 + infoLen <= serviceData.size) {
                val infoBytes = serviceData.copyOfRange(9, 9 + infoLen)
                var mac: String? = null
                val tailStart = 9 + infoLen
                if (tailStart + 6 <= serviceData.size) {
                    val macSlice = serviceData.copyOfRange(tailStart, tailStart + 6)
                    if (macSlice.any { it.toInt() != 0 }) {
                        mac = macSlice.joinToString(":") { String.format("%02X", it.toInt() and 0xFF) }
                    }
                }
                return DecodedTransportAdvertisement(
                    version = version,
                    pcp = pcp,
                    endpointId = endpointId,
                    endpointInfoBytes = infoBytes,
                    endpointInfo = EndpointInfo.decode(infoBytes),
                    bluetoothMacAddress = mac,
                )
            }
        }

        // Fast advertisement has infoLen at offset 5
        val fastInfoLen = serviceData[5].toInt() and 0xFF
        if (6 + fastInfoLen > serviceData.size) return null
        val infoBytes = serviceData.copyOfRange(6, 6 + fastInfoLen)
        return DecodedTransportAdvertisement(
            version = version,
            pcp = pcp,
            endpointId = endpointId,
            endpointInfoBytes = infoBytes,
            endpointInfo = EndpointInfo.decode(infoBytes),
        )
    }

    private fun requireValidEndpointId(endpointId: String): ByteArray {
        val bytes = endpointId.toByteArray(Charsets.US_ASCII)
        require(bytes.size == QuickShareConstants.ENDPOINT_ID_LENGTH) {
            "endpointId must be 4 ASCII chars"
        }
        return bytes
    }

    private fun matchesServiceIdHash(data: ByteArray, offset: Int): Boolean {
        if (offset + 3 > data.size) return false
        return data[offset] == QuickShareConstants.SERVICE_ID_HASH[0] &&
                data[offset + 1] == QuickShareConstants.SERVICE_ID_HASH[1] &&
                data[offset + 2] == QuickShareConstants.SERVICE_ID_HASH[2]
    }

    private fun parseMacBytes(mac: String?): ByteArray? {
        if (mac.isNullOrBlank()) return null
        val parts = mac.split(":")
        if (parts.size != 6) return null
        val out = ByteArray(6)
        for (i in 0 until 6) {
            val v = parts[i].toIntOrNull(16) ?: return null
            out[i] = (v and 0xFF).toByte()
        }
        return out
    }
}
