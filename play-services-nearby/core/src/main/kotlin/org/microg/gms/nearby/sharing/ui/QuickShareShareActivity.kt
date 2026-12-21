/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.sharing.Attachment
import com.google.android.gms.nearby.sharing.DeviceType
import com.google.android.gms.nearby.sharing.FileAttachment
import com.google.android.gms.nearby.sharing.ShareTarget
import com.google.android.gms.nearby.sharing.ShareTargetDiscoveredCallback
import com.google.android.gms.nearby.sharing.SharingClient
import com.google.android.gms.nearby.sharing.TextAttachment
import com.google.android.gms.nearby.sharing.TransferMetadata
import com.google.android.gms.nearby.sharing.TransferUpdateCallback
import org.microg.gms.nearby.SharingClientImpl
import org.microg.gms.nearby.core.R

/**
 * Android Sharesheet activity for sending files, images, and text snippets over Quick Share.
 */
class QuickShareShareActivity : AppCompatActivity() {

    private lateinit var sharingClient: SharingClient
    private lateinit var summaryView: TextView
    private lateinit var statusView: TextView
    private lateinit var pinView: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var targetsList: ListView
    private lateinit var adapter: TargetAdapter

    private val discoveredTargets = ArrayList<ShareTarget>()
    private var attachments: List<Attachment> = emptyList()
    private var activeTarget: ShareTarget? = null

    private val transferCallback = TransferUpdateCallback { shareTarget, metadata ->
        if (activeTarget != null && activeTarget?.id != shareTarget.id) return@TransferUpdateCallback
        metadata.token?.takeIf { it.isNotBlank() }?.let { pin ->
            pinView.text = getString(R.string.quick_share_pin_label, pin)
            pinView.visibility = View.VISIBLE
        }
        when (metadata.status) {
            TransferMetadata.Status.CONNECTING -> {
                statusView.text = getString(R.string.quick_share_status_connecting, shareTarget.deviceName)
                progressBar.visibility = View.VISIBLE
                progressBar.isIndeterminate = true
            }
            TransferMetadata.Status.AWAITING_REMOTE_ACCEPTANCE -> {
                statusView.text = getString(R.string.quick_share_status_waiting_accept, shareTarget.deviceName)
                progressBar.visibility = View.VISIBLE
                progressBar.isIndeterminate = true
            }
            TransferMetadata.Status.IN_PROGRESS -> {
                statusView.text = getString(R.string.quick_share_status_sending, shareTarget.deviceName)
                progressBar.visibility = View.VISIBLE
                progressBar.isIndeterminate = false
                progressBar.progress = metadata.progress.toInt().coerceIn(0, 100)
            }
            TransferMetadata.Status.COMPLETE -> {
                statusView.text = getString(R.string.quick_share_status_sent, shareTarget.deviceName)
                progressBar.visibility = View.GONE
                Toast.makeText(this, getString(R.string.quick_share_status_sent, shareTarget.deviceName), Toast.LENGTH_SHORT).show()
                activeTarget = null
                finish()
            }
            TransferMetadata.Status.REJECTED -> {
                statusView.text = getString(R.string.quick_share_status_rejected, shareTarget.deviceName)
                progressBar.visibility = View.GONE
                activeTarget = null
            }
            TransferMetadata.Status.NOT_ENOUGH_SPACE -> {
                statusView.text = getString(R.string.quick_share_status_no_space)
                progressBar.visibility = View.GONE
                activeTarget = null
            }
            TransferMetadata.Status.CANCELLED -> {
                statusView.text = getString(R.string.quick_share_status_cancelled)
                progressBar.visibility = View.GONE
                activeTarget = null
            }
            TransferMetadata.Status.TIMED_OUT -> {
                statusView.text = getString(R.string.quick_share_status_timed_out)
                progressBar.visibility = View.GONE
                activeTarget = null
            }
            else -> {
                if (metadata.isFinalStatus) {
                    statusView.text = getString(R.string.quick_share_status_failed)
                    progressBar.visibility = View.GONE
                    activeTarget = null
                }
            }
        }
    }

