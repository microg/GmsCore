/*
 * SPDX-FileCopyrightText: 2025 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.consent

import android.content.Intent
import android.os.Bundle
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.microg.gms.wearable.WearableConsentStore
import org.microg.gms.wearable.core.R as WearableR

class TermsOfServiceActivity : AppCompatActivity() {

    private var dialog: AlertDialog? = null
    private var locationOptIn: Boolean = false
    private var diagnosticsOptIn: Boolean = false
    private var completed: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (savedInstanceState != null) {
            locationOptIn = savedInstanceState.getBoolean(STATE_LOCATION_OPT_IN, false)
            diagnosticsOptIn = savedInstanceState.getBoolean(STATE_DIAGNOSTICS_OPT_IN, false)
        }

        val nodeId = intent?.getStringExtra(EXTRA_NODE_ID)
            ?: intent?.getStringExtra(EXTRA_NODE_ID_SNAKE)
        val deviceName = intent?.getStringExtra(EXTRA_DEVICE_NAME)
            ?: intent?.getStringExtra(EXTRA_DEVICE_NAME_SNAKE)
            ?: intent?.getStringExtra(EXTRA_WATCH_NAME)

        val density = resources.displayMetrics.density
        val horizontalPadding = (24 * density).toInt()
        val verticalPadding = (12 * density).toInt()
        val itemSpacing = (12 * density).toInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding)
        }

        val messageView = TextView(this).apply {
            text = if (!deviceName.isNullOrBlank()) {
                getString(WearableR.string.wearable_tos_message_with_device, deviceName)
            } else {
                getString(WearableR.string.wearable_tos_message)
            }
        }
        container.addView(messageView)

        val locationCheckBox = CheckBox(this).apply {
            text = getString(WearableR.string.wearable_tos_location_opt_in)
            isChecked = locationOptIn
            setOnCheckedChangeListener { _, isChecked -> locationOptIn = isChecked }
        }
        val checkLayoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = itemSpacing
        }
        container.addView(locationCheckBox, checkLayoutParams)

        val diagnosticsCheckBox = CheckBox(this).apply {
            text = getString(WearableR.string.wearable_tos_diagnostics_opt_in)
            isChecked = diagnosticsOptIn
            setOnCheckedChangeListener { _, isChecked -> diagnosticsOptIn = isChecked }
        }
        container.addView(diagnosticsCheckBox, LinearLayout.LayoutParams(checkLayoutParams))

        val scrollView = ScrollView(this).apply {
            addView(container)
        }

        dialog = AlertDialog.Builder(this)
            .setTitle(WearableR.string.wearable_tos_title)
            .setView(scrollView)
            .setPositiveButton(WearableR.string.wearable_tos_accept) { _, _ ->
                completed = true
                persistConsent(nodeId)
                val resultIntent = Intent().apply {
                    putExtra(EXTRA_TOS_ACCEPTED, true)
                    if (!nodeId.isNullOrBlank()) {
                        putExtra(EXTRA_NODE_ID, nodeId)
                    }
                }
                setResult(RESULT_OK, resultIntent)
                finish()
            }
            .setNegativeButton(WearableR.string.wearable_tos_decline) { _, _ ->
                completed = true
                setResult(RESULT_CANCELED)
                finish()
            }
            .setOnCancelListener {
                if (!completed) {
                    completed = true
                    setResult(RESULT_CANCELED)
                    finish()
                }
            }
            .create()

        dialog?.show()
    }

    private fun persistConsent(nodeId: String?) {
        val store = WearableConsentStore(applicationContext)
        try {
            store.saveConsent(
                nodeId = nodeId,
                hasTosConsent = true,
                hasLoggingConsent = diagnosticsOptIn,
                hasCloudSyncConsent = false,
                hasLocationConsent = locationOptIn
            )
        } finally {
            store.close()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_LOCATION_OPT_IN, locationOptIn)
        outState.putBoolean(STATE_DIAGNOSTICS_OPT_IN, diagnosticsOptIn)
    }

    override fun onDestroy() {
        dialog?.setOnCancelListener(null)
        dialog?.dismiss()
        dialog = null
        super.onDestroy()
    }

    companion object {
        private const val STATE_LOCATION_OPT_IN = "location_opt_in"
        private const val STATE_DIAGNOSTICS_OPT_IN = "diagnostics_opt_in"

        private const val EXTRA_NODE_ID = "nodeId"
        private const val EXTRA_NODE_ID_SNAKE = "node_id"
        private const val EXTRA_DEVICE_NAME = "deviceName"
        private const val EXTRA_DEVICE_NAME_SNAKE = "device_name"
        private const val EXTRA_WATCH_NAME = "watch_name"
        private const val EXTRA_TOS_ACCEPTED = "tos_accepted"
    }
}
