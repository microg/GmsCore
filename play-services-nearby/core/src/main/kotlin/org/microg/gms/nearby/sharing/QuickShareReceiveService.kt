/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import org.microg.gms.nearby.core.R
import org.microg.gms.nearby.sharing.ui.QuickShareReceiveActivity

/**
 * Foreground listener service activated when Quick Share receiving is enabled from Quick Settings
 * or settings so incoming mDNS/FastInit sessions remain reachable while the screen is on.
 */
class QuickShareReceiveService : Service() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val engine = NearbySharingEngine.getInstance(this)
        if (action == ACTION_STOP) {
            engine.preferences.isEnabled = false
            engine.stopReceiving()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        if (!engine.preferences.isEnabled) {
            engine.preferences.isEnabled = true
        }
        startForegroundNotification()
        engine.ensureReceivingStarted()
        return START_STICKY
    }

    override fun onDestroy() {
        NearbySharingEngine.getInstance(this).syncReceiveStateWithSettings()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundNotification() {
        ensureChannel()
        val openIntent = Intent(this, QuickShareReceiveActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val stopIntent = Intent(this, QuickShareReceiveService::class.java).apply {
            action = ACTION_STOP
        }
        val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val openPi = PendingIntent.getActivity(this, 1, openIntent, piFlags)
        val stopPi = PendingIntent.getService(this, 2, stopIntent, piFlags)

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_quick_share)
            .setContentTitle(getString(R.string.quick_share_title))
            .setContentText(getString(R.string.quick_share_receiving_active))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPi)
            .addAction(0, getString(R.string.quick_share_turn_off), stopPi)
            .build()

        startForeground(NOTIFICATION_ID, notification)
    }

    @Suppress("DEPRECATION")
    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            stopForeground(true)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.quick_share_title),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "quick_share_service"
        private const val NOTIFICATION_ID = 71010
        const val ACTION_START = "org.microg.gms.nearby.sharing.ACTION_START_RECEIVE"
        const val ACTION_STOP = "org.microg.gms.nearby.sharing.ACTION_STOP_RECEIVE"

        fun start(context: Context) {
            val intent = Intent(context, QuickShareReceiveService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, QuickShareReceiveService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