    private val discoveryCallback = object : ShareTargetDiscoveredCallback() {
        override fun onShareTargetDiscovered(shareTarget: ShareTarget) {
            val idx = discoveredTargets.indexOfFirst { it.id == shareTarget.id }
            if (idx >= 0) {
                discoveredTargets[idx] = shareTarget
            } else {
                discoveredTargets.add(shareTarget)
            }
            adapter.notifyDataSetChanged()
            if (activeTarget == null) {
                statusView.text = getString(R.string.quick_share_select_device)
            }
        }

        override fun onShareTargetUpdated(shareTarget: ShareTarget) {
            onShareTargetDiscovered(shareTarget)
        }

        override fun onShareTargetLost(shareTarget: ShareTarget) {
            discoveredTargets.removeAll { it.id == shareTarget.id }
            adapter.notifyDataSetChanged()
            if (discoveredTargets.isEmpty() && activeTarget == null) {
                statusView.text = getString(R.string.quick_share_looking_for_devices)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.quick_share_share_activity)

        summaryView = findViewById(R.id.share_payload_summary)
        statusView = findViewById(R.id.share_status_text)
        pinView = findViewById(R.id.share_pin_text)
        progressBar = findViewById(R.id.share_progress)
        targetsList = findViewById(R.id.share_targets_list)

        attachments = extractAttachments(intent)
        if (attachments.isEmpty()) {
            Toast.makeText(this, R.string.quick_share_nothing_to_share, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        summaryView.text = summarizeAttachments(attachments)

        adapter = TargetAdapter()
        targetsList.adapter = adapter
        targetsList.setOnItemClickListener { _, _, position, _ ->
            if (activeTarget != null) return@setOnItemClickListener
            val target = discoveredTargets.getOrNull(position) ?: return@setOnItemClickListener
            activeTarget = target
            pinView.visibility = View.GONE
            statusView.text = getString(R.string.quick_share_status_connecting, target.deviceName)
            sharingClient.sendPayload(target, attachments)
        }

        findViewById<Button>(R.id.share_qr_button).setOnClickListener { showQrInputDialog() }
        findViewById<Button>(R.id.share_cancel_button).setOnClickListener {
            activeTarget?.let { sharingClient.cancel(it) }
            finish()
        }

        sharingClient = Nearby.getSharingClient(this)
    }

    override fun onStart() {
        super.onStart()
        sharingClient.registerSendSurface(transferCallback, discoveryCallback, SharingClient.ACTIVITY_SHARE)
    }

    override fun onStop() {
        sharingClient.unregisterSendSurface(transferCallback)
        super.onStop()
    }

    private fun showQrInputDialog() {
        val input = EditText(this).apply {
            hint = "https://quickshare.google/qrcode#key=..."
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.quick_share_pair_qr_link)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val raw = input.text?.toString()?.trim().orEmpty()
                (sharingClient as? SharingClientImpl)?.setScannedQrCodeUrl(raw)
                    ?.addOnSuccessListener {
                        Toast.makeText(this, R.string.quick_share_qr_paired, Toast.LENGTH_SHORT).show()
                    }
                    ?.addOnFailureListener {
                        Toast.makeText(this, R.string.quick_share_qr_invalid, Toast.LENGTH_SHORT).show()
                    }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    @Suppress("DEPRECATION")
    private fun extractAttachments(shareIntent: Intent?): List<Attachment> {
        if (shareIntent == null) return emptyList()
        val list = ArrayList<Attachment>()
        val action = shareIntent.action
        if (action == Intent.ACTION_SEND) {
            val streamUri = getParcelableExtraCompat<Uri>(shareIntent, Intent.EXTRA_STREAM)
            if (streamUri != null) {
                list.add(buildFileAttachment(streamUri, shareIntent.type))
            } else {
                val text = shareIntent.getStringExtra(Intent.EXTRA_TEXT)
                if (!text.isNullOrEmpty()) {
                    val isUrl = text.startsWith("http://") || text.startsWith("https://")
                    list.add(
                        TextAttachment.Builder(text)
                            .setType(if (isUrl) TextAttachment.Type.URL else TextAttachment.Type.TEXT)
                            .setTextTitle(shareIntent.getStringExtra(Intent.EXTRA_SUBJECT) ?: "Text")
                            .build()
                    )
                }
            }
        } else if (action == Intent.ACTION_SEND_MULTIPLE) {
            val uris = getParcelableArrayListExtraCompat<Uri>(shareIntent, Intent.EXTRA_STREAM)
            if (uris != null) {
                for (uri in uris) {
                    list.add(buildFileAttachment(uri, shareIntent.type))
                }
            }
        }
        return list
    }

    private fun buildFileAttachment(uri: Uri, fallbackMime: String?): FileAttachment {
        var name = uri.lastPathSegment ?: "shared_file"
        var size = 0L
        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) {
                    cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                }
                if (sizeIdx >= 0) {
                    size = cursor.getLong(sizeIdx)
                }
            }
        }
        val mime = contentResolver.getType(uri) ?: fallbackMime ?: "application/octet-stream"
        return FileAttachment.Builder(uri)
            .setFileName(name)
            .setMimeType(mime)
            .setSize(size)
            .build()
    }

    private fun summarizeAttachments(items: List<Attachment>): String {
        return when {
            items.size == 1 && items[0] is FileAttachment -> (items[0] as FileAttachment).fileName
            items.size == 1 && items[0] is TextAttachment -> (items[0] as TextAttachment).textBody.take(80)
            else -> getString(R.string.quick_share_items_count, items.size)
        }
    }

    @Suppress("DEPRECATION")
    private inline fun <reified T : android.os.Parcelable> getParcelableExtraCompat(intent: Intent, name: String): T? {
        return if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(name, T::class.java)
        } else {
            intent.getParcelableExtra(name)
        }
    }

    @Suppress("DEPRECATION")
    private inline fun <reified T : android.os.Parcelable> getParcelableArrayListExtraCompat(intent: Intent, name: String): ArrayList<T>? {
        return if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableArrayListExtra(name, T::class.java)
        } else {
            intent.getParcelableArrayListExtra(name)
        }
    }

    private inner class TargetAdapter : BaseAdapter() {
        override fun getCount(): Int = discoveredTargets.size
        override fun getItem(position: Int): ShareTarget = discoveredTargets[position]
        override fun getItemId(position: Int): Long = discoveredTargets[position].id

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(parent.context)
                .inflate(R.layout.quick_share_target_item, parent, false)
            val target = getItem(position)
            view.findViewById<TextView>(R.id.target_name).text = target.deviceName
            val typeLabel = when (target.deviceType) {
                DeviceType.TABLET -> getString(R.string.quick_share_device_tablet)
                DeviceType.LAPTOP -> getString(R.string.quick_share_device_laptop)
                else -> getString(R.string.quick_share_device_phone)
            }
            view.findViewById<TextView>(R.id.target_subtitle).text =
                if (target.isKnown) "$typeLabel • QR" else typeLabel
            val iconRes = when (target.deviceType) {
                DeviceType.TABLET -> R.drawable.ic_device_tablet
                DeviceType.LAPTOP -> R.drawable.ic_device_laptop
                else -> R.drawable.ic_device_phone
            }
            view.findViewById<ImageView>(R.id.target_icon).setImageResource(iconRes)
            return view
        }
    }
}
