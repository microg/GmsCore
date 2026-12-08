/*
 * SPDX-FileCopyrightText: 2025 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import android.view.KeyEvent
import androidx.annotation.RequiresApi
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Opt-in NotificationListenerService bridging active media session metadata and
 * transport controls between the phone and paired Wear OS devices.
 */
class WearableMediaBridgeService : NotificationListenerService() {

    enum class MediaCommand {
        PLAY,
        PAUSE,
        TOGGLE,
        NEXT,
        PREVIOUS,
        VOLUME_UP,
        VOLUME_DOWN
    }

    private var activeController: MediaController? = null
    private var controllerCallback: MediaController.Callback? = null
    private var sessionsChangedListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var mediaSessionManager: MediaSessionManager? = null

    override fun onListenerConnected() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            super.onListenerConnected()
            activeService = this
            registerSessionTrackingApi21()
        }
    }

    override fun onListenerDisconnected() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            super.onListenerDisconnected()
        }
        teardownTracking()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // Media session state is tracked via MediaSessionManager callbacks.
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        // Media session state is tracked via MediaSessionManager callbacks.
    }

    override fun onDestroy() {
        teardownTracking()
        super.onDestroy()
    }

    private fun teardownTracking() {
        if (activeService === this) {
            activeService = null
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            unregisterSessionTrackingApi21()
        }
        publishStateToConnectedWatches(formatMediaStateJson(null, null, null, false, null))
    }

    @RequiresApi(Build.VERSION_CODES.LOLLIPOP)
    private fun registerSessionTrackingApi21() {
        val manager = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        val listenerComponent = ComponentName(this, WearableMediaBridgeService::class.java)
        val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            updatePrimaryControllerApi21(controllers)
        }
        mediaSessionManager = manager
        sessionsChangedListener = listener
        try {
            manager.addOnActiveSessionsChangedListener(listener, listenerComponent)
            updatePrimaryControllerApi21(manager.getActiveSessions(listenerComponent))
        } catch (e: SecurityException) {
            Log.w(TAG, "Notification access not granted for media session bridge", e)
        }
    }

    @RequiresApi(Build.VERSION_CODES.LOLLIPOP)
    private fun unregisterSessionTrackingApi21() {
        detachControllerApi21()
        val manager = mediaSessionManager
        val listener = sessionsChangedListener
        if (manager != null && listener != null) {
            try {
                manager.removeOnActiveSessionsChangedListener(listener)
            } catch (e: Exception) {
                Log.w(TAG, "Failed removing media session listener", e)
            }
        }
        sessionsChangedListener = null
        mediaSessionManager = null
    }

    @RequiresApi(Build.VERSION_CODES.LOLLIPOP)
    private fun updatePrimaryControllerApi21(controllers: List<MediaController>?) {
        detachControllerApi21()
        if (controllers.isNullOrEmpty()) {
            publishStateToConnectedWatches(formatMediaStateJson(null, null, null, false, null))
            return
        }
        val selected = controllers.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: controllers.first()

        val callback = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) {
                publishControllerStateApi21(selected)
            }

            override fun onMetadataChanged(metadata: MediaMetadata?) {
                publishControllerStateApi21(selected)
            }

            override fun onSessionDestroyed() {
                if (activeController === selected) {
                    detachControllerApi21()
                    publishStateToConnectedWatches(formatMediaStateJson(null, null, null, false, null))
                }
            }
        }
        activeController = selected
        controllerCallback = callback
        selected.registerCallback(callback)
        publishControllerStateApi21(selected)
    }

    @RequiresApi(Build.VERSION_CODES.LOLLIPOP)
    private fun detachControllerApi21() {
        val controller = activeController
        val callback = controllerCallback
        if (controller != null && callback != null) {
            try {
                controller.unregisterCallback(callback)
            } catch (e: Exception) {
                Log.w(TAG, "Failed unregistering media controller callback", e)
            }
        }
        activeController = null
        controllerCallback = null
    }

    @RequiresApi(Build.VERSION_CODES.LOLLIPOP)
    private fun publishControllerStateApi21(controller: MediaController) {
        val metadata = controller.metadata
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
        val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
        val album = metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM)
        val playing = controller.playbackState?.state == PlaybackState.STATE_PLAYING
        publishStateToConnectedWatches(
            formatMediaStateJson(title, artist, album, playing, controller.packageName)
        )
    }

    private fun publishStateToConnectedWatches(stateJson: String) {
        val wearable = WearableService.getActiveWearable() ?: return
        val handler = wearable.networkHandler ?: return
        val pkg = packageName
        val bytes = stateJson.toByteArray(StandardCharsets.UTF_8)
        handler.post {
            val nodes = wearable.connectedNodesParcelableList
            for (node in nodes) {
                wearable.sendMessage(pkg, node.id, PATH_MEDIA_STATE, bytes)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.LOLLIPOP)
    private fun dispatchControllerCommandApi21(command: MediaCommand): Boolean {
        val controller = activeController ?: return false
        val controls = controller.transportControls
        when (command) {
            MediaCommand.PLAY -> controls.play()
            MediaCommand.PAUSE -> controls.pause()
            MediaCommand.TOGGLE -> {
                if (controller.playbackState?.state == PlaybackState.STATE_PLAYING) {
                    controls.pause()
                } else {
                    controls.play()
                }
            }
            MediaCommand.NEXT -> controls.skipToNext()
            MediaCommand.PREVIOUS -> controls.skipToPrevious()
            MediaCommand.VOLUME_UP, MediaCommand.VOLUME_DOWN -> return false
        }
        return true
    }

    companion object {
        private const val TAG = "GmsWearMediaBridge"

        const val PATH_PREFIX = "/media_control/"
        const val PATH_MEDIA_STATE = "/media_control/state"
        const val PATH_MEDIA_COMMAND = "/media_control/command"

        @Volatile
        private var activeService: WearableMediaBridgeService? = null

        @JvmStatic
        fun parseMediaCommand(path: String?, payload: ByteArray?): MediaCommand? {
            if (path.isNullOrEmpty() || !path.startsWith(PATH_PREFIX)) {
                return null
            }
            val actionToken = if (path == PATH_MEDIA_COMMAND) {
                payload?.let { String(it, StandardCharsets.UTF_8) }
            } else {
                path.substring(PATH_PREFIX.length)
            }
            return when (actionToken?.trim()?.lowercase(Locale.US)) {
                "play" -> MediaCommand.PLAY
                "pause" -> MediaCommand.PAUSE
                "toggle", "play_pause", "playpause" -> MediaCommand.TOGGLE
                "next", "skip_next" -> MediaCommand.NEXT
                "previous", "prev", "skip_previous" -> MediaCommand.PREVIOUS
                "volume_up", "vol_up" -> MediaCommand.VOLUME_UP
                "volume_down", "vol_down" -> MediaCommand.VOLUME_DOWN
                else -> null
            }
        }

        @JvmStatic
        fun handleIncomingWearCommand(context: Context, path: String?, payload: ByteArray?): Boolean {
            val command = parseMediaCommand(path, payload) ?: return false
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (command == MediaCommand.VOLUME_UP || command == MediaCommand.VOLUME_DOWN) {
                if (audioManager == null) return false
                val direction = if (command == MediaCommand.VOLUME_UP) {
                    AudioManager.ADJUST_RAISE
                } else {
                    AudioManager.ADJUST_LOWER
                }
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
                return true
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                val service = activeService
                if (service != null && service.dispatchControllerCommandApi21(command)) {
                    return true
                }
            }

            if (audioManager == null) return false
            val keyCode = when (command) {
                MediaCommand.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
                MediaCommand.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
                MediaCommand.TOGGLE -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                MediaCommand.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
                MediaCommand.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                MediaCommand.VOLUME_UP, MediaCommand.VOLUME_DOWN -> return false
            }
            val now = SystemClock.uptimeMillis()
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
            return true
        }

        @JvmStatic
        fun formatMediaStateJson(
            title: String?,
            artist: String?,
            album: String?,
            playing: Boolean,
            packageName: String?
        ): String {
            val sb = StringBuilder(128)
            sb.append('{')
            sb.append("\"playing\":").append(playing)
            if (title != null) {
                sb.append(",\"title\":\"").append(escapeJson(title)).append('"')
            }
            if (artist != null) {
                sb.append(",\"artist\":\"").append(escapeJson(artist)).append('"')
            }
            if (album != null) {
                sb.append(",\"album\":\"").append(escapeJson(album)).append('"')
            }
            if (packageName != null) {
                sb.append(",\"package\":\"").append(escapeJson(packageName)).append('"')
            }
            sb.append('}')
            return sb.toString()
        }

        private fun escapeJson(value: String): String {
            val sb = StringBuilder(value.length + 8)
            for (ch in value) {
                when (ch) {
                    '\\' -> sb.append("\\\\")
                    '"' -> sb.append("\\\"")
                    '\b' -> sb.append("\\b")
                    '\u000C' -> sb.append("\\f")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> {
                        if (ch.code < 0x20) {
                            sb.append(String.format(Locale.US, "\\u%04x", ch.code))
                        } else {
                            sb.append(ch)
                        }
                    }
                }
            }
            return sb.toString()
        }
    }
}
