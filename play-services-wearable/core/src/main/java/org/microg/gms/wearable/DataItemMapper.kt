/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable

/**
 * Pure mapper layer for Wearable DataApi items (stage 1 of WearOS, #2843).
 *
 * No Android, pairing or transport dependencies: path validation/normalisation
 * and asset reference mapping only, so it can be unit tested on the JVM and
 * reused by the service layer later.
 */
object DataItemMapper {

    /** DataApi paths must start with `/`, be non-empty and contain no `//`. */
    fun isValidPath(path: String): Boolean {
        if (path.isEmpty() || path[0] != '/') return false
        if (path.contains("//")) return false
        if (path.length > 1 && path.endsWith("/")) return false
        return path.none { it == ' ' || it == '?' || it == '#' }
    }

    /** Normalise: ensure leading `/`, collapse repeated `/`, strip trailing `/`. */
    fun normalisePath(path: String): String {
        var p = path.trim()
        if (!p.startsWith("/")) p = "/$p"
        while (p.contains("//")) p = p.replace("//", "/")
        if (p.length > 1 && p.endsWith("/")) p = p.dropLast(1)
        return p
    }

    /** Parent path, or null for the root. */
    fun parentPath(path: String): String? {
        val p = normalisePath(path)
        if (p == "/") return null
        val idx = p.lastIndexOf('/')
        return if (idx <= 0) "/" else p.substring(0, idx)
    }

    /** True when [path] is [prefix] itself or nested under it. */
    fun isUnderPrefix(path: String, prefix: String): Boolean {
        val p = normalisePath(path)
        val pre = normalisePath(prefix)
        return p == pre || p.startsWith("$pre/")
    }
}

/** Reference to a DataApi asset: content digest plus size. */
data class AssetRef(
    val digest: String,
    val sizeBytes: Long,
) {
    init {
        require(digest.isNotBlank()) { "asset digest must not be blank" }
        require(sizeBytes >= 0) { "asset size must not be negative" }
    }
}

/** Mapped DataApi item: normalised path, optional payload, asset refs by key. */
data class MappedDataItem(
    val path: String,
    val data: ByteArray?,
    val assets: Map<String, AssetRef>,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MappedDataItem) return false
        if (path != other.path || assets != other.assets) return false
        return when {
            data == null && other.data == null -> true
            data == null || other.data == null -> false
            else -> data.contentEquals(other.data)
        }
    }

    override fun hashCode(): Int {
        var result = path.hashCode()
        result = 31 * result + (data?.contentHashCode() ?: 0)
        result = 31 * result + assets.hashCode()
        return result
    }

    companion object {
        /** Build from raw service values; returns null on an invalid path. */
        fun create(path: String, data: ByteArray?, assets: Map<String, AssetRef>): MappedDataItem? {
            val normalised = DataItemMapper.normalisePath(path)
            if (!DataItemMapper.isValidPath(normalised)) return null
            return MappedDataItem(normalised, data, assets.toMap())
        }
    }
}
