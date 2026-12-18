/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.content.Context
import org.microg.gms.settings.SettingsContract

object ConstellationPreferences {
    @JvmStatic
    fun isEnabled(context: Context): Boolean {
        return try {
            SettingsContract.getSettings(
                context,
                SettingsContract.PhoneNumberVerification.getContentUri(context),
                arrayOf(SettingsContract.PhoneNumberVerification.ENABLED)
            ) { cursor -> cursor.getInt(0) != 0 }
        } catch (_: Exception) {
            false
        }
    }

    @JvmStatic
    fun setEnabled(context: Context, enabled: Boolean) {
        SettingsContract.setSettings(
            context,
            SettingsContract.PhoneNumberVerification.getContentUri(context)
        ) {
            put(SettingsContract.PhoneNumberVerification.ENABLED, enabled)
        }
    }
}
