/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build.VERSION.SDK_INT
import androidx.annotation.Keep
import androidx.appcompat.content.res.AppCompatResources
import androidx.navigation.NavController
import org.microg.gms.nearby.core.R
import org.microg.gms.nearby.sharing.QuickSharePreferences
import org.microg.gms.nearby.sharing.QuickShareReceiveService
import org.microg.gms.ui.settings.SettingsProvider
import org.microg.gms.ui.settings.SettingsProvider.Companion.Entry
import org.microg.gms.ui.settings.SettingsProvider.Companion.Group.OTHER

@Keep
object NearbySharingSettingsProvider : SettingsProvider {
    override fun getEntriesStatic(context: Context): List<Entry> {
        if (SDK_INT < 21) return emptyList()
        return getEntries(context)
    }

    override suspend fun getEntriesDynamic(context: Context): List<Entry> {
        if (SDK_INT < 21) return emptyList()
        return getEntries(context)
    }

    private fun getEntries(context: Context): List<Entry> {
        val prefs = QuickSharePreferences(context)
        val summary = if (prefs.enabled) {
            QuickShareReceiveService.visibilityLabel(context, prefs.visibility)
        } else {
            context.getString(R.string.quick_share_summary_off)
        }
        return listOf(
            Entry(
                key = "pref_quick_share",
                group = OTHER,
                navigationId = R.id.quickShareSettingsFragment,
                title = context.getString(R.string.service_name_quick_share),
                summary = summary,
                icon = AppCompatResources.getDrawable(context, R.drawable.ic_quick_share),
            )
        )
    }

    override fun preProcessSettingsIntent(intent: Intent) {
        if (("com.google.android.gms.settings.NEARBY_SHARING_SETTINGS" == intent.action ||
                    "com.google.android.gms.nearby.sharing.SETTINGS" == intent.action) &&
            intent.data == null
        ) {
            intent.data = Uri.parse("x-gms-settings://quick-share")
        }
    }

    override fun extendNavigation(navController: NavController) {
        navController.graph.addAll(navController.navInflater.inflate(R.navigation.nav_quick_share))
    }
}
