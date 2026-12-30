/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing

import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build.VERSION.SDK_INT
import android.os.IBinder
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.nearby.sharing.Visibility
import org.microg.gms.nearby.core.R
import org.microg.gms.nearby.sharing.ui.QuickShareSettingsActivity

class QuickShareReceiveService : Service() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = NearbySharingController.getInstance(applicationContext)
        val prefs = controller.preferences
        if (!prefs.enabled || prefs.visibility == Visibility.VISIBILITY_HIDDEN) {
            controller.refreshRadioState()
            stopSelf()
            return START_NOT_STICKY
        }

        controller.ensureNotificationChannel()
        val settingsIntent = Intent(this, QuickShareSettingsActivity::class.java)
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        val pi = PendingIntent.getActivity(this, 1, settingsIntent, piFlags)

        val visLabel = visibilityLabel(this, prefs.visibility)
        val notification = NotificationCompat.Builder(this, NearbySharingController.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_quick_share)
            .setContentTitle(getString(R.string.quick_share_receive_foreground_title))
            .setContentText("${prefs.deviceName} • $visLabel")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pi)
            .build()

        runCatching {
            if (SDK_INT >= 29) {
                startForeground(FOREGROUND_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                startForeground(FOREGROUND_NOTIFICATION_ID, notification)
            }
        }
        controller.refreshRadioState()
        return START_STICKY
    }

    override fun onDestroy() {
        NearbySharingController.getInstance(applicationContext).refreshRadioState()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val FOREGROUND_NOTIFICATION_ID = 49194

        fun syncWithPreferences(context: Context) {
            if (SDK_INT < 21) return
            val appCtx = context.applicationContext
            val prefs = QuickSharePreferences(appCtx)
            val intent = Intent(appCtx, QuickShareReceiveService::class.java)
            if (prefs.enabled && prefs.visibility != Visibility.VISIBILITY_HIDDEN) {
                runCatching { ContextCompat.startForegroundService(appCtx, intent) }
            } else {
                runCatching { appCtx.stopService(intent) }
            }
        }

        fun visibilityLabel(context: Context, visibility: Int): String = when (visibility) {
            Visibility.VISIBILITY_EVERYONE -> context.getString(R.string.quick_share_visibility_everyone)
            Visibility.VISIBILITY_ALL_CONTACTS,
            Visibility.VISIBILITY_SELECTED_CONTACTS -> context.getString(R.string.quick_share_visibility_contacts)
            Visibility.VISIBILITY_YOUR_DEVICES -> context.getString(R.string.quick_share_visibility_your_devices)
            else -> context.getString(R.string.quick_share_visibility_hidden)
        }
    }
}

class QuickShareBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (Intent.ACTION_BOOT_COMPLETED == action || Intent.ACTION_MY_PACKAGE_REPLACED == action) {
            QuickShareReceiveService.syncWithPreferences(context)
        }
    }
}

@RequiresApi(24)
class QuickShareTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val prefs = QuickSharePreferences(this)
        if (!prefs.enabled || prefs.visibility == Visibility.VISIBILITY_HIDDEN) {
            prefs.enabled = true
            if (prefs.visibility == Visibility.VISIBILITY_HIDDEN) {
                prefs.visibility = Visibility.VISIBILITY_EVERYONE
            }
        } else {
            prefs.enabled = false
        }
        syncTile()
    }

    private fun syncTile() {
        val tile = qsTile ?: return
        val prefs = QuickSharePreferences(this)
        val active = prefs.enabled && prefs.visibility != Visibility.VISIBILITY_HIDDEN
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.service_name_quick_share)
        if (SDK_INT >= 29) {
            tile.subtitle = if (active) {
                QuickShareReceiveService.visibilityLabel(this, prefs.visibility)
            } else {
                getString(R.string.quick_share_tile_subtitle_off)
            }
        }
        tile.updateTile()
    }
}
