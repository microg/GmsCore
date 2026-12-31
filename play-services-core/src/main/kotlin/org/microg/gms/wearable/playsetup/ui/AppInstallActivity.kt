/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package com.google.android.gms.wearable.playsetup.ui

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import com.google.android.gms.R

/**
 * Companion SDKs launch this activity during setup and wait for its result.
 *
 * Stock GmsCore offers Continue (RESULT_OK), Skip (result 1) and Back (RESULT_CANCELED). The app catalog is not
 * implemented here yet, so only Skip is offered; result codes must stay aligned with the companion SDK contract.
 */
class AppInstallActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val caller = callingPackage ?: packageName
        if (caller != "com.mobvoi.companion.at") {
            // Unknown callers have no verified contract for app installation into the watch.
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.wearable_app_install_title))
            .setMessage(getString(R.string.wearable_app_install_unavailable))
            .setPositiveButton(getString(R.string.wearable_app_install_skip)) { _, _ -> skip() }
            .setNegativeButton(android.R.string.cancel) { _, _ -> cancel() }
            .setOnCancelListener { cancel() }
            .show()
    }

    private fun skip() {
        setResult(1)
        finish()
    }

    private fun cancel() {
        setResult(RESULT_CANCELED)
        finish()
    }

    override fun onBackPressed() {
        cancel()
    }
}
