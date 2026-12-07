/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import org.microg.gms.nearby.core.R

class QuickShareSettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.quick_share_settings_activity)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        title = getString(R.string.quick_share_title)
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.quick_share_settings_container, QuickShareSettingsFragment())
                .commit()
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }
}
