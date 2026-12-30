/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.ui

import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.navigation.NavController
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.ui.AppBarConfiguration
import androidx.navigation.ui.NavigationUI
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import com.google.android.gms.nearby.Nearby
import org.microg.gms.nearby.core.R
import org.microg.gms.nearby.sharing.QuickSharePreferences
import org.microg.gms.nearby.sharing.QuickShareReceiveService
import org.microg.gms.nearby.sharing.transport.QuickSharePermissions

class QuickShareSettingsActivity : AppCompatActivity() {
    private var appBarConfiguration: AppBarConfiguration? = null

    private val navController: NavController
        get() = (supportFragmentManager.findFragmentById(R.id.navhost) as NavHostFragment?)!!.navController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.quick_share_settings_activity)
        navController.setGraph(R.navigation.nav_quick_share)
        appBarConfiguration = AppBarConfiguration.Builder(navController.graph).build()
        NavigationUI.setupActionBarWithNavController(this, navController, appBarConfiguration!!)
    }

    override fun onSupportNavigateUp(): Boolean {
        return NavigationUI.navigateUp(navController, appBarConfiguration!!) || super.onSupportNavigateUp()
    }
}

class QuickShareSettingsFragment : PreferenceFragmentCompat() {

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        bindPreferences()
        context?.let { QuickShareReceiveService.syncWithPreferences(it) }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.preferences_quick_share, rootKey)
        bindPreferences()
    }

    override fun onResume() {
        super.onResume()
        bindPreferences()
    }

    private fun bindPreferences() {
        val ctx = context ?: return
        val prefs = QuickSharePreferences(ctx)
        val sharingClient = Nearby.getSharingClient(ctx)

        findPreference<SwitchPreferenceCompat>("pref_quick_share_enabled")?.apply {
            isChecked = prefs.enabled
            setOnPreferenceChangeListener { _, newValue ->
                val enabled = newValue as Boolean
                prefs.enabled = enabled
                sharingClient.setEnabled(enabled)
                bindPreferences()
                true
            }
        }

        findPreference<EditTextPreference>("pref_quick_share_device_name")?.apply {
            text = prefs.deviceName
            summary = prefs.deviceName
            setOnPreferenceChangeListener { _, newValue ->
                val name = (newValue as? String)?.trim().orEmpty()
                if (name.isNotEmpty()) {
                    prefs.deviceName = name
                    summary = name
                    sharingClient.setDeviceName(name)
                }
                true
            }
        }

        findPreference<ListPreference>("pref_quick_share_visibility")?.apply {
            value = prefs.visibility.toString()
            summary = QuickShareReceiveService.visibilityLabel(ctx, prefs.visibility)
            setOnPreferenceChangeListener { _, newValue ->
                val vis = (newValue as? String)?.toIntOrNull() ?: 0
                prefs.visibility = vis
                summary = QuickShareReceiveService.visibilityLabel(ctx, vis)
                sharingClient.setVisibility(vis)
                true
            }
        }

        findPreference<SwitchPreferenceCompat>("pref_quick_share_fast_init")?.apply {
            isChecked = prefs.fastInitEnabled
            setOnPreferenceChangeListener { _, newValue ->
                prefs.fastInitEnabled = newValue as Boolean
                true
            }
        }

        findPreference<SwitchPreferenceCompat>("pref_quick_share_wifi_aware")?.apply {
            isChecked = prefs.preferWifiAware
            setOnPreferenceChangeListener { _, newValue ->
                prefs.preferWifiAware = newValue as Boolean
                true
            }
        }

        findPreference<Preference>("pref_quick_share_permissions")?.apply {
            val missing = QuickSharePermissions.missingPermissions(ctx)
            summary = if (missing.isEmpty()) {
                getString(R.string.pref_quick_share_permissions_ok)
            } else {
                getString(R.string.pref_quick_share_permissions_summary)
            }
            setOnPreferenceClickListener {
                val toAsk = QuickSharePermissions.missingPermissions(ctx)
                if (toAsk.isNotEmpty()) {
                    permissionLauncher.launch(toAsk.toTypedArray())
                }
                true
            }
        }

        findPreference<Preference>("pref_quick_share_qr")?.setOnPreferenceClickListener {
            sharingClient.getQrCodeUrl().addOnSuccessListener { qrUrl ->
                if (!isAdded || qrUrl.isNullOrBlank()) return@addOnSuccessListener
                showQrCodeDialog(qrUrl)
            }
            true
        }
    }

    private fun showQrCodeDialog(qrUrl: String) {
        val ctx = context ?: return
        val bmp = QrCodeBitmapRenderer.render(qrUrl, 640)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(pad, pad, pad, pad)
            addView(ImageView(ctx).apply {
                setImageBitmap(bmp)
            })
            addView(TextView(ctx).apply {
                text = qrUrl
                textSize = 11f
                typeface = Typeface.MONOSPACE
                gravity = Gravity.CENTER
                setPadding(0, pad / 2, 0, 0)
                setTextIsSelectable(true)
            })
        }
        AlertDialog.Builder(ctx)
            .setTitle(R.string.quick_share_qr_dialog_title)
            .setView(container)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }
}
