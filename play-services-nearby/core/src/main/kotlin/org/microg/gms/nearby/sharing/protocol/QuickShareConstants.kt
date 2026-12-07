/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.protocol

import java.security.MessageDigest

object QuickShareConstants {
    const val TAG = "QuickShare"

    const val MDNS_SERVICE_TYPE = "_FC9F5ED42C8A._tcp."
    const val SERVICE_ID = "NearbySharing"
    val SERVICE_ID_HASH = byteArrayOf(0xFC.toByte(), 0x9F.toByte(), 0x5E.toByte())
    const val PCP_BYTE: Byte = 0x23

    const val MAX_FRAME_LENGTH = 5 * 1024 * 1024
    const val CHUNK_SIZE = 64 * 1024
    const val MAX_INTRODUCTION_ATTACHMENTS = 1000
    const val MAX_TOTAL_RECEIVE_BYTES = 32L * 1024 * 1024 * 1024
    const val KEEP_ALIVE_INTERVAL_MS = 10_000L

    // 16-bit BLE Service UUID 0xFE2C (Google Nearby / Fast Initiation)
    const val FAST_INIT_UUID_16 = 0xFE2C
    const val FAST_INIT_UUID_STRING = "0000fe2c-0000-1000-8000-00805f9b34fb"
    val FAST_INIT_MODEL_ID = byteArrayOf(0xFC.toByte(), 0x12.toByte(), 0x8E.toByte())

    const val QR_CODE_URL_PREFIX = "https://quickshare.google/qrcode#key="

    val D2D_SALT: ByteArray by lazy {
        MessageDigest.getInstance("SHA-256").digest("D2D".toByteArray(Charsets.UTF_8))
    }

    val SECURE_MESSAGE_SALT: ByteArray by lazy {
        MessageDigest.getInstance("SHA-256").digest("SecureMessage".toByteArray(Charsets.UTF_8))
    }
}
