/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wallet.pm

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log

/**
 * Handles Play Store's legacy add-instrument request.
 *
 * The first-party wallet add-instrument protocol is not implemented by microG.
 * Open Google's account payment-method page so the user can add a method without
 * Play Store crashing on an unhandled intent. This activity does not claim that
 * the native add-instrument transaction completed successfully.
 */
class AddInstrumentActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val paymentMethods = Uri.parse("https://play.google.com/store/paymentmethods")
        // Use an explicit browser package: an implicit play.google.com Intent may
        // resolve back to Play Store and re-enter the same add-instrument flow.
        val browsers = listOf(
            "com.android.chrome",
            "com.huawei.browser",
            "com.hihonor.browser",
            "com.android.browser",
            "org.mozilla.firefox",
            "com.microsoft.emmx",
        )
        for (browser in browsers) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, paymentMethods).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    `package` = browser
                })
                setResult(RESULT_CANCELED)
                finish()
                return
            } catch (_: ActivityNotFoundException) {
                // Try the next installed browser.
            }
        }

        Log.w("AddInstrumentActivity", "No browser can open Google Play payment methods")

        setResult(RESULT_CANCELED)
        finish()
    }
}
