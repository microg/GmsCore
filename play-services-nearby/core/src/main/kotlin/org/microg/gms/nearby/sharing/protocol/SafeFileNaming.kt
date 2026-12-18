/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.protocol

import java.io.File

/**
 * Sanitizes sender-provided file names to prevent directory traversal, reserved names,
 * control character injection, and overlong UTF-8 segments.
 */
object SafeFileNaming {
    private const val MAX_FILENAME_UTF8_BYTES = 200
    private val WINDOWS_RESERVED_NAMES = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
    )
    private val FORBIDDEN_CHARS = setOf('/', '\\', '\u0000', ':', '*', '?', '"', '<', '>', '|')

    fun sanitizeLeafName(rawName: String?, fallbackBase: String = "received_file"): String {
        val raw = rawName.orEmpty().trim()
        // Take the last path component regardless of Windows or POSIX separators.
        val lastSeparator = maxOf(raw.lastIndexOf('/'), raw.lastIndexOf('\\'))
        var leaf = if (lastSeparator >= 0) raw.substring(lastSeparator + 1) else raw

        // Replace control chars and OS-reserved filename symbols.
        val cleaned = StringBuilder(leaf.length)
        for (ch in leaf) {
            if (ch.code < 0x20 || ch.code == 0x7F || ch in FORBIDDEN_CHARS) {
                cleaned.append('_')
            } else {
                cleaned.append(ch)
            }
        }
        leaf = cleaned.toString().trim().trimEnd('.', ' ')

        if (leaf.isEmpty() || leaf == "." || leaf == ".." || leaf.all { it == '_' || it == '.' }) {
            leaf = fallbackBase
        }

        val dotIndex = leaf.lastIndexOf('.')
        val rawStem = if (dotIndex > 0) leaf.substring(0, dotIndex) else leaf
        val rawExt = if (dotIndex > 0) leaf.substring(dotIndex) else ""

        val safeStem = if (rawStem.uppercase() in WINDOWS_RESERVED_NAMES) "_$rawStem" else rawStem
        return truncateUtf8PreservingExtension(safeStem, rawExt, MAX_FILENAME_UTF8_BYTES, fallbackBase)
    }

    fun resolveUniqueFile(directory: File, rawName: String?, fallbackBase: String = "received_file"): File {
        val sanitized = sanitizeLeafName(rawName, fallbackBase)
        val dotIndex = sanitized.lastIndexOf('.')
        val stem = if (dotIndex > 0) sanitized.substring(0, dotIndex) else sanitized
        val ext = if (dotIndex > 0) sanitized.substring(dotIndex) else ""

        var candidate = File(directory, sanitized)
        var counter = 1
        while (candidate.exists()) {
            val suffix = " ($counter)"
            val candidateName = truncateUtf8PreservingExtension(
                stem + suffix,
                ext,
                MAX_FILENAME_UTF8_BYTES,
                fallbackBase + suffix
            )
            candidate = File(directory, candidateName)
            counter++
        }
        return candidate
    }

    private fun truncateUtf8PreservingExtension(
        stem: String,
        ext: String,
        maxBytes: Int,
        fallbackBase: String
    ): String {
        val extBytes = ext.toByteArray(Charsets.UTF_8)
        val usableExt = if (extBytes.size <= maxBytes / 2) ext else ""
        val maxStemBytes = maxBytes - usableExt.toByteArray(Charsets.UTF_8).size
        val truncatedStem = truncateUtf8(stem, maxStemBytes).ifEmpty {
            truncateUtf8(fallbackBase, maxStemBytes)
        }
        return truncatedStem + usableExt
    }

    fun truncateUtf8(text: String, maxBytes: Int): String {
        if (maxBytes <= 0) return ""
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return text

        var endIndex = text.length
        while (endIndex > 0 && text.substring(0, endIndex).toByteArray(Charsets.UTF_8).size > maxBytes) {
            endIndex--
            if (endIndex > 0 && Character.isHighSurrogate(text[endIndex - 1])) {
                endIndex--
            }
        }
        return text.substring(0, endIndex)
    }
}
