/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core.ui

import android.content.Context
import android.content.Intent
import android.os.Build.VERSION.SDK_INT
import androidx.annotation.Keep
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.net.toUri
import androidx.navigation.NavController
import org.microg.gms.constellation.core.ConstellationStateStore
import org.microg.gms.constellation.core.R
import org.microg.gms.ui.settings.SettingsProvider
import org.microg.gms.ui.settings.SettingsProvider.Companion.Entry
import org.microg.gms.ui.settings.SettingsProvider.Companion.Group.GOOGLE

@Keep
object PhoneNumberVerificationSettingsProvider : SettingsProvider {
    private const val ACTION_PHONE_NUMBER_VERIFICATION_SETTINGS =
        "com.google.android.gms.constellation.settings.PHONE_NUMBER_VERIFICATION_SETTINGS"

    override fun getEntriesStatic(context: Context): List<Entry> {
        if (SDK_INT < 26) return emptyList()
        return listOf(
            Entry(
                key = "pref_phone_number_verification",
                group = GOOGLE,
                navigationId = R.id.phoneNumberVerificationFragment,
                title = context.getString(R.string.phone_number_verification_title),
                summary = if (ConstellationStateStore.isPhoneNumberVerificationEnabled(context)) {
                    context.getString(org.microg.gms.base.core.R.string.service_status_enabled_short)
                } else {
                    context.getString(org.microg.gms.base.core.R.string.service_status_disabled_short)
                },
                icon = AppCompatResources.getDrawable(context, R.drawable.ic_phone_verification)
            )
        )
    }

    override fun preProcessSettingsIntent(intent: Intent) {
        if (intent.action == ACTION_PHONE_NUMBER_VERIFICATION_SETTINGS && intent.data == null) {
            intent.data = "x-gms-settings://phone-number-verification".toUri()
        }
    }

    override fun extendNavigation(navController: NavController) {
        navController.graph.addAll(navController.navInflater.inflate(R.navigation.nav_constellation))
    }
}
