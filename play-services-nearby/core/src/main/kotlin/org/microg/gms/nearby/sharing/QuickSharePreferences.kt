/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.provider.Settings
import com.google.android.gms.nearby.sharing.ShareTarget
import com.google.android.gms.nearby.sharing.Visibility
import org.microg.gms.settings.SettingsContract.NearbySharing
import org.microg.gms.settings.SettingsContract.NearbySharing.DEVICE_NAME
import org.microg.gms.settings.SettingsContract.NearbySharing.ENABLED
import org.microg.gms.settings.SettingsContract.NearbySharing.FAST_INIT_ENABLED
import org.microg.gms.settings.SettingsContract.NearbySharing.PREFER_WIFI_AWARE
import org.microg.gms.settings.SettingsContract.NearbySharing.VISIBILITY
import org.microg.gms.settings.SettingsContract.getSettings
import org.microg.gms.settings.SettingsContract.setSettings

class QuickSharePreferences(private val context: Context) {

    var enabled: Boolean
        get() = runCatching {
            getSettings(context, NearbySharing.getContentUri(context), arrayOf(ENABLED)) { c ->
                c.getInt(0) != 0
            }
        }.getOrDefault(false)
        set(value) {
            setSettings(context, NearbySharing.getContentUri(context)) {
                put(ENABLED, value)
            }
            QuickShareReceiveService.syncWithPreferences(context)
        }

    var visibility: Int
        get() = runCatching {
            getSettings(context, NearbySharing.getContentUri(context), arrayOf(VISIBILITY)) { c ->
                c.getInt(0)
            }
        }.getOrDefault(Visibility.VISIBILITY_HIDDEN)
        set(value) {
            setSettings(context, NearbySharing.getContentUri(context)) {
                put(VISIBILITY, value)
            }
            QuickShareReceiveService.syncWithPreferences(context)
        }

    var deviceName: String
        get() {
            val saved = runCatching {
                getSettings(context, NearbySharing.getContentUri(context), arrayOf(DEVICE_NAME)) { c ->
                    c.getString(0)
                }
            }.getOrNull()
            if (!saved.isNullOrBlank()) return saved.trim()
            return defaultSystemDeviceName(context)
        }
        set(value) {
            setSettings(context, NearbySharing.getContentUri(context)) {
                put(DEVICE_NAME, value.trim())
            }
            QuickShareReceiveService.syncWithPreferences(context)
        }

    var fastInitEnabled: Boolean
        get() = runCatching {
            getSettings(context, NearbySharing.getContentUri(context), arrayOf(FAST_INIT_ENABLED)) { c ->
                c.getInt(0) != 0
            }
        }.getOrDefault(true)
        set(value) {
            setSettings(context, NearbySharing.getContentUri(context)) {
                put(FAST_INIT_ENABLED, value)
            }
        }

    var preferWifiAware: Boolean
        get() = runCatching {
            getSettings(context, NearbySharing.getContentUri(context), arrayOf(PREFER_WIFI_AWARE)) { c ->
                c.getInt(0) != 0
            }
        }.getOrDefault(true)
        set(value) {
            setSettings(context, NearbySharing.getContentUri(context)) {
                put(PREFER_WIFI_AWARE, value)
            }
        }

    fun localDeviceType(): Int {
        val screenLayout = context.resources.configuration.screenLayout and Configuration.SCREENLAYOUT_SIZE_MASK
        return if (screenLayout >= Configuration.SCREENLAYOUT_SIZE_LARGE) {
            ShareTarget.DEVICE_TYPE_TABLET
        } else {
            ShareTarget.DEVICE_TYPE_PHONE
        }
    }

    companion object {
        fun defaultSystemDeviceName(context: Context): String {
            if (Build.VERSION.SDK_INT >= 25) {
                val globalName = runCatching {
                    Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
                }.getOrNull()
                if (!globalName.isNullOrBlank()) return globalName.trim()
            }
            val model = Build.MODEL?.trim().orEmpty()
            return if (model.isNotEmpty()) model else "Android"
        }
    }
}
