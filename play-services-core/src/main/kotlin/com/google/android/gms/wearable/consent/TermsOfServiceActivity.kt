/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.gms.wearable.consent

import android.app.Activity
import android.os.Bundle

/** Completes the companion's mandatory setup step without an additional microG agreement. */
class TermsOfServiceActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Optional opt-ins remain off in getConsentStatus; account transfer authorizes separately.
        setResult(RESULT_OK)
        finish()
    }
}
