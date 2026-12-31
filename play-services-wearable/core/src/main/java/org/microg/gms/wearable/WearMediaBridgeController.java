/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.content.ComponentName;
import android.content.Context;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.view.KeyEvent;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import com.google.android.gms.wearable.DataMap;

import org.microg.gms.settings.SettingsContract;

import java.io.Closeable;
import java.nio.charset.Charset;
import java.util.List;
import java.util.Locale;

/**
 * Bridges active phone media session state and playback/volume transport controls
 * between the phone and connected Wear OS peers.
 */
public final class WearMediaBridgeController implements Closeable {
    private static final String TAG = "GmsWearMediaBridge";
    private static final Charset UTF_8 = Charset.forName("UTF-8");

    public static final String PATH_MEDIA_SESSION = "/wearable/media/session";
    public static final String PATH_MEDIA_CONTROL = "/wearable/media/control";
    public static final String LEGACY_PATH_MEDIA_CONTROL = "/media/control";

    public static final String CMD_PLAY = "play";
    public static final String CMD_PAUSE = "pause";
    public static final String CMD_PLAY_PAUSE = "play_pause";
    public static final String CMD_NEXT = "next";
    public static final String CMD_PREVIOUS = "previous";
    public static final String CMD_STOP = "stop";
    public static final String CMD_VOLUME_UP = "volume_up";
    public static final String CMD_VOLUME_DOWN = "volume_down";
    public static final String CMD_SET_VOLUME = "set_volume";

    public static final String KEY_COMMAND = "command";
    public static final String KEY_VOLUME = "volume";
    public static final String KEY_PACKAGE_NAME = "package_name";
    public static final String KEY_TITLE = "title";
    public static final String KEY_ARTIST = "artist";
    public static final String KEY_ALBUM = "album";
    public static final String KEY_DURATION_MS = "duration_ms";
    public static final String KEY_PLAYBACK_STATE = "playback_state";
    public static final String KEY_IS_PLAYING = "is_playing";
    public static final String KEY_POSITION_MS = "position_ms";
    public static final String KEY_VOLUME_CURRENT = "volume_current";
    public static final String KEY_VOLUME_MAX = "volume_max";

    private final Context context;
    private final WearableImpl wearable;
    private final Handler mainHandler;
    private final AudioManager audioManager;

    private Object sessionsChangedListener;
    private Object trackedController;
    private Object controllerCallback;
    private boolean listenerRegistered = false;
    private boolean closed = false;

    public WearMediaBridgeController(Context context, WearableImpl wearable, Handler mainHandler) {
        this.context = context;
        this.wearable = wearable;
        this.mainHandler = mainHandler;
        this.audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (Build.VERSION.SDK_INT >= 21 && mainHandler != null) {
            mainHandler.post(this::refreshSessions);
        }
    }

    public static boolean isMediaControlsEnabled(Context context) {
        try {
            return SettingsContract.getSettings(
                    context,
                    SettingsContract.Wearable.INSTANCE.getContentUri(context),
                    new String[]{SettingsContract.Wearable.MEDIA_CONTROLS_ENABLED},
                    cursor -> cursor.getInt(0) != 0
            );
        } catch (Exception e) {
            return true;
        }
    }

    public static boolean isMediaControlPath(@Nullable String path) {
        return PATH_MEDIA_CONTROL.equals(path) || LEGACY_PATH_MEDIA_CONTROL.equals(path);
    }

    @Nullable
    public static String normalizeCommand(@Nullable String raw) {
        if (raw == null) return null;
        String cmd = raw.trim().toLowerCase(Locale.US);
        if (cmd.isEmpty()) return null;
        switch (cmd) {
            case "play":
                return CMD_PLAY;
            case "pause":
                return CMD_PAUSE;
            case "toggle":
            case "play_pause":
            case "playpause":
                return CMD_PLAY_PAUSE;
            case "next":
            case "skip_next":
                return CMD_NEXT;
            case "prev":
            case "previous":
            case "skip_prev":
            case "skip_previous":
                return CMD_PREVIOUS;
            case "stop":
                return CMD_STOP;
            case "vol_up":
            case "volume_up":
                return CMD_VOLUME_UP;
            case "vol_down":
            case "volume_down":
                return CMD_VOLUME_DOWN;
            case "set_volume":
            case "volume":
                return CMD_SET_VOLUME;
            default:
                return null;
        }
    }

