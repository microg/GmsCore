/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing

import android.content.Context
import android.os.Build
import com.google.android.gms.nearby.sharing.Visibility
import org.microg.gms.nearby.sharing.protocol.PeerDeviceType
import org.microg.gms.nearby.sharing.protocol.QuickShareVisibility
import org.microg.gms.settings.SettingsContract
import org.microg.gms.settings.SettingsContract.NearbySharing

class QuickSharePreferences(context: Context) {
    private val appContext = context.applicationContext

    var isEnabled: Boolean
        get() = SettingsContract.getSettings(
            appContext,
            NearbySharing.getContentUri(appContext),
            arrayOf(NearbySharing.ENABLED)
        ) { c -> c.getInt(0) != 0 }
        set(value) {
            SettingsContract.setSettings(appContext, NearbySharing.getContentUri(appContext)) {
                put(NearbySharing.ENABLED, value)
            }
        }

    var deviceName: String
        get() = SettingsContract.getSettings(
            appContext,
            NearbySharing.getContentUri(appContext),
            arrayOf(NearbySharing.DEVICE_NAME)
        ) { c -> c.getString(0) }.takeIf { !it.isNullOrBlank() } ?: defaultDeviceName()
        set(value) {
            val cleaned = value.trim().takeIf { it.isNotEmpty() } ?: defaultDeviceName()
            SettingsContract.setSettings(appContext, NearbySharing.getContentUri(appContext)) {
                put(NearbySharing.DEVICE_NAME, cleaned)
            }
        }

    @Visibility
    var visibility: Int
        get() = SettingsContract.getSettings(
            appContext,
            NearbySharing.getContentUri(appContext),
            arrayOf(NearbySharing.VISIBILITY)
        ) { c -> c.getInt(0) }
        set(value) {
            SettingsContract.setSettings(appContext, NearbySharing.getContentUri(appContext)) {
                put(NearbySharing.VISIBILITY, value)
            }
        }

    var isFastInitEnabled: Boolean
        get() = SettingsContract.getSettings(
            appContext,
            NearbySharing.getContentUri(appContext),
            arrayOf(NearbySharing.FAST_INIT_ENABLED)
        ) { c -> c.getInt(0) != 0 }
        set(value) {
            SettingsContract.setSettings(appContext, NearbySharing.getContentUri(appContext)) {
                put(NearbySharing.FAST_INIT_ENABLED, value)
            }
        }

    var useSystemDownloads: Boolean
        get() = SettingsContract.getSettings(
            appContext,
            NearbySharing.getContentUri(appContext),
            arrayOf(NearbySharing.USE_SYSTEM_DOWNLOADS)
        ) { c -> c.getInt(0) != 0 }
        set(value) {
            SettingsContract.setSettings(appContext, NearbySharing.getContentUri(appContext)) {
                put(NearbySharing.USE_SYSTEM_DOWNLOADS, value)
            }
        }

    fun protocolVisibility(): QuickShareVisibility = when (visibility) {
        Visibility.VISIBILITY_EVERYONE -> QuickShareVisibility.EVERYONE
        Visibility.VISIBILITY_ALL_CONTACTS, Visibility.VISIBILITY_SELECTED_CONTACTS -> QuickShareVisibility.CONTACTS
        else -> QuickShareVisibility.HIDDEN
    }

    fun localDeviceType(): PeerDeviceType {
        val smallestWidthDp = appContext.resources.configuration.smallestScreenWidthDp
        return if (smallestWidthDp >= 600) PeerDeviceType.TABLET else PeerDeviceType.PHONE
    }

    private fun defaultDeviceName(): String =
        Build.MODEL?.trim()?.takeIf { it.isNotEmpty() } ?: "Android Device"
}
