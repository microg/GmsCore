/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.ui

import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.sharing.ShareTarget
import com.google.android.gms.nearby.sharing.ShareTargetDiscoveredCallback
import com.google.android.gms.nearby.sharing.SharingClient
import com.google.android.gms.nearby.sharing.TransferMetadata
import com.google.android.gms.nearby.sharing.TransferUpdateCallback
import org.microg.gms.nearby.core.R
import org.microg.gms.nearby.sharing.ShareIntentParser
import org.microg.gms.nearby.sharing.transport.QuickSharePermissions

class QuickShareSendActivity : AppCompatActivity() {

    private lateinit var sharingClient: SharingClient
    private lateinit var payloadSummaryView: TextView
    private lateinit var statusView: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var deviceListView: ListView
    private lateinit var qrInputView: EditText
    private lateinit var applyQrButton: Button
    private lateinit var actionButton: Button

    private val targets = ArrayList<ShareTarget>()
    private lateinit var listAdapter: ArrayAdapter<String>
    private var activeTarget: ShareTarget? = null
    private var surfaceRegistered = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        startDiscoverySurface()
    }

    private val discoveryCallback = object : ShareTargetDiscoveredCallback {
        override fun onShareTargetDiscovered(target: ShareTarget) {
            val idx = targets.indexOfFirst { it.endpointId == target.endpointId }
            if (idx >= 0) targets[idx] = target else targets.add(target)
            refreshTargetList()
        }

        override fun onShareTargetUpdated(target: ShareTarget) {
            val idx = targets.indexOfFirst { it.endpointId == target.endpointId }
            if (idx >= 0) targets[idx] = target else targets.add(target)
            refreshTargetList()
        }

        override fun onShareTargetLost(target: ShareTarget) {
            targets.removeAll { it.endpointId == target.endpointId }
            refreshTargetList()
        }
    }

    private val transferCallback = TransferUpdateCallback { target, metadata ->
        activeTarget = target
        val pinSuffix = metadata.token?.let { " • PIN $it" }.orEmpty()
        val mediumSuffix = metadata.upgradedMedium?.let { " ($it)" }.orEmpty()
        when (metadata.status) {
            TransferMetadata.STATUS_CONNECTING -> {
                progressBar.isIndeterminate = true
                progressBar.visibility = View.VISIBLE
                statusView.text = "Connecting to ${target.deviceName}…"
            }
            TransferMetadata.STATUS_AWAITING_REMOTE_ACCEPTANCE -> {
                progressBar.isIndeterminate = true
                progressBar.visibility = View.VISIBLE
                statusView.text = "Waiting for ${target.deviceName} to accept$pinSuffix"
            }
            TransferMetadata.STATUS_IN_PROGRESS -> {
                progressBar.isIndeterminate = false
                progressBar.max = 100
                progressBar.progress = metadata.progress.toInt()
                progressBar.visibility = View.VISIBLE
                statusView.text = "Sending to ${target.deviceName}: ${metadata.progress.toInt()}%$mediumSuffix"
            }
            TransferMetadata.STATUS_COMPLETE -> {
                progressBar.isIndeterminate = false
                progressBar.progress = 100
                statusView.text = "Sent to ${target.deviceName}$mediumSuffix"
                actionButton.setText(R.string.quick_share_send_done)
                activeTarget = null
            }
            TransferMetadata.STATUS_REJECTED -> {
                progressBar.visibility = View.GONE
                statusView.text = "${target.deviceName} declined the transfer"
                activeTarget = null
            }
            TransferMetadata.STATUS_CANCELLED -> {
                progressBar.visibility = View.GONE
                statusView.text = "Transfer cancelled"
                activeTarget = null
            }
            else -> if (metadata.isFinalStatus) {
                progressBar.visibility = View.GONE
                statusView.text = getString(R.string.quick_share_receive_failed)
                activeTarget = null
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.quick_share_send_activity)

        sharingClient = Nearby.getSharingClient(this)
        payloadSummaryView = findViewById(R.id.quick_share_payload_summary)
        statusView = findViewById(R.id.quick_share_send_status)
        progressBar = findViewById(R.id.quick_share_send_progress)
        deviceListView = findViewById(R.id.quick_share_device_list)
        qrInputView = findViewById(R.id.quick_share_qr_input)
        applyQrButton = findViewById(R.id.quick_share_apply_qr_btn)
        actionButton = findViewById(R.id.quick_share_send_cancel_btn)

        val parsed = ShareIntentParser.parse(this, intent)
        if (parsed.isEmpty) {
            Toast.makeText(this, R.string.quick_share_send_no_payload, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        payloadSummaryView.text = parsed.summaryLabel()

        listAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, ArrayList())
        deviceListView.adapter = listAdapter
        deviceListView.setOnItemClickListener { _, _, position, _ ->
            val chosen = targets.getOrNull(position) ?: return@setOnItemClickListener
            activeTarget = chosen
            sharingClient.send(chosen, intent)
        }

        applyQrButton.setOnClickListener {
            val qrText = qrInputView.text?.toString()?.trim().orEmpty()
            if (qrText.isNotEmpty()) {
                sharingClient.setQrCodeUrl(qrText)
                    .addOnSuccessListener {
                        statusView.text = "QR key applied — matching nearby device…"
                    }
                    .addOnFailureListener {
                        statusView.text = "Invalid Quick Share QR URL"
                    }
            }
        }

        actionButton.setOnClickListener {
            val cur = activeTarget
            if (cur != null) {
                sharingClient.cancel(cur)
                activeTarget = null
            }
            finish()
        }
    }

    override fun onStart() {
        super.onStart()
        val missing = QuickSharePermissions.missingPermissions(this)
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        } else {
            startDiscoverySurface()
        }
    }

    override fun onStop() {
        if (surfaceRegistered) {
            surfaceRegistered = false
            sharingClient.unregisterSendSurface(transferCallback)
        }
        super.onStop()
    }

    private fun startDiscoverySurface() {
        if (surfaceRegistered) return
        surfaceRegistered = true
        statusView.setText(R.string.quick_share_send_scanning)
        progressBar.isIndeterminate = true
        progressBar.visibility = View.VISIBLE
        sharingClient.registerSendSurface(
            transferCallback,
            discoveryCallback,
            SharingClient.SEND_SURFACE_FOREGROUND,
        )
    }

    private fun refreshTargetList() {
        listAdapter.clear()
        for (t in targets) {
            val transport = t.attachmentSummary?.let { " ($it)" }.orEmpty()
            val badge = if (t.isVerified) " [QR]" else ""
            listAdapter.add("${t.deviceName}$badge$transport")
        }
        listAdapter.notifyDataSetChanged()
    }
}
