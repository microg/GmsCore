/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.protocol

object Base64UrlCodec {
    private val ENCODE_TABLE = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray()
    private val DECODE_TABLE = IntArray(128) { -1 }.apply {
        for (i in ENCODE_TABLE.indices) {
            this[ENCODE_TABLE[i].code] = i
        }
        this['+'.code] = 62
        this['/'.code] = 63
    }

    fun encodeNoPad(input: ByteArray): String {
        if (input.isEmpty()) return ""
        val sb = StringBuilder((input.size * 4 + 2) / 3)
        var i = 0
        while (i + 3 <= input.size) {
            val n = ((input[i].toInt() and 0xFF) shl 16) or
                    ((input[i + 1].toInt() and 0xFF) shl 8) or
                    (input[i + 2].toInt() and 0xFF)
            sb.append(ENCODE_TABLE[(n ushr 18) and 0x3F])
            sb.append(ENCODE_TABLE[(n ushr 12) and 0x3F])
            sb.append(ENCODE_TABLE[(n ushr 6) and 0x3F])
            sb.append(ENCODE_TABLE[n and 0x3F])
            i += 3
        }
        val rem = input.size - i
        if (rem == 1) {
            val n = (input[i].toInt() and 0xFF) shl 16
            sb.append(ENCODE_TABLE[(n ushr 18) and 0x3F])
            sb.append(ENCODE_TABLE[(n ushr 12) and 0x3F])
        } else if (rem == 2) {
            val n = ((input[i].toInt() and 0xFF) shl 16) or
                    ((input[i + 1].toInt() and 0xFF) shl 8)
            sb.append(ENCODE_TABLE[(n ushr 18) and 0x3F])
            sb.append(ENCODE_TABLE[(n ushr 12) and 0x3F])
            sb.append(ENCODE_TABLE[(n ushr 6) and 0x3F])
        }
        return sb.toString()
    }

    fun decode(encoded: String): ByteArray? {
        val cleaned = encoded.trim().trimEnd('=')
        if (cleaned.isEmpty()) return ByteArray(0)
        if (cleaned.length % 4 == 1) return null
        val outLen = (cleaned.length * 3) / 4
        val out = ByteArray(outLen)
        var outIdx = 0
        var i = 0
        while (i < cleaned.length) {
            val chunkLen = minOf(4, cleaned.length - i)
            var acc = 0
            for (j in 0 until chunkLen) {
                val c = cleaned[i + j].code
                if (c >= 128) return null
                val v = DECODE_TABLE[c]
                if (v < 0) return null
                acc = (acc shl 6) or v
            }
            when (chunkLen) {
                4 -> {
                    out[outIdx++] = ((acc ushr 16) and 0xFF).toByte()
                    out[outIdx++] = ((acc ushr 8) and 0xFF).toByte()
                    out[outIdx++] = (acc and 0xFF).toByte()
                }
                3 -> {
                    acc = acc shl 6
                    out[outIdx++] = ((acc ushr 16) and 0xFF).toByte()
                    out[outIdx++] = ((acc ushr 8) and 0xFF).toByte()
                }
                2 -> {
                    acc = acc shl 12
                    out[outIdx++] = ((acc ushr 16) and 0xFF).toByte()
                }
            }
            i += chunkLen
        }
        return if (outIdx == out.size) out else out.copyOf(outIdx)
    }
}
