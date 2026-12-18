/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.ui

import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import com.google.android.gms.nearby.sharing.Visibility
import org.microg.gms.nearby.core.R
import org.microg.gms.nearby.sharing.QuickSharePreferences
import org.microg.gms.nearby.sharing.QuickShareReceiveService

class QuickShareSettingsFragment : PreferenceFragmentCompat() {

    private val prefs by lazy { QuickSharePreferences(requireContext()) }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.preferences_quick_share, rootKey)

        val enabledPref = findPreference<SwitchPreferenceCompat>("pref_quick_share_enabled")
        val namePref = findPreference<Preference>("pref_quick_share_device_name")
        val visibilityPref = findPreference<ListPreference>("pref_quick_share_visibility")
        val fastInitPref = findPreference<SwitchPreferenceCompat>("pref_quick_share_fast_init")
        val downloadsPref = findPreference<SwitchPreferenceCompat>("pref_quick_share_downloads")
        val receiveNowPref = findPreference<Preference>("pref_quick_share_receive_now")

        enabledPref?.isChecked = prefs.isEnabled
        enabledPref?.setOnPreferenceChangeListener { _, newValue ->
            val enabled = newValue as Boolean
            prefs.isEnabled = enabled
            if (enabled) {
                QuickShareReceiveService.start(requireContext())
            } else {
                QuickShareReceiveService.stop(requireContext())
            }
            true
        }

        namePref?.summary = prefs.deviceName
        namePref?.setOnPreferenceClickListener {
            showDeviceNameDialog(namePref)
            true
        }

        visibilityPref?.value = prefs.visibility.toString()
        updateVisibilitySummary(visibilityPref, prefs.visibility)
        visibilityPref?.setOnPreferenceChangeListener { _, newValue ->
            val v = (newValue as? String)?.toIntOrNull() ?: Visibility.VISIBILITY_EVERYONE
            prefs.visibility = v
            updateVisibilitySummary(visibilityPref, v)
            if (prefs.isEnabled) {
                QuickShareReceiveService.start(requireContext())
            }
            true
        }

        fastInitPref?.isChecked = prefs.isFastInitEnabled
        fastInitPref?.setOnPreferenceChangeListener { _, newValue ->
            prefs.isFastInitEnabled = newValue as Boolean
            true
        }

        downloadsPref?.isChecked = prefs.useSystemDownloads
        downloadsPref?.setOnPreferenceChangeListener { _, newValue ->
            prefs.useSystemDownloads = newValue as Boolean
            true
        }

        receiveNowPref?.setOnPreferenceClickListener {
            startActivity(Intent(requireContext(), QuickShareReceiveActivity::class.java))
            true
        }
    }

    private fun updateVisibilitySummary(pref: ListPreference?, visibility: Int) {
        pref?.summary = when (visibility) {
            Visibility.VISIBILITY_EVERYONE -> getString(R.string.quick_share_visibility_everyone)
            Visibility.VISIBILITY_NO_ONE -> getString(R.string.quick_share_visibility_hidden)
            else -> getString(R.string.quick_share_visibility_hidden)
        }
    }

    private fun showDeviceNameDialog(namePref: Preference) {
        val input = EditText(requireContext()).apply {
            setText(prefs.deviceName)
            setSelection(text.length)
        }
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.quick_share_pref_device_name_title)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val updated = input.text?.toString()?.trim().orEmpty()
                if (updated.isNotEmpty()) {
                    prefs.deviceName = updated
                    namePref.summary = updated
                    if (prefs.isEnabled) {
                        QuickShareReceiveService.start(requireContext())
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
