/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package com.google.android.finsky.activities

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle

/**
 * Wear OS companion setup starts this activity (com.google.android.finsky.PLAY_REMOTE_SETUP) for watch app selection
 * and waits for its result. Stock supports Continue (RESULT_OK), Skip (result 1) and Back (RESULT_CANCELED).
 * The remote watch app catalog is not implemented, so only Skip is offered.
 */
class PlayRemoteSetupActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (callingPackage != "com.mobvoi.companion.at") {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Apps for your watch")
            .setMessage("The watch app catalog is not available in this build. You can finish setting up the watch now; no additional apps will be installed.")
            .setPositiveButton("Skip") { _, _ -> skip() }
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
