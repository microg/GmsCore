/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.protocol

/**
 * Quick Share endpoint-info codec, clean-room from public protocol docs.
 * Layout: flags byte | 16-byte id | 1-byte name length | UTF-8 name.
 * Flags: version bits 0-2, visibility bit 3 (1 = hidden), device type bits 4-6.
 */
data class EndpointInfo(
    val version: Int,
    val hidden: Boolean,
    val deviceType: Int,
    val id: ByteArray,
    val name: String
) {
    fun encode(): ByteArray {
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        require(id.size == 16) { "endpoint id must be 16 bytes" }
        require(nameBytes.size <= 255) { "name too long" }
        val flags = (version and 7) or (if (hidden) 8 else 0) or ((deviceType and 7) shl 4)
        return byteArrayOf(flags.toByte()) + id + byteArrayOf(nameBytes.size.toByte()) + nameBytes
    }

    override fun equals(other: Any?): Boolean =
        other is EndpointInfo && version == other.version && hidden == other.hidden &&
            deviceType == other.deviceType && id.contentEquals(other.id) && name == other.name

    override fun hashCode(): Int =
        listOf(version, hidden, deviceType, name).hashCode() * 31 + id.contentHashCode()

    companion object {
        fun decode(data: ByteArray): EndpointInfo {
            require(data.size >= 18) { "endpoint info too short" }
            val flags = data[0].toInt() and 0xFF
            val nameLen = data[17].toInt() and 0xFF
            require(data.size >= 18 + nameLen) { "truncated name" }
            return EndpointInfo(
                version = flags and 7,
                hidden = flags and 8 != 0,
                deviceType = (flags shr 4) and 7,
                id = data.copyOfRange(1, 17),
                name = String(data, 18, nameLen, Charsets.UTF_8)
            )
        }
    }
}

/** mDNS instance name: 0x23 + 4-char endpoint id + service hash FC9F5E + 00 00, base64url. */
object MdnsInstance {
    fun instanceName(endpointId: String): String {
        require(endpointId.length == 4) { "endpoint id must be 4 chars" }
        val raw = byteArrayOf(0x23) + endpointId.toByteArray(Charsets.US_ASCII) +
            byteArrayOf(0xFC.toByte(), 0x9F.toByte(), 0x5E, 0, 0)
        return base64UrlNoPadding(raw)
    }

    const val SERVICE_TYPE = "_FC9F5ED42C8A._tcp.local."

    // Pure-Kotlin base64url (no padding): java.util.Base64 needs API 26 and
    // android.util.Base64 is not available in JVM unit tests.
    private const val ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    private fun base64UrlNoPadding(data: ByteArray): String {
        val out = StringBuilder((data.size + 2) / 3 * 4)
        var i = 0
        while (i + 3 <= data.size) {
            val n = ((data[i].toInt() and 0xFF) shl 16) or
                ((data[i + 1].toInt() and 0xFF) shl 8) or (data[i + 2].toInt() and 0xFF)
            out.append(ALPHABET[n shr 18 and 63]).append(ALPHABET[n shr 12 and 63])
                .append(ALPHABET[n shr 6 and 63]).append(ALPHABET[n and 63])
            i += 3
        }
        when (data.size - i) {
            1 -> {
                val n = (data[i].toInt() and 0xFF) shl 16
                out.append(ALPHABET[n shr 18 and 63]).append(ALPHABET[n shr 12 and 63])
            }
            2 -> {
                val n = ((data[i].toInt() and 0xFF) shl 16) or
                    ((data[i + 1].toInt() and 0xFF) shl 8)
                out.append(ALPHABET[n shr 18 and 63]).append(ALPHABET[n shr 12 and 63])
                    .append(ALPHABET[n shr 6 and 63])
            }
        }
        return out.toString()
    }
}

/** TCP framing: 4-byte big-endian length prefix + payload (OfflineFrame bytes). */
object FrameCodec {
    fun frame(payload: ByteArray): ByteArray {
        val n = payload.size
        return byteArrayOf(
            (n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()
        ) + payload
    }

    /** Returns payload and bytes consumed, or null if the buffer holds no full frame yet. */
    fun deframe(buffer: ByteArray, offset: Int = 0): Pair<ByteArray, Int>? {
        if (buffer.size - offset < 4) return null
        val n = ((buffer[offset].toInt() and 0xFF) shl 24) or
            ((buffer[offset + 1].toInt() and 0xFF) shl 16) or
            ((buffer[offset + 2].toInt() and 0xFF) shl 8) or
            (buffer[offset + 3].toInt() and 0xFF)
        require(n >= 0) { "negative frame length" }
        if (buffer.size - offset < 4 + n) return null
        return buffer.copyOfRange(offset + 4, offset + 4 + n) to (4 + n)
    }
}
