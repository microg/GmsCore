/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import org.microg.gms.nearby.sharing.protocol.OutgoingFilePayload
import org.microg.gms.nearby.sharing.protocol.OutgoingTextPayload
import org.microg.gms.nearby.sharing.protocol.SafeFileNaming
import java.io.IOException
import java.security.SecureRandom

data class ParsedOutgoingShare(
    val files: List<OutgoingFilePayload>,
    val texts: List<OutgoingTextPayload>,
) {
    val isEmpty: Boolean
        get() = files.isEmpty() && texts.isEmpty()

    val totalBytes: Long
        get() = files.sumOf { it.sizeBytes.coerceAtLeast(0L) } +
                texts.sumOf { it.utf8Bytes.size.toLong() }

    fun summaryLabel(): String {
        val parts = ArrayList<String>(2)
        if (files.size == 1) {
            parts.add(files[0].fileName)
        } else if (files.size > 1) {
            parts.add("${files.size} files")
        }
        if (texts.isNotEmpty() && files.isEmpty()) {
            parts.add(texts[0].title)
        }
        return if (parts.isEmpty()) "Nothing selected" else parts.joinToString(" • ")
    }
}

object ShareIntentParser {
    private val random = SecureRandom()

    fun parse(context: Context, intent: Intent?): ParsedOutgoingShare {
        if (intent == null) return ParsedOutgoingShare(emptyList(), emptyList())
        val resolver = context.contentResolver
        val uris = LinkedHashSet<Uri>()

        when (intent.action) {
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val streamUri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (streamUri != null) uris.add(streamUri)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val list = intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                if (list != null) uris.addAll(list.filterNotNull())
            }
        }

        val clip = intent.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { uris.add(it) }
            }
        }

        val files = ArrayList<OutgoingFilePayload>()
        for (uri in uris) {
            val meta = queryUriMetadata(context, uri, intent.type) ?: continue
            files.add(
                OutgoingFilePayload(
                    payloadId = nextPositiveId(),
                    fileName = meta.displayName,
                    mimeType = meta.mimeType,
                    sizeBytes = meta.sizeBytes,
                    openStream = {
                        resolver.openInputStream(uri)
                            ?: throw IOException("Unable to open InputStream for $uri")
                    }
                )
            )
        }

        val texts = ArrayList<OutgoingTextPayload>()
        val extraText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim()
        if (!extraText.isNullOrEmpty() && files.isEmpty()) {
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.takeIf { it.isNotBlank() }
                ?: extraText.lineSequence().firstOrNull()?.take(48)
                ?: "Shared text"
            texts.add(
                OutgoingTextPayload(
                    payloadId = nextPositiveId(),
                    title = subject,
                    text = extraText,
                )
            )
        }

        return ParsedOutgoingShare(files = files, texts = texts)
    }

    private data class UriMeta(
        val displayName: String,
        val mimeType: String,
        val sizeBytes: Long,
    )

    private fun queryUriMetadata(context: Context, uri: Uri, fallbackMime: String?): UriMeta? {
        val resolver = context.contentResolver
        var name: String? = null
        var size = -1L

        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                            name = cursor.getString(nameIdx)
                        }
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            size = cursor.getLong(sizeIdx)
                        }
                    }
                }
        }

        if (size < 0L) {
            size = runCatching {
                resolver.openAssetFileDescriptor(uri, "r")?.use { afd -> afd.length } ?: -1L
            }.getOrDefault(-1L)
        }
        if (size < 0L) {
            // Measure stream if provider omits length so PayloadHeader.total_size is exact
            size = runCatching {
                resolver.openInputStream(uri)?.use { input ->
                    val buf = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        total += r
                    }
                    total
                } ?: -1L
            }.getOrDefault(-1L)
        }
        if (size < 0L) return null

        val mime = resolver.getType(uri)
            ?: fallbackMime?.takeIf { it != "*/*" }
            ?: "application/octet-stream"
        val cleanName = SafeFileNaming.sanitizeFileName(name ?: uri.lastPathSegment ?: "shared_file")
        return UriMeta(cleanName, mime, size)
    }

    private fun nextPositiveId(): Long {
        var v = random.nextLong()
        if (v == Long.MIN_VALUE) v = 1L
        return kotlin.math.abs(v).coerceAtLeast(1L)
    }
}
