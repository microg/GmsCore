/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing

import android.Manifest
import android.annotation.TargetApi
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import org.microg.gms.nearby.sharing.protocol.SafeFileNaming
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

/**
 * Safely creates, commits, or cleans up incoming file sinks on Android 4.4..15+.
 */
object StorageSaveHelper {

    sealed class IncomingSink {
        data class MediaStoreSink(
            val uri: Uri,
            val displayName: String,
            val mimeType: String
        ) : IncomingSink()

        data class FileSink(
            val file: File,
            val mimeType: String
        ) : IncomingSink()
    }

    fun openIncomingFile(
        context: Context,
        rawFileName: String,
        mimeType: String,
        useSystemDownloads: Boolean
    ): Pair<IncomingSink, OutputStream> {
        val safeName = SafeFileNaming.sanitizeLeafName(rawFileName, "received_file")
        val normalizedMime = mimeType.ifBlank { "application/octet-stream" }

        if (useSystemDownloads && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return openMediaStoreDownloadQ(context, safeName, normalizedMime)
        }

        val targetDir = resolveLegacyDownloadDir(context, useSystemDownloads)
        if (!targetDir.exists()) {
            targetDir.mkdirs()
        }
        val file = SafeFileNaming.resolveUniqueFile(targetDir, safeName)
        return IncomingSink.FileSink(file, normalizedMime) to FileOutputStream(file)
    }

    fun commitIncomingFile(context: Context, sink: IncomingSink) {
        when (sink) {
            is IncomingSink.MediaStoreSink -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.IS_PENDING, 0)
                    }
                    runCatching {
                        context.contentResolver.update(sink.uri, values, null, null)
                    }
                }
            }
            is IncomingSink.FileSink -> {
                runCatching {
                    MediaScannerConnection.scanFile(
                        context.applicationContext,
                        arrayOf(sink.file.absolutePath),
                        arrayOf(sink.mimeType),
                        null
                    )
                }
            }
        }
    }

    fun abortIncomingFile(context: Context, sink: IncomingSink) {
        when (sink) {
            is IncomingSink.MediaStoreSink -> {
                runCatching { context.contentResolver.delete(sink.uri, null, null) }
            }
            is IncomingSink.FileSink -> {
                runCatching { if (sink.file.exists()) sink.file.delete() }
            }
        }
    }

    @TargetApi(Build.VERSION_CODES.Q)
    private fun openMediaStoreDownloadQ(
        context: Context,
        safeName: String,
        mimeType: String
    ): Pair<IncomingSink, OutputStream> {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Quick Share")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Failed to create MediaStore download entry for $safeName")
        val stream = try {
            resolver.openOutputStream(uri)
                ?: throw IOException("Failed to open output stream for $uri")
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        return IncomingSink.MediaStoreSink(uri, safeName, mimeType) to stream
    }

    @Suppress("DEPRECATION")
    private fun resolveLegacyDownloadDir(context: Context, useSystemDownloads: Boolean): File {
        if (useSystemDownloads) {
            val hasWrite = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            if (hasWrite || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                val publicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (publicDir != null) {
                    return File(publicDir, "Quick Share")
                }
            }
        }
        val appDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "downloads")
        return File(appDir, "Quick Share")
    }
}