    public static int mediaKeyCodeForCommand(@Nullable String normalizedCommand) {
        if (normalizedCommand == null) return KeyEvent.KEYCODE_UNKNOWN;
        switch (normalizedCommand) {
            case CMD_PLAY:
                return KeyEvent.KEYCODE_MEDIA_PLAY;
            case CMD_PAUSE:
                return KeyEvent.KEYCODE_MEDIA_PAUSE;
            case CMD_PLAY_PAUSE:
                return KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
            case CMD_NEXT:
                return KeyEvent.KEYCODE_MEDIA_NEXT;
            case CMD_PREVIOUS:
                return KeyEvent.KEYCODE_MEDIA_PREVIOUS;
            case CMD_STOP:
                return KeyEvent.KEYCODE_MEDIA_STOP;
            default:
                return KeyEvent.KEYCODE_UNKNOWN;
        }
    }

    public synchronized void refreshSessions() {
        if (closed || Build.VERSION.SDK_INT < 21) return;
        refreshSessionsApi21();
    }

    @RequiresApi(21)
    private void refreshSessionsApi21() {
        if (!isMediaControlsEnabled(context)) return;
        MediaSessionManager msm = (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
        if (msm == null) return;
        ComponentName component = new ComponentName(context, WearNotificationBridgeService.class);
        try {
            if (!listenerRegistered) {
                MediaSessionManager.OnActiveSessionsChangedListener listener = controllers -> bindPrimaryControllerApi21(controllers);
                msm.addOnActiveSessionsChangedListener(listener, component, mainHandler);
                sessionsChangedListener = listener;
                listenerRegistered = true;
            }
            bindPrimaryControllerApi21(msm.getActiveSessions(component));
        } catch (SecurityException e) {
            // Notification access not yet granted by the user; AudioManager key/volume fallback remains active.
            Log.d(TAG, "MediaSessionManager requires notification listener access; using AudioManager fallback");
        } catch (RuntimeException e) {
            Log.w(TAG, "Failed querying MediaSessionManager", e);
        }
    }

    @RequiresApi(21)
    private synchronized void bindPrimaryControllerApi21(@Nullable List<MediaController> controllers) {
        detachControllerCallbackApi21();
        MediaController selected = selectPrimaryControllerApi21(controllers);
        trackedController = selected;
        if (selected != null) {
            MediaController.Callback cb = new MediaController.Callback() {
                @Override
                public void onPlaybackStateChanged(@Nullable PlaybackState state) {
                    publishSessionStateApi21();
                }

                @Override
                public void onMetadataChanged(@Nullable MediaMetadata metadata) {
                    publishSessionStateApi21();
                }

                @Override
                public void onSessionDestroyed() {
                    refreshSessions();
                }
            };
            controllerCallback = cb;
            if (mainHandler != null) {
                selected.registerCallback(cb, mainHandler);
            } else {
                selected.registerCallback(cb);
            }
        }
        publishSessionStateApi21();
    }

    @RequiresApi(21)
    @Nullable
    private static MediaController selectPrimaryControllerApi21(@Nullable List<MediaController> controllers) {
        if (controllers == null || controllers.isEmpty()) return null;
        for (MediaController controller : controllers) {
            if (controller == null) continue;
            PlaybackState state = controller.getPlaybackState();
            if (state != null && (state.getState() == PlaybackState.STATE_PLAYING || state.getState() == PlaybackState.STATE_BUFFERING)) {
                return controller;
            }
        }
        return controllers.get(0);
    }

    @RequiresApi(21)
    private synchronized void publishSessionStateApi21() {
        if (closed || !isMediaControlsEnabled(context)) return;
        if (wearable.getConnectedNodesParcelableList().isEmpty()) return;

        MediaController controller = (MediaController) trackedController;
        if (controller == null) {
            wearable.deleteInternalDataItem(PATH_MEDIA_SESSION);
            return;
        }

        DataMap map = new DataMap();
        map.putString(KEY_PACKAGE_NAME, controller.getPackageName());

        MediaMetadata metadata = controller.getMetadata();
        if (metadata != null) {
            CharSequence title = metadata.getText(MediaMetadata.METADATA_KEY_TITLE);
            if (TextUtils.isEmpty(title)) {
                title = metadata.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
            }
            CharSequence artist = metadata.getText(MediaMetadata.METADATA_KEY_ARTIST);
            if (TextUtils.isEmpty(artist)) {
                artist = metadata.getText(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
            }
            CharSequence album = metadata.getText(MediaMetadata.METADATA_KEY_ALBUM);
            map.putString(KEY_TITLE, title != null ? title.toString() : "");
            map.putString(KEY_ARTIST, artist != null ? artist.toString() : "");
            map.putString(KEY_ALBUM, album != null ? album.toString() : "");
            map.putLong(KEY_DURATION_MS, metadata.getLong(MediaMetadata.METADATA_KEY_DURATION));
        }

        PlaybackState state = controller.getPlaybackState();
        if (state != null) {
            map.putInt(KEY_PLAYBACK_STATE, state.getState());
            map.putBoolean(KEY_IS_PLAYING, state.getState() == PlaybackState.STATE_PLAYING);
            map.putLong(KEY_POSITION_MS, state.getPosition());
        } else {
            map.putInt(KEY_PLAYBACK_STATE, PlaybackState.STATE_NONE);
            map.putBoolean(KEY_IS_PLAYING, false);
        }

        if (audioManager != null) {
            map.putInt(KEY_VOLUME_CURRENT, audioManager.getStreamVolume(AudioManager.STREAM_MUSIC));
            map.putInt(KEY_VOLUME_MAX, audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        }
        wearable.putInternalDataMap(PATH_MEDIA_SESSION, map);
    }

    public boolean handleRemoteCommand(@Nullable byte[] payload) {
        if (closed || payload == null || !isMediaControlsEnabled(context)) return false;

        String rawCommand = null;
        int requestedVolume = -1;
        try {
            DataMap map = DataMap.fromByteArray(payload);
            if (map.containsKey(KEY_COMMAND)) {
                rawCommand = map.getString(KEY_COMMAND);
                requestedVolume = map.getInt(KEY_VOLUME, -1);
            }
        } catch (Exception ignored) {
        }
        if (TextUtils.isEmpty(rawCommand)) {
            rawCommand = new String(payload, UTF_8).trim();
        }
        String command = normalizeCommand(rawCommand);
        if (command == null) return false;

        if (CMD_VOLUME_UP.equals(command) || CMD_VOLUME_DOWN.equals(command) || CMD_SET_VOLUME.equals(command)) {
            if (audioManager == null) return false;
            if (CMD_VOLUME_UP.equals(command)) {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0);
            } else if (CMD_VOLUME_DOWN.equals(command)) {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0);
            } else if (requestedVolume >= 0) {
                int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int clamped = Math.max(0, Math.min(max, requestedVolume));
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, clamped, 0);
            } else {
                return false;
            }
            if (Build.VERSION.SDK_INT >= 21) {
                publishSessionStateApi21();
            }
            return true;
        }

        if (Build.VERSION.SDK_INT >= 21 && executeControllerCommandApi21(command)) {
            return true;
        }
        return dispatchAudioManagerKey(command);
    }

