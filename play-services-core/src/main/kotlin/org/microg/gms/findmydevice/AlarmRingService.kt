/**
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.findmydevice

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.ResultReceiver
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.android.gms.R
import android.os.Build

class AlarmRingService : Service() {

    private var ringtone: Ringtone? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var ownerNodeId: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { stopRing() }
    private var readinessPending = false
    private var readinessDeadline = 0L
    private var pendingReceiver: ResultReceiver? = null
    private val readinessCheck = Runnable { checkReadiness() }

    override fun onCreate() {
        super.onCreate()
        restoreAlarmVolume()
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID, getString(R.string.wearable_ring_channel), NotificationManager.IMPORTANCE_LOW
            ).apply { setSound(null, null) }
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
        val stopIntent = Intent(this, AlarmRingService::class.java).setAction(ACTION_STOP)
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        val stop = PendingIntent.getService(this, 0, stopIntent, pendingFlags)
        startForeground(NOTIFICATION_ID, NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(getString(R.string.wearable_ring_title))
            .setContentText(getString(R.string.wearable_ring_message))
            .setOngoing(true)
            .setSilent(true)
            .addAction(android.R.drawable.ic_media_pause, getString(R.string.wearable_ring_stop), stop)
            .build())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nodeId = intent?.getStringExtra(EXTRA_NODE_ID)
        val receiver = intent?.getParcelableExtra<ResultReceiver>(EXTRA_RESULT_RECEIVER)
        when (intent?.action) {
            ACTION_START -> {
                if (ringtone != null && nodeId != null && nodeId != ownerNodeId) {
                    receiver?.send(Activity.RESULT_CANCELED, null)
                } else {
                    startRing(nodeId, receiver)
                }
            }
            ACTION_STOP -> {
                if (ringtone == null || nodeId == null || nodeId == ownerNodeId) stopRing()
            }
            else -> {
                receiver?.send(Activity.RESULT_CANCELED, null)
                if (ringtone == null) stopRing()
            }
        }
        return START_NOT_STICKY
    }

    private fun startRing(nodeId: String?, receiver: ResultReceiver?) {
        try {
            if (ringtone?.isPlaying == true) {
                ownerNodeId = nodeId
                finishReadiness(Activity.RESULT_OK)
                receiver?.send(Activity.RESULT_OK, null)
                return
            }
            if (readinessPending) {
                // Keep only the original receiver and deadline; repeated requests cannot grow a queue.
                receiver?.send(Activity.RESULT_CANCELED, null)
                return
            }
            readinessPending = true
            pendingReceiver = receiver
            ownerNodeId = nodeId
            readinessDeadline = SystemClock.uptimeMillis() + READINESS_TIMEOUT_MS
            // Keep the original deadline even if playback stopped or a start is repeated.
            if (wakeLock == null) {
                val pm = getSystemService(POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AlarmRingService::WakeLock").apply {
                    acquire(RING_DURATION_MS)
                }
                handler.postDelayed(timeout, RING_DURATION_MS)
            }
            maximizeAlarmVolume()
            ringtone?.stop()
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            val alarm = RingtoneManager.getRingtone(this, uri)
            ringtone = alarm
            if (alarm != null) {
                if (Build.VERSION.SDK_INT >= 21) {
                    alarm.audioAttributes = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                }
                if (Build.VERSION.SDK_INT >= 28) alarm.isLooping = true
                alarm.play()
                checkReadiness()
                return
            }
        } catch (_: RuntimeException) {
            // A missing/unavailable audio backend is a failed ring, never a successful acknowledgement.
        }
        stopRing()
    }

    private fun checkReadiness() {
        if (!readinessPending) return
        try {
            if (ringtone?.isPlaying == true) {
                finishReadiness(Activity.RESULT_OK)
                return
            }
            val remaining = readinessDeadline - SystemClock.uptimeMillis()
            if (remaining > 0) {
                handler.postDelayed(readinessCheck, minOf(READINESS_POLL_MS, remaining))
                return
            }
        } catch (_: RuntimeException) {
            // Querying a disconnected remote player can fail just like starting playback.
        }
        stopRing()
    }

    private fun finishReadiness(result: Int) {
        handler.removeCallbacks(readinessCheck)
        readinessPending = false
        val receiver = pendingReceiver
        pendingReceiver = null
        receiver?.send(result, null)
    }

    private fun cleanup() {
        handler.removeCallbacks(timeout)
        finishReadiness(Activity.RESULT_CANCELED)
        val alarm = ringtone
        ringtone = null
        ownerNodeId = null
        try {
            alarm?.stop()
        } catch (_: RuntimeException) {
            // Playback may already have lost its audio backend; still release the wake lock.
        } finally {
            try {
                restoreAlarmVolume()
            } finally {
                val lock = wakeLock
                wakeLock = null
                try {
                    if (lock?.isHeld == true) lock.release()
                } finally {
                    stopForeground(true)
                }
            }
        }
    }

    private fun maximizeAlarmVolume() {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val state = getSharedPreferences(VOLUME_STATE, MODE_PRIVATE)
        // Persist before changing the stream so the next service creation can recover after process death.
        if (!state.contains(ORIGINAL_VOLUME) && !state.edit()
                .putInt(ORIGINAL_VOLUME, audio.getStreamVolume(AudioManager.STREAM_ALARM)).commit()) {
            throw IllegalStateException("Unable to save alarm volume")
        }
        audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
    }

    private fun restoreAlarmVolume() {
        val state = getSharedPreferences(VOLUME_STATE, MODE_PRIVATE)
        if (!state.contains(ORIGINAL_VOLUME)) return
        try {
            val audio = getSystemService(AUDIO_SERVICE) as AudioManager
            audio.setStreamVolume(AudioManager.STREAM_ALARM, state.getInt(ORIGINAL_VOLUME, 0), 0)
            state.edit().remove(ORIGINAL_VOLUME).commit()
        } catch (e: SecurityException) {
            // Keep the saved value for a later recovery attempt without bypassing audio/DND policy.
            Log.w("GmsWearRing", "Unable to restore alarm volume", e)
        }
    }

    private fun stopRing() {
        try {
            cleanup()
        } finally {
            stopSelf()
        }
    }

    override fun onDestroy() {
        try {
            cleanup()
        } finally {
            super.onDestroy()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val ACTION_START = "alarm_ring_start"
        private const val ACTION_STOP = "alarm_ring_stop"
        private const val EXTRA_NODE_ID = "wearableNodeId"
        private const val EXTRA_RESULT_RECEIVER = "wearableResultReceiver"
        private const val CHANNEL_ID = "find_my_device_ring"
        private const val NOTIFICATION_ID = 0x464d50
        private const val RING_DURATION_MS = 60_000L
        private const val READINESS_TIMEOUT_MS = 2_000L
        private const val READINESS_POLL_MS = 100L
        private const val VOLUME_STATE = "alarm-ring-volume"
        private const val ORIGINAL_VOLUME = "original-alarm-volume"

        fun stopRing(context: Context) {
            val intent = Intent(context, AlarmRingService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun startRing(context: Context) {
            val intent = Intent(context, AlarmRingService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
