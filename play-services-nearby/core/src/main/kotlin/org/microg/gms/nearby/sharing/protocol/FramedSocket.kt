/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.protocol

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Length-prefixed binary framing used by Nearby Connections over TCP and stream transports.
 * Each message is preceded by a 4-byte unsigned big-endian length capped at 5 MiB.
 */
object FramedSocket {
    fun readFrame(
        input: InputStream,
        maxLength: Int = QuickShareConstants.MAX_FRAME_LENGTH
    ): ByteArray? {
        val header = ByteArray(4)
        var headerRead = 0
        while (headerRead < 4) {
            val read = input.read(header, headerRead, 4 - headerRead)
            if (read == -1) {
                if (headerRead == 0) return null
                throw EOFException("Truncated 4-byte frame header after $headerRead bytes")
            }
            headerRead += read
        }

        val length = ((header[0].toInt() and 0xFF) shl 24) or
            ((header[1].toInt() and 0xFF) shl 16) or
            ((header[2].toInt() and 0xFF) shl 8) or
            (header[3].toInt() and 0xFF)

        if (length < 0 || length > maxLength) {
            throw IOException("Invalid frame length $length (max $maxLength)")
        }
        if (length == 0) return ByteArray(0)

        val payload = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(payload, offset, length - offset)
            if (read == -1) {
                throw EOFException("Truncated frame payload: expected $length bytes, got $offset")
            }
            offset += read
        }
        return payload
    }

    fun writeFrame(
        output: OutputStream,
        data: ByteArray,
        maxLength: Int = QuickShareConstants.MAX_FRAME_LENGTH
    ) {
        if (data.size > maxLength) {
            throw IOException("Frame size ${data.size} exceeds max $maxLength")
        }
        val length = data.size
        val header = byteArrayOf(
            ((length ushr 24) and 0xFF).toByte(),
            ((length ushr 16) and 0xFF).toByte(),
            ((length ushr 8) and 0xFF).toByte(),
            (length and 0xFF).toByte()
        )
        synchronized(output) {
            output.write(header)
            if (data.isNotEmpty()) {
                output.write(data)
            }
            output.flush()
        }
    }
}
