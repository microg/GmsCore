/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.protocol

import java.security.SecureRandom
import java.util.UUID

object QuickShareConstants {
    const val SERVICE_ID = "NearbySharing"
    const val UPGRADE_SERVICE_ID = "NearbySharing_UPGRADE"

    // SHA-256("NearbySharing") = fc9f5ed42c8a5e9e94684076ef3bf938a809c60ad354992b0435aebbdc58b97b
    val SERVICE_ID_HASH = byteArrayOf(0xFC.toByte(), 0x9F.toByte(), 0x5E.toByte())

    const val MDNS_SERVICE_TYPE = "_FC9F5ED42C8A._tcp."
    const val MDNS_ENDPOINT_INFO_TXT_KEY = "n"

    const val WIFI_AWARE_UPGRADE_SERVICE_NAME = "_8E70C42FBA2B._tcp"

    val RFCOMM_SERVICE_UUID: UUID = UUID.nameUUIDFromBytes(SERVICE_ID.toByteArray(Charsets.UTF_8))
    val RFCOMM_UPGRADE_SERVICE_UUID: UUID = UUID.nameUUIDFromBytes(UPGRADE_SERVICE_ID.toByteArray(Charsets.UTF_8))

    val BLE_FAST_INIT_SERVICE_UUID: UUID = UUID.fromString("0000fe2c-0000-1000-8000-00805f9b34fb")
    val BLE_NEARBY_FAST_ADV_UUID: UUID = UUID.fromString("0000fef3-0000-1000-8000-00805f9b34fb")

    val FAST_INIT_PREFIX = byteArrayOf(
        0xFC.toByte(), 0x12.toByte(), 0x8E.toByte(), 0x01.toByte(), 0x42.toByte(),
        0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00
    )

    const val PCP_P2P_POINT_TO_POINT = 3
    const val ENDPOINT_ID_LENGTH = 4
    const val DEVICE_TOKEN_LENGTH = 16
    const val MAX_DEVICE_NAME_UTF8_BYTES = 80

    const val TLV_TYPE_QR_DATA = 1
    const val TLV_TYPE_VENDOR_ID = 2

    const val UKEY2_NEXT_PROTOCOL = "AES_256_CBC-HMAC_SHA256"

    const val QR_URL_PREFIX = "https://quickshare.google/qrcode#key="

    const val MAX_FRAME_SIZE_BYTES = 5 * 1024 * 1024
    const val DEFAULT_FILE_CHUNK_SIZE = 64 * 1024
    const val BWU_MIN_TOTAL_BYTES = 128 * 1024L

    private const val ENDPOINT_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    private val random = SecureRandom()

    fun generateEndpointId(): String {
        val chars = CharArray(ENDPOINT_ID_LENGTH)
        for (i in chars.indices) {
            chars[i] = ENDPOINT_ALPHABET[random.nextInt(ENDPOINT_ALPHABET.length)]
        }
        return String(chars)
    }

    fun generateFastInitServiceData(): ByteArray {
        val out = ByteArray(24)
        System.arraycopy(FAST_INIT_PREFIX, 0, out, 0, FAST_INIT_PREFIX.size)
        val salt = ByteArray(10)
        random.nextBytes(salt)
        System.arraycopy(salt, 0, out, FAST_INIT_PREFIX.size, salt.size)
        return out
    }

    fun isFastInitServiceData(data: ByteArray?): Boolean {
        if (data == null || data.size < 5) return false
        return data[0] == 0xFC.toByte() &&
                data[1] == 0x12.toByte() &&
                data[2] == 0x8E.toByte()
    }
}
