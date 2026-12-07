/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.Keep
import androidx.appcompat.content.res.AppCompatResources
import androidx.navigation.NavController
import org.microg.gms.nearby.core.R
import org.microg.gms.nearby.sharing.QuickSharePreferences
import org.microg.gms.ui.settings.SettingsProvider
import org.microg.gms.ui.settings.SettingsProvider.Companion.Entry
import org.microg.gms.ui.settings.SettingsProvider.Companion.Group.GOOGLE

@Keep
object QuickShareSettingsProvider : SettingsProvider {
    private const val ACTION_NEARBY_SHARING_SETTINGS = "com.google.android.gms.settings.NEARBY_SHARING_SETTINGS"

    override fun getEntriesStatic(context: Context): List<Entry> {
        val prefs = QuickSharePreferences(context)
        val summary = if (prefs.isEnabled) {
            context.getString(R.string.quick_share_status_summary_enabled, prefs.deviceName)
        } else {
            context.getString(org.microg.gms.base.core.R.string.service_status_disabled_short)
        }
        return listOf(
            Entry(
                key = "pref_quick_share",
                group = GOOGLE,
                navigationId = R.id.quickShareSettingsFragment,
                title = context.getString(R.string.quick_share_title),
                summary = summary,
                icon = AppCompatResources.getDrawable(context, R.drawable.ic_quick_share)
            )
        )
    }

    override fun preProcessSettingsIntent(intent: Intent) {
        if (ACTION_NEARBY_SHARING_SETTINGS == intent.action && intent.data == null) {
            intent.data = Uri.parse("x-gms-settings://nearby-sharing")
        }
    }

    override fun extendNavigation(navController: NavController) {
        navController.graph.addAll(navController.navInflater.inflate(R.navigation.nav_quick_share))
    }
}