    @RequiresApi(21)
    private synchronized boolean executeControllerCommandApi21(String command) {
        if (trackedController == null) {
            refreshSessionsApi21();
        }
        MediaController controller = (MediaController) trackedController;
        if (controller == null) return false;
        MediaController.TransportControls controls = controller.getTransportControls();
        switch (command) {
            case CMD_PLAY:
                controls.play();
                return true;
            case CMD_PAUSE:
                controls.pause();
                return true;
            case CMD_PLAY_PAUSE: {
                PlaybackState state = controller.getPlaybackState();
                if (state != null && state.getState() == PlaybackState.STATE_PLAYING) {
                    controls.pause();
                } else {
                    controls.play();
                }
                return true;
            }
            case CMD_NEXT:
                controls.skipToNext();
                return true;
            case CMD_PREVIOUS:
                controls.skipToPrevious();
                return true;
            case CMD_STOP:
                controls.stop();
                return true;
            default:
                return false;
        }
    }

    private boolean dispatchAudioManagerKey(String command) {
        if (audioManager == null) return false;
        int keyCode = mediaKeyCodeForCommand(command);
        if (keyCode == KeyEvent.KEYCODE_UNKNOWN) return false;
        long now = SystemClock.uptimeMillis();
        audioManager.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
        audioManager.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
        return true;
    }

    @RequiresApi(21)
    private void detachControllerCallbackApi21() {
        if (trackedController != null && controllerCallback != null) {
            try {
                ((MediaController) trackedController).unregisterCallback((MediaController.Callback) controllerCallback);
            } catch (Exception ignored) {
            }
        }
        trackedController = null;
        controllerCallback = null;
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        if (Build.VERSION.SDK_INT >= 21) {
            detachControllerCallbackApi21();
            if (listenerRegistered && sessionsChangedListener != null) {
                try {
                    MediaSessionManager msm = (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
                    if (msm != null) {
                        msm.removeOnActiveSessionsChangedListener((MediaSessionManager.OnActiveSessionsChangedListener) sessionsChangedListener);
                    }
                } catch (Exception ignored) {
                }
            }
        }
        sessionsChangedListener = null;
        listenerRegistered = false;
    }
}
