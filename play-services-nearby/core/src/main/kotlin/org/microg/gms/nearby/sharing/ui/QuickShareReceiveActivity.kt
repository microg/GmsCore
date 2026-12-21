/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.sharing.ShareTarget
import com.google.android.gms.nearby.sharing.SharingClient
import com.google.android.gms.nearby.sharing.TransferMetadata
import com.google.android.gms.nearby.sharing.TransferUpdateCallback
import org.microg.gms.nearby.SharingClientImpl
import org.microg.gms.nearby.core.R
import org.microg.gms.nearby.sharing.NearbySharingEngine
import org.microg.gms.nearby.sharing.QuickSharePreferences
import org.microg.gms.nearby.sharing.QuickShareQrUtils

/**
 * Interactive receive screen that advertises this device, displays its Quick Share QR code,
 * and prompts the user to verify the 4-digit PIN and accept or decline incoming transfers.
 */
class QuickShareReceiveActivity : AppCompatActivity() {

    private lateinit var sharingClient: SharingClient
    private lateinit var deviceInfoView: TextView
    private lateinit var qrImageView: ImageView
    private lateinit var copyQrButton: Button
    private lateinit var statusView: TextView
    private lateinit var incomingCard: View
    private lateinit var incomingTitle: TextView
    private lateinit var incomingSummary: TextView
    private lateinit var incomingPin: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var acceptButton: Button
    private lateinit var declineButton: Button
    private lateinit var copyContentButton: Button

    private var currentIncoming: ShareTarget? = null
    private var currentQrUrl: String? = null
    private var lastReceivedCopyableText: String? = null

