/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.protocol

object SafeFileNaming {
    private val UNSAFE_CHARS = Regex("[\\x00-\\x1F\\x7F<>:\"/\\\\|?*]")

    fun sanitizeFileName(rawName: String?, fallback: String = "QuickShare_file"): String {
        if (rawName.isNullOrBlank()) return fallback
        val leaf = rawName
            .replace('\\', '/')
            .substringAfterLast('/')
            .replace(UNSAFE_CHARS, "_")
            .trim()
            .trimStart('.')
            .trim()
        if (leaf.isEmpty() || leaf == "." || leaf == "..") return fallback
        return if (leaf.length <= 200) leaf else truncatePreservingExtension(leaf, 200)
    }

    fun sanitizeRelativeParentFolder(rawFolder: String?): String? {
        if (rawFolder.isNullOrBlank()) return null
        val segments = rawFolder
            .replace('\\', '/')
            .split('/')
            .map { it.replace(UNSAFE_CHARS, "_").trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." && !it.startsWith(".") }
        if (segments.isEmpty()) return null
        return segments.take(8).joinToString("/")
    }

    private fun truncatePreservingExtension(name: String, maxChars: Int): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || name.length - dot > 16) {
            return name.substring(0, maxChars)
        }
        val ext = name.substring(dot)
        val stemLen = (maxChars - ext.length).coerceAtLeast(1)
        return name.substring(0, stemLen) + ext
    }
}
