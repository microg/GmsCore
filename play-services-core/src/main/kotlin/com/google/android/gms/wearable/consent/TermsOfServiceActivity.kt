/**
 * SPDX-FileCopyrightText: 2025, 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.consent

import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.microg.gms.settings.SettingsContract

class TermsOfServiceActivity : AppCompatActivity() {

    private var consentDialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val alreadyAccepted = runCatching {
            SettingsContract.getSettings(
                this,
                SettingsContract.Wearable.getContentUri(this),
                arrayOf(SettingsContract.Wearable.TOS_ACCEPTED)
            ) { cursor -> cursor.getInt(0) != 0 }
        }.getOrDefault(false)

        if (alreadyAccepted) {
            setResult(RESULT_OK)
            finish()
            return
        }

        val callerLabel = callingPackage?.let { pkg ->
            runCatching {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            }.getOrNull() ?: pkg
        }

        val message = buildString {
            if (!callerLabel.isNullOrBlank()) {
                append(callerLabel)
                append(" is requesting Wear OS companion connectivity through microG.\n\n")
            } else {
                append("A Wear OS companion app is requesting watch connectivity through microG.\n\n")
            }
            append("Allowing access enables local Bluetooth/TCP DataLayer synchronization with paired Wear OS watches.")
        }

        consentDialog = AlertDialog.Builder(this)
            .setTitle("Allow Wear OS connection?")
            .setMessage(message)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                runCatching {
                    SettingsContract.setSettings(this, SettingsContract.Wearable.getContentUri(this)) {
                        put(SettingsContract.Wearable.TOS_ACCEPTED, true)
                    }
                }
                setResult(RESULT_OK)
                finish()
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                setResult(RESULT_CANCELED)
                finish()
            }
            .setOnCancelListener {
                setResult(RESULT_CANCELED)
                finish()
            }
            .show()
    }

    override fun onDestroy() {
        consentDialog?.dismiss()
        consentDialog = null
        super.onDestroy()
    }
}