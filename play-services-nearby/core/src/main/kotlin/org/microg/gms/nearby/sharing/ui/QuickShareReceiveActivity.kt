/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.sharing.ShareTarget
import com.google.android.gms.nearby.sharing.SharingClient
import com.google.android.gms.nearby.sharing.TransferMetadata
import com.google.android.gms.nearby.sharing.TransferUpdateCallback
import org.microg.gms.nearby.core.R

class QuickShareReceiveActivity : AppCompatActivity() {

    private lateinit var sharingClient: SharingClient
    private lateinit var titleView: TextView
    private lateinit var summaryView: TextView
    private lateinit var pinView: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var acceptButton: Button
    private lateinit var declineButton: Button

    private var currentTarget: ShareTarget? = null
    private var completedTarget: ShareTarget? = null
    private var receiveRegistered = false

    private val transferCallback = TransferUpdateCallback { target, metadata ->
        val active = currentTarget
        if (active != null && target.id != active.id) return@TransferUpdateCallback
        currentTarget = target

        when (metadata.status) {
            TransferMetadata.STATUS_IN_PROGRESS -> {
                acceptButton.visibility = View.GONE
                progressBar.visibility = View.VISIBLE
                progressBar.isIndeterminate = false
                progressBar.max = 100
                progressBar.progress = metadata.progress.toInt()
                val medium = metadata.upgradedMedium?.let { " ($it)" }.orEmpty()
                summaryView.text = "Receiving: ${metadata.progress.toInt()}%$medium"
            }
            TransferMetadata.STATUS_COMPLETE -> {
                completedTarget = target
                progressBar.progress = 100
                summaryView.setText(R.string.quick_share_receive_complete)
                acceptButton.visibility = View.VISIBLE
                acceptButton.text = "Open"
                acceptButton.setOnClickListener {
                    sharingClient.open(target)
                    finish()
                }
                declineButton.setText(R.string.quick_share_send_done)
                declineButton.setOnClickListener { finish() }
            }
            TransferMetadata.STATUS_REJECTED,
            TransferMetadata.STATUS_CANCELLED -> {
                finish()
            }
            else -> if (metadata.isFinalStatus) {
                progressBar.visibility = View.GONE
                summaryView.setText(R.string.quick_share_receive_failed)
                acceptButton.visibility = View.GONE
                declineButton.setText(R.string.quick_share_send_done)
                declineButton.setOnClickListener { finish() }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.quick_share_receive_activity)

        sharingClient = Nearby.getSharingClient(this)
        titleView = findViewById(R.id.quick_share_receive_title)
        summaryView = findViewById(R.id.quick_share_receive_summary)
        pinView = findViewById(R.id.quick_share_receive_pin)
        progressBar = findViewById(R.id.quick_share_receive_progress)
        acceptButton = findViewById(R.id.quick_share_accept_btn)
        declineButton = findViewById(R.id.quick_share_decline_btn)

        bindFromIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        bindFromIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        if (!receiveRegistered) {
            receiveRegistered = true
            sharingClient.registerReceiveSurface(transferCallback, SharingClient.RECEIVE_SURFACE_FOREGROUND)
        }
    }

    override fun onStop() {
        if (receiveRegistered) {
            receiveRegistered = false
            sharingClient.unregisterReceiveSurface(transferCallback)
        }
        super.onStop()
    }

    private fun bindFromIntent(intent: Intent?) {
        @Suppress("DEPRECATION")
        val target = intent?.getParcelableExtra<ShareTarget>(EXTRA_SHARE_TARGET)
        if (target == null) {
            finish()
            return
        }
        currentTarget = target
        val pin = intent.getStringExtra(EXTRA_PIN_CODE).orEmpty()
        val summary = intent.getStringExtra(EXTRA_SUMMARY) ?: target.attachmentSummary.orEmpty()

        titleView.text = getString(R.string.quick_share_receive_incoming_title, target.deviceName)
        summaryView.text = summary
        pinView.text = getString(R.string.quick_share_receive_pin_label, pin)

        acceptButton.setOnClickListener {
            acceptButton.isEnabled = false
            sharingClient.accept(target)
        }
        declineButton.setOnClickListener {
            if (completedTarget == null) {
                sharingClient.reject(target)
            }
            finish()
        }
    }

    companion object {
        const val EXTRA_SHARE_TARGET = "extra_share_target"
        const val EXTRA_PIN_CODE = "extra_pin_code"
        const val EXTRA_SUMMARY = "extra_summary"
    }
}
