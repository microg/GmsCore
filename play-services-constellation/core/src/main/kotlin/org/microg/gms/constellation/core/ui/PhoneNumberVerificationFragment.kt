/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core.ui

import android.annotation.SuppressLint
import android.os.Bundle
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import org.microg.gms.constellation.core.ConstellationPreferences
import org.microg.gms.constellation.core.ConstellationStorage
import org.microg.gms.constellation.core.R
import org.microg.gms.ui.SwitchBarPreference

class PhoneNumberVerificationFragment : PreferenceFragmentCompat() {
    private lateinit var enabledSwitch: SwitchBarPreference
    private var clearCachePref: Preference? = null

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.preferences_phone_number_verification)
    }

    @SuppressLint("RestrictedApi")
    override fun onBindPreferences() {
        enabledSwitch = preferenceScreen.findPreference(PREF_ENABLED) ?: enabledSwitch
        clearCachePref = preferenceScreen.findPreference(PREF_CLEAR_CACHE)

        enabledSwitch.onPreferenceChangeListener = Preference.OnPreferenceChangeListener { _, newValue ->
            if (newValue is Boolean) {
                ConstellationPreferences.setEnabled(requireContext(), newValue)
                updateState()
            }
            true
        }

        clearCachePref?.setOnPreferenceClickListener {
            ConstellationStorage(requireContext()).clearVerificationCache()
            updateState()
            true
        }
    }

    override fun onResume() {
        super.onResume()
        updateState()
    }

    private fun updateState() {
        val enabled = ConstellationPreferences.isEnabled(requireContext())
        enabledSwitch.isChecked = enabled
        val count = ConstellationStorage(requireContext()).getVerifiedNumbers().size
        clearCachePref?.isEnabled = count > 0
        clearCachePref?.summary = if (count == 0) {
            getString(R.string.pref_pnv_verified_numbers_none)
        } else {
            resources.getQuantityString(R.plurals.pref_pnv_verified_numbers_summary, count, count)
        }
    }

    companion object {
        const val PREF_ENABLED = "phone_number_verification_enabled"
        const val PREF_CLEAR_CACHE = "phone_number_verification_clear_cache"
    }
}
