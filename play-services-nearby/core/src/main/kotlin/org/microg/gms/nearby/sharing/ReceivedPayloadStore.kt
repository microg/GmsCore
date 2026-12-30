/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build.VERSION.SDK_INT
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import org.microg.gms.nearby.sharing.proto.FileMetadata
import org.microg.gms.nearby.sharing.proto.TextMetadata
import org.microg.gms.nearby.sharing.protocol.IncomingFileSink
import org.microg.gms.nearby.sharing.protocol.IncomingPayloadSinkFactory
import org.microg.gms.nearby.sharing.protocol.SafeFileNaming
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.Collections

class ReceivedPayloadStore(
    private val context: Context,
) : IncomingPayloadSinkFactory {

    private val savedUris = Collections.synchronizedList(ArrayList<Uri>())

    @Volatile
    var lastTextPayload: String? = null
        private set

    fun committedUris(): List<Uri> = synchronized(savedUris) { ArrayList(savedUris) }

    override fun createFileSink(metadata: FileMetadata): IncomingFileSink {
        val cleanName = SafeFileNaming.sanitizeFileName(metadata.name)
        val cleanSubFolder = SafeFileNaming.sanitizeRelativeParentFolder(metadata.parent_folder)
        val mimeType = metadata.mime_type?.takeIf { it.isNotBlank() } ?: "application/octet-stream"

        if (SDK_INT >= 29) {
            return createMediaStoreSinkApi29(cleanName, cleanSubFolder, mimeType)
        }
        return createLegacyFileSink(cleanName, cleanSubFolder)
    }

    override fun onTextReceived(metadata: TextMetadata, text: String) {
        lastTextPayload = text
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(metadata.text_title ?: "Quick Share", text))
        }
    }

    @RequiresApi(29)
    private fun createMediaStoreSinkApi29(
        cleanName: String,
        cleanSubFolder: String?,
        mimeType: String,
    ): IncomingFileSink {
        val resolver = context.contentResolver
        val relPath = buildString {
            append(Environment.DIRECTORY_DOWNLOADS)
            append("/QuickShare")
            if (!cleanSubFolder.isNullOrBlank()) {
                append('/')
                append(cleanSubFolder)
            }
        }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, cleanName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, relPath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("MediaStore.Downloads insert returned null for $cleanName")
        val stream = resolver.openOutputStream(itemUri)
            ?: run {
                runCatching { resolver.delete(itemUri, null, null) }
                throw IOException("Unable to open OutputStream for $itemUri")
            }

        return object : IncomingFileSink {
            override val outputStream: OutputStream = stream
            private var finished = false

            override fun commit() {
                if (finished) return
                finished = true
                runCatching { stream.flush() }
                runCatching { stream.close() }
                val publishValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(itemUri, publishValues, null, null)
                savedUris.add(itemUri)
            }

            override fun abort() {
                if (finished) return
                finished = true
                runCatching { stream.close() }
                runCatching { resolver.delete(itemUri, null, null) }
            }

            override fun close() {
                runCatching { stream.close() }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun createLegacyFileSink(
        cleanName: String,
        cleanSubFolder: String?,
    ): IncomingFileSink {
        val baseDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "QuickShare")
        val targetDir = if (!cleanSubFolder.isNullOrBlank()) {
            File(File(baseDownloads, "QuickShare"), cleanSubFolder)
        } else {
            File(baseDownloads, "QuickShare")
        }
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw IOException("Unable to create download directory: ${targetDir.absolutePath}")
        }
        val tempFile = File(targetDir, ".pending_${System.nanoTime()}_$cleanName")
        val finalFile = deduplicateFile(targetDir, cleanName)
        val fos = FileOutputStream(tempFile)

        return object : IncomingFileSink {
            override val outputStream: OutputStream = fos
            private var finished = false

            override fun commit() {
                if (finished) return
                finished = true
                runCatching { fos.flush() }
                runCatching { fos.close() }
                if (!tempFile.renameTo(finalFile)) {
                    tempFile.copyTo(finalFile, overwrite = true)
                    runCatching { tempFile.delete() }
                }
                savedUris.add(Uri.fromFile(finalFile))
            }

            override fun abort() {
                if (finished) return
                finished = true
                runCatching { fos.close() }
                runCatching { tempFile.delete() }
            }

            override fun close() {
                runCatching { fos.close() }
            }
        }
    }

    private fun deduplicateFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "$stem ($counter)$ext")
            counter++
        }
        return candidate
    }

    companion object {
        fun openReceivedTarget(context: Context, uris: List<Uri>, textPayload: String?): Boolean {
            if (!textPayload.isNullOrBlank() &&
                (textPayload.startsWith("http://") || textPayload.startsWith("https://"))
            ) {
                val viewUrl = Intent(Intent.ACTION_VIEW, Uri.parse(textPayload.trim())).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (runCatching { context.startActivity(viewUrl) }.isSuccess) return true
            }
            val firstUri = uris.firstOrNull()
            if (firstUri != null) {
                val mime = context.contentResolver.getType(firstUri) ?: "*/*"
                val viewFile = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(firstUri, mime)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                if (runCatching { context.startActivity(viewFile) }.isSuccess) return true
            }
            val openDownloads = Intent(Intent.ACTION_VIEW).apply {
                type = "*/*"
                action = android.app.DownloadManager.ACTION_VIEW_DOWNLOADS
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return runCatching { context.startActivity(openDownloads) }.isSuccess
        }
    }
}