    private val receiveCallback = TransferUpdateCallback { shareTarget, metadata ->
        currentIncoming = shareTarget
        when (metadata.status) {
            TransferMetadata.Status.AWAITING_LOCAL_CONFIRMATION -> {
                showIncomingPrompt(
                    shareTarget,
                    shareTarget.extras.getString(NearbySharingEngine.EXTRA_ATTACHMENT_SUMMARY) ?: "",
                    metadata.token ?: shareTarget.extras.getString(NearbySharingEngine.EXTRA_PIN_CODE) ?: ""
                )
            }
            TransferMetadata.Status.IN_PROGRESS -> {
                incomingCard.visibility = View.VISIBLE
                acceptButton.visibility = View.GONE
                declineButton.text = getString(android.R.string.cancel)
                progressBar.visibility = View.VISIBLE
                progressBar.progress = metadata.progress.toInt().coerceIn(0, 100)
                statusView.text = getString(R.string.quick_share_status_receiving, shareTarget.deviceName)
            }
            TransferMetadata.Status.COMPLETE -> {
                progressBar.visibility = View.GONE
                incomingCard.visibility = View.GONE
                statusView.text = getString(R.string.quick_share_transfer_complete_from, shareTarget.deviceName)
                val receivedText = shareTarget.extras.getString(NearbySharingEngine.EXTRA_RECEIVED_TEXT)
                val wifiSsid = shareTarget.extras.getString(NearbySharingEngine.EXTRA_RECEIVED_WIFI_SSID)
                val wifiPass = shareTarget.extras.getString(NearbySharingEngine.EXTRA_RECEIVED_WIFI_PASSWORD)
                lastReceivedCopyableText = receivedText ?: wifiPass?.takeIf { it.isNotEmpty() }
                if (!receivedText.isNullOrEmpty()) {
                    statusView.text = receivedText
                    copyContentButton.visibility = View.VISIBLE
                } else if (!wifiSsid.isNullOrEmpty()) {
                    statusView.text = getString(R.string.quick_share_wifi_received, wifiSsid)
                    copyContentButton.visibility = if (!wifiPass.isNullOrEmpty()) View.VISIBLE else View.GONE
                } else {
                    copyContentButton.visibility = View.GONE
                }
                currentIncoming = null
            }
            else -> {
                if (metadata.isFinalStatus) {
                    progressBar.visibility = View.GONE
                    incomingCard.visibility = View.GONE
                    statusView.text = when (metadata.status) {
                        TransferMetadata.Status.REJECTED -> getString(R.string.quick_share_declined_status)
                        TransferMetadata.Status.CANCELLED -> getString(R.string.quick_share_status_cancelled)
                        TransferMetadata.Status.TIMED_OUT -> getString(R.string.quick_share_status_timed_out)
                        else -> getString(R.string.quick_share_status_failed)
                    }
                    currentIncoming = null
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.quick_share_receive_activity)

        deviceInfoView = findViewById(R.id.receive_device_info)
        qrImageView = findViewById(R.id.receive_qr_image)
        copyQrButton = findViewById(R.id.receive_copy_qr_button)
        statusView = findViewById(R.id.receive_status_text)
        incomingCard = findViewById(R.id.receive_incoming_card)
        incomingTitle = findViewById(R.id.receive_incoming_title)
        incomingSummary = findViewById(R.id.receive_incoming_summary)
        incomingPin = findViewById(R.id.receive_incoming_pin)
        progressBar = findViewById(R.id.receive_progress)
        acceptButton = findViewById(R.id.receive_accept_button)
        declineButton = findViewById(R.id.receive_decline_button)
        copyContentButton = findViewById(R.id.receive_copy_content_button)

        val prefs = QuickSharePreferences(this)
        deviceInfoView.text = getString(R.string.quick_share_visible_as, prefs.deviceName)

        sharingClient = Nearby.getSharingClient(this)

        acceptButton.setOnClickListener {
            currentIncoming?.let { sharingClient.accept(it) }
        }
        declineButton.setOnClickListener {
            currentIncoming?.let { target ->
                if (progressBar.visibility == View.VISIBLE) {
                    sharingClient.cancel(target)
                } else {
                    sharingClient.reject(target)
                }
            }
        }
        copyQrButton.setOnClickListener {
            currentQrUrl?.let { copyToClipboard("Quick Share QR", it) }
        }
        copyContentButton.setOnClickListener {
            lastReceivedCopyableText?.let { copyToClipboard("Quick Share", it) }
        }

        // Handle launch from incoming transfer notification
        val pendingTargetId = intent.getLongExtra(EXTRA_TARGET_ID, -1L)
        if (pendingTargetId >= 0L) {
            val peerName = intent.getStringExtra(EXTRA_PEER_NAME) ?: "Unknown Device"
            val pin = intent.getStringExtra(EXTRA_PIN_CODE) ?: ""
            val summary = intent.getStringExtra(EXTRA_SUMMARY) ?: ""
            val target = ShareTarget.Builder(pendingTargetId)
                .setDeviceName(peerName)
                .setIsIncoming(true)
                .build()
            currentIncoming = target
            showIncomingPrompt(target, summary, pin)
        }
    }

    override fun onStart() {
        super.onStart()
        sharingClient.registerReceiveSurface(receiveCallback, SharingClient.ACTIVITY_RECEIVE)
        (sharingClient as? SharingClientImpl)?.getQrCodeUrl()?.addOnSuccessListener { url ->
            if (url.isNotBlank()) {
                currentQrUrl = url
                qrImageView.setImageBitmap(QuickShareQrUtils.renderQrBitmap(url, 512))
            }
        }
    }

    override fun onStop() {
        sharingClient.unregisterReceiveSurface(receiveCallback)
        super.onStop()
    }

    private fun showIncomingPrompt(target: ShareTarget, summary: String, pin: String) {
        incomingCard.visibility = View.VISIBLE
        acceptButton.visibility = View.VISIBLE
        declineButton.text = getString(R.string.quick_share_decline)
        progressBar.visibility = View.GONE
        incomingTitle.text = getString(R.string.quick_share_incoming_title, target.deviceName)
        incomingSummary.text = summary
        incomingPin.text = getString(R.string.quick_share_pin_label, pin)
        statusView.text = getString(R.string.quick_share_verify_pin_prompt)
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, R.string.quick_share_copied, Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val EXTRA_TARGET_ID = "target_id"
        const val EXTRA_PEER_NAME = "peer_name"
        const val EXTRA_PIN_CODE = "pin_code"
        const val EXTRA_SUMMARY = "summary"
    }
}
