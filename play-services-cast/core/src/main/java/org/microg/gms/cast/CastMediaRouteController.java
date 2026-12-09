/*
 * Copyright (C) 2013-2017 microG Project Team
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.microg.gms.cast;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.mediarouter.media.MediaControlIntent;
import androidx.mediarouter.media.MediaItemStatus;
import androidx.mediarouter.media.MediaRouteProvider;
import androidx.mediarouter.media.MediaRouter;
import androidx.mediarouter.media.MediaSessionStatus;

import com.google.android.gms.cast.CastMediaControlIntent;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

import su.litvak.chromecast.api.v2.Application;
import su.litvak.chromecast.api.v2.ChromeCast;

public class CastMediaRouteController extends MediaRouteProvider.RouteController {
    private static final String TAG = CastMediaRouteController.class.getSimpleName();

    private final CastMediaRouteProvider provider;
    private final String routeId;
    private final String address;
    private final int port;
    private final Handler mainHandler;
    private final ExecutorService executor;

    private ChromeCast chromecast;
    private String activeSessionId;

    public CastMediaRouteController(CastMediaRouteProvider provider, String routeId, String address) {
        this(provider, routeId, address, CastDeviceControllerImpl.DEFAULT_CAST_PORT);
    }

    public CastMediaRouteController(CastMediaRouteProvider provider, String routeId, String address, int port) {
        super();
        this.provider = provider;
        this.routeId = routeId;
        this.address = address;
        this.port = port > 0 ? port : CastDeviceControllerImpl.DEFAULT_CAST_PORT;
        this.mainHandler = new Handler(Looper.getMainLooper());
        this.executor = Executors.newSingleThreadExecutor(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "GmsCastRouteCtrl");
                thread.setDaemon(true);
                return thread;
            }
        });
    }

    private ChromeCast getOrConnectChromeCast() throws IOException, GeneralSecurityException {
        if (address == null || address.isEmpty()) {
            throw new IOException("Cast device address is empty");
        }
        if (chromecast == null) {
            chromecast = new ChromeCast(address, port);
        }
        if (!chromecast.isConnected()) {
            chromecast.connect();
        }
        return chromecast;
    }

    private void disconnectIfConnected() {
        if (chromecast != null) {
            try {
                if (chromecast.isConnected()) {
                    chromecast.disconnect();
                }
            } catch (IOException e) {
                Log.w(TAG, "Error disconnecting route controller: " + e.getMessage());
            }
            chromecast = null;
        }
        activeSessionId = null;
    }

    private void submitTask(Runnable task) {
        if (executor.isShutdown()) {
            return;
        }
        try {
            executor.execute(task);
        } catch (RuntimeException ex) {
            Log.w(TAG, "Failed to submit route controller task", ex);
        }
    }

    private void postResult(final MediaRouter.ControlRequestCallback callback, final Bundle data) {
        if (callback == null) {
            return;
        }
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                callback.onResult(data);
            }
        });
    }

    private void postError(final MediaRouter.ControlRequestCallback callback, final String error) {
        if (callback == null) {
            return;
        }
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                callback.onError(error, null);
            }
        });
    }

    @Override
    public boolean onControlRequest(final Intent intent, final MediaRouter.ControlRequestCallback callback) {
        if (intent == null || intent.getAction() == null) {
            return false;
        }
        final String action = intent.getAction();
        if (!MediaControlIntent.ACTION_START_SESSION.equals(action)
                && !MediaControlIntent.ACTION_END_SESSION.equals(action)
                && !MediaControlIntent.ACTION_GET_SESSION_STATUS.equals(action)
                && !MediaControlIntent.ACTION_PLAY.equals(action)
                && !MediaControlIntent.ACTION_PAUSE.equals(action)
                && !MediaControlIntent.ACTION_RESUME.equals(action)
                && !MediaControlIntent.ACTION_STOP.equals(action)
                && !MediaControlIntent.ACTION_SEEK.equals(action)
                && !MediaControlIntent.ACTION_GET_STATUS.equals(action)) {
            return false;
        }

        submitTask(new Runnable() {
            @Override
            public void run() {
                try {
                    ChromeCast cast = getOrConnectChromeCast();
                    Bundle result = new Bundle();

                    if (MediaControlIntent.ACTION_START_SESSION.equals(action)) {
                        String appId = intent.getStringExtra(CastMediaControlIntent.EXTRA_CAST_APPLICATION_ID);
                        if (appId == null || appId.isEmpty()) {
                            appId = CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID;
                        }
                        Application app = cast.launchApp(appId);
                        if (app == null) {
                            postError(callback, "Failed to launch Cast receiver application");
                            return;
                        }
                        activeSessionId = app.sessionId;
                        result.putString(MediaControlIntent.EXTRA_SESSION_ID, activeSessionId);
                        result.putBundle(MediaControlIntent.EXTRA_SESSION_STATUS,
                                new MediaSessionStatus.Builder(MediaSessionStatus.SESSION_STATE_ACTIVE).build().asBundle());
                        postResult(callback, result);
                    } else if (MediaControlIntent.ACTION_END_SESSION.equals(action)) {
                        String targetSessionId = intent.getStringExtra(MediaControlIntent.EXTRA_SESSION_ID);
                        if (targetSessionId == null || targetSessionId.isEmpty()) {
                            targetSessionId = activeSessionId;
                        }
                        if (targetSessionId != null && !targetSessionId.isEmpty()) {
                            cast.stopSession(targetSessionId);
                        } else {
                            cast.stopApp();
                        }
                        activeSessionId = null;
                        result.putBundle(MediaControlIntent.EXTRA_SESSION_STATUS,
                                new MediaSessionStatus.Builder(MediaSessionStatus.SESSION_STATE_ENDED).build().asBundle());
                        postResult(callback, result);
                    } else if (MediaControlIntent.ACTION_GET_SESSION_STATUS.equals(action)) {
                        Application running = cast.getRunningApp();
                        int sessionState = (running != null && !running.isIdleScreen)
                                ? MediaSessionStatus.SESSION_STATE_ACTIVE
                                : MediaSessionStatus.SESSION_STATE_ENDED;
                        if (running != null) {
                            result.putString(MediaControlIntent.EXTRA_SESSION_ID, running.sessionId);
                        }
                        result.putBundle(MediaControlIntent.EXTRA_SESSION_STATUS,
                                new MediaSessionStatus.Builder(sessionState).build().asBundle());
                        postResult(callback, result);
                    } else if (MediaControlIntent.ACTION_PLAY.equals(action)) {
                        Uri dataUri = intent.getData();
                        if (dataUri == null) {
                            postError(callback, "Missing media URI");
                            return;
                        }
                        if (cast.getRunningApp() == null) {
                            Application app = cast.launchApp(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID);
                            if (app != null) {
                                activeSessionId = app.sessionId;
                            }
                        }
                        cast.load(dataUri.toString());
                        result.putString(MediaControlIntent.EXTRA_SESSION_ID, activeSessionId);
                        result.putString(MediaControlIntent.EXTRA_ITEM_ID, dataUri.toString());
                        result.putBundle(MediaControlIntent.EXTRA_ITEM_STATUS,
                                new MediaItemStatus.Builder(MediaItemStatus.PLAYBACK_STATE_PLAYING).build().asBundle());
                        postResult(callback, result);
                    } else if (MediaControlIntent.ACTION_PAUSE.equals(action)) {
                        cast.pause();
                        result.putBundle(MediaControlIntent.EXTRA_ITEM_STATUS,
                                new MediaItemStatus.Builder(MediaItemStatus.PLAYBACK_STATE_PAUSED).build().asBundle());
                        postResult(callback, result);
                    } else if (MediaControlIntent.ACTION_RESUME.equals(action)) {
                        cast.play();
                        result.putBundle(MediaControlIntent.EXTRA_ITEM_STATUS,
                                new MediaItemStatus.Builder(MediaItemStatus.PLAYBACK_STATE_PLAYING).build().asBundle());
                        postResult(callback, result);
                    } else if (MediaControlIntent.ACTION_STOP.equals(action)) {
                        cast.stopApp();
                        result.putBundle(MediaControlIntent.EXTRA_ITEM_STATUS,
                                new MediaItemStatus.Builder(MediaItemStatus.PLAYBACK_STATE_CANCELED).build().asBundle());
                        postResult(callback, result);
                    } else if (MediaControlIntent.ACTION_SEEK.equals(action)) {
                        long positionMs = intent.getLongExtra(MediaControlIntent.EXTRA_ITEM_CONTENT_POSITION, 0L);
                        cast.seek(positionMs / 1000.0);
                        result.putBundle(MediaControlIntent.EXTRA_ITEM_STATUS,
                                new MediaItemStatus.Builder(MediaItemStatus.PLAYBACK_STATE_PLAYING)
                                        .setContentPosition(positionMs)
                                        .build().asBundle());
                        postResult(callback, result);
                    } else if (MediaControlIntent.ACTION_GET_STATUS.equals(action)) {
                        Application running = cast.getRunningApp();
                        int playbackState = (running != null && !running.isIdleScreen)
                                ? MediaItemStatus.PLAYBACK_STATE_PLAYING
                                : MediaItemStatus.PLAYBACK_STATE_FINISHED;
                        result.putBundle(MediaControlIntent.EXTRA_ITEM_STATUS,
                                new MediaItemStatus.Builder(playbackState).build().asBundle());
                        postResult(callback, result);
                    }
                } catch (IOException | GeneralSecurityException e) {
                    Log.w(TAG, "Error handling control request " + action + ": " + e.getMessage());
                    postError(callback, e.getMessage());
                }
            }
        });
        return true;
    }

    @Override
    public void onRelease() {
        submitTask(new Runnable() {
            @Override
            public void run() {
                disconnectIfConnected();
                executor.shutdown();
            }
        });
    }

    @Override
    public void onSelect() {
        if (provider != null) {
            provider.updateRouteState(routeId, MediaRouter.RouteInfo.CONNECTION_STATE_CONNECTED);
        }
    }

    @Override
    public void onUnselect() {
        onUnselect(MediaRouter.UNSELECT_REASON_UNKNOWN);
    }

    @Override
    public void onUnselect(int reason) {
        if (provider != null) {
            provider.updateRouteState(routeId, MediaRouter.RouteInfo.CONNECTION_STATE_DISCONNECTED);
        }
        submitTask(new Runnable() {
            @Override
            public void run() {
                disconnectIfConnected();
            }
        });
    }

    @Override
    public void onSetVolume(int volume) {
        final int clamped = Math.max(0, Math.min(CastMediaRouteProvider.MAX_VOLUME, volume));
        if (provider != null) {
            provider.updateRouteVolume(routeId, clamped);
        }
        submitTask(new Runnable() {
            @Override
            public void run() {
                try {
                    ChromeCast cast = getOrConnectChromeCast();
                    cast.setVolume(clamped / (float) CastMediaRouteProvider.MAX_VOLUME);
                } catch (IOException | GeneralSecurityException e) {
                    Log.w(TAG, "Error setting route volume: " + e.getMessage());
                }
            }
        });
    }

    @Override
    public void onUpdateVolume(int delta) {
        int current = provider != null ? provider.getRouteVolume(routeId) : CastMediaRouteProvider.MAX_VOLUME / 2;
        onSetVolume(current + delta);
    }
}
