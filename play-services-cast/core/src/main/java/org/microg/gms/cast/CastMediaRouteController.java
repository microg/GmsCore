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
import android.os.SystemClock;
import android.util.Log;

import androidx.mediarouter.media.MediaControlIntent;
import androidx.mediarouter.media.MediaItemStatus;
import androidx.mediarouter.media.MediaRouteProvider;
import androidx.mediarouter.media.MediaRouter;
import androidx.mediarouter.media.MediaSessionStatus;

import com.google.android.gms.cast.ApplicationMetadata;
import com.google.android.gms.cast.ApplicationStatus;
import com.google.android.gms.cast.CastDevice;
import com.google.android.gms.cast.CastDeviceStatus;
import com.google.android.gms.cast.CastMediaControlIntent;
import com.google.android.gms.cast.JoinOptions;
import com.google.android.gms.cast.LaunchOptions;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

public class CastMediaRouteController extends MediaRouteProvider.RouteController {
    private static final String TAG = "GmsCastRouteCtrl";
    private static final int MAX_VOLUME_STEPS = 20;

    private final CastMediaRouteProvider provider;
    private final String routeId;
    private final CastDevice castDevice;
    private final AtomicLong requestCounter = new AtomicLong(1);

    private CastReceiverBackend backend;
    private volatile int currentVolumeStep = 15;
    private volatile String currentSessionId;
    private volatile String currentItemId;
    private volatile int currentPlaybackState = MediaItemStatus.PLAYBACK_STATE_PENDING;
    private volatile long currentPositionMs = 0L;
    private volatile long currentDurationMs = 0L;

    public CastMediaRouteController(CastMediaRouteProvider provider, String routeId, CastDevice castDevice) {
        this.provider = provider;
        this.routeId = routeId;
        this.castDevice = castDevice;
    }

    private synchronized CastReceiverBackend ensureBackend() {
        if (backend != null) {
            return backend;
        }
        CastReceiverBackend.Callback callback = new CastReceiverBackend.Callback() {
            @Override
            public void onConnected(int statusCode) {
            }

            @Override
            public void onDisconnected(int statusCode) {
            }

            @Override
            public void onApplicationConnectionSuccess(ApplicationMetadata metadata, String applicationStatus, String sessionId, boolean wasLaunched) {
                currentSessionId = sessionId;
            }

            @Override
            public void onApplicationConnectionFailure(int statusCode) {
            }

            @Override
            public void onApplicationDisconnected(int statusCode) {
                currentPlaybackState = MediaItemStatus.PLAYBACK_STATE_CANCELED;
            }

            @Override
            public void onApplicationStatusChanged(ApplicationStatus status) {
            }

            @Override
            public void onDeviceStatusChanged(CastDeviceStatus status) {
                if (status != null) {
                    currentVolumeStep = Math.max(0, Math.min(MAX_VOLUME_STEPS, (int) Math.round((Double.isNaN(status.getVolume()) ? 0.75 : status.getVolume()) * MAX_VOLUME_STEPS)));
                    provider.updateRouteVolume(routeId, currentVolumeStep);
                }
            }

            @Override
            public void onTextMessageReceived(String namespace, String message) {
                if (CastAppIdMapper.NAMESPACE_MEDIA.equals(namespace) && message != null) {
                    parseMediaStatusMessage(message);
                }
            }

            @Override
            public void onBinaryMessageReceived(String namespace, byte[] payload) {
            }

            @Override
            public void onSendMessageSuccess(String namespace, long requestId) {
            }

            @Override
            public void onSendMessageFailure(String namespace, long requestId, int statusCode) {
            }
        };

        CastDeviceRegistry.DiscoveredDevice discovered = CastDeviceRegistry.getInstance().resolveForCastDevice(castDevice);
        if (discovered != null && discovered.protocol != CastDeviceRegistry.Protocol.CAST_V2) {
            backend = new RokuDialReceiverBackend(discovered, provider.getContext().getPackageName(), callback);
        } else {
            backend = new CastV2ReceiverBackend(castDevice, provider.getContext().getPackageName(), callback);
        }
        backend.connect();
        return backend;
    }

    private void parseMediaStatusMessage(String json) {
        try {
            JSONObject root = new JSONObject(json);
            JSONArray statusArr = root.optJSONArray("status");
            if (statusArr != null && statusArr.length() > 0) {
                JSONObject first = statusArr.optJSONObject(0);
                if (first != null) {
                    String state = first.optString("playerState", "IDLE");
                    switch (state) {
                        case "PLAYING":
                            currentPlaybackState = MediaItemStatus.PLAYBACK_STATE_PLAYING;
                            break;
                        case "PAUSED":
                            currentPlaybackState = MediaItemStatus.PLAYBACK_STATE_PAUSED;
                            break;
                        case "BUFFERING":
                            currentPlaybackState = MediaItemStatus.PLAYBACK_STATE_BUFFERING;
                            break;
                        default:
                            currentPlaybackState = MediaItemStatus.PLAYBACK_STATE_PENDING;
                            break;
                    }
                    currentPositionMs = (long) (first.optDouble("currentTime", 0.0) * 1000.0);
                    JSONObject media = first.optJSONObject("media");
                    if (media != null && media.has("duration")) {
                        currentDurationMs = (long) (media.optDouble("duration", 0.0) * 1000.0);
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onSelect() {
        provider.updateRouteConnectionState(routeId, MediaRouter.RouteInfo.CONNECTION_STATE_CONNECTED);
    }

    @Override
    public void onUnselect() {
        onUnselect(MediaRouter.UNSELECT_REASON_UNKNOWN);
    }

    @Override
    public void onUnselect(int reason) {
        provider.updateRouteConnectionState(routeId, MediaRouter.RouteInfo.CONNECTION_STATE_DISCONNECTED);
        if (reason == MediaRouter.UNSELECT_REASON_STOPPED && backend != null) {
            backend.stopApplication(currentSessionId);
        }
    }

    @Override
    public void onRelease() {
        synchronized (this) {
            if (backend != null) {
                backend.disconnect();
                backend = null;
            }
        }
    }

    @Override
    public void onSetVolume(int volume) {
        int clamped = Math.max(0, Math.min(MAX_VOLUME_STEPS, volume));
        currentVolumeStep = clamped;
        provider.updateRouteVolume(routeId, clamped);
        ensureBackend().setVolume((double) clamped / (double) MAX_VOLUME_STEPS);
    }

    @Override
    public void onUpdateVolume(int delta) {
        onSetVolume(currentVolumeStep + delta);
    }

    @Override
    public boolean onControlRequest(Intent intent, MediaRouter.ControlRequestCallback callback) {
        if (intent == null) {
            return false;
        }
        String action = intent.getAction();
        if (action == null) {
            return false;
        }

        try {
            CastReceiverBackend activeBackend = ensureBackend();
            if (currentSessionId == null) {
                currentSessionId = UUID.randomUUID().toString();
            }

            switch (action) {
                case MediaControlIntent.ACTION_START_SESSION: {
                    String appId = intent.getStringExtra(CastMediaControlIntent.EXTRA_CAST_APPLICATION_ID);
                    if (appId == null || appId.isEmpty()) {
                        appId = CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID;
                    }
                    boolean relaunch = intent.getBooleanExtra(CastMediaControlIntent.EXTRA_CAST_RELAUNCH_APPLICATION, true);
                    LaunchOptions opts = new LaunchOptions();
                    opts.setRelaunchIfRunning(relaunch);
                    activeBackend.launchApplication(appId, opts);
                    if (callback != null) {
                        Bundle res = new Bundle();
                        res.putString(MediaControlIntent.EXTRA_SESSION_ID, currentSessionId);
                        res.putBundle(MediaControlIntent.EXTRA_SESSION_STATUS, buildSessionStatus().asBundle());
                        callback.onResult(res);
                    }
                    return true;
                }
                case MediaControlIntent.ACTION_PLAY: {
                    Uri uri = intent.getData();
                    if (uri == null) {
                        if (callback != null) callback.onError("Missing media URI", null);
                        return true;
                    }
                    if (currentItemId == null) {
                        currentItemId = UUID.randomUUID().toString();
                    }
                    String mime = intent.getType() != null ? intent.getType() : "video/mp4";
                    long posMs = intent.getLongExtra(MediaControlIntent.EXTRA_ITEM_CONTENT_POSITION, 0L);

                    activeBackend.launchApplication(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID, new LaunchOptions());
                    long reqId = requestCounter.getAndIncrement();
                    JSONObject media = new JSONObject()
                            .put("contentId", uri.toString())
                            .put("contentType", mime)
                            .put("streamType", "BUFFERED");
                    JSONObject loadCmd = new JSONObject()
                            .put("type", "LOAD")
                            .put("requestId", reqId)
                            .put("autoplay", true)
                            .put("currentTime", posMs / 1000.0)
                            .put("media", media);
                    activeBackend.sendMessage(CastAppIdMapper.NAMESPACE_MEDIA, loadCmd.toString(), reqId);

                    currentPlaybackState = MediaItemStatus.PLAYBACK_STATE_PLAYING;
                    currentPositionMs = posMs;
                    if (callback != null) {
                        Bundle res = new Bundle();
                        res.putString(MediaControlIntent.EXTRA_SESSION_ID, currentSessionId);
                        res.putString(MediaControlIntent.EXTRA_ITEM_ID, currentItemId);
                        res.putBundle(MediaControlIntent.EXTRA_ITEM_STATUS, buildItemStatus().asBundle());
                        callback.onResult(res);
                    }
                    return true;
                }
                case MediaControlIntent.ACTION_PAUSE: {
                    sendSimpleMediaCommand(activeBackend, "PAUSE");
                    currentPlaybackState = MediaItemStatus.PLAYBACK_STATE_PAUSED;
                    deliverItemCallback(callback);
                    return true;
                }
                case MediaControlIntent.ACTION_RESUME: {
                    sendSimpleMediaCommand(activeBackend, "PLAY");
                    currentPlaybackState = MediaItemStatus.PLAYBACK_STATE_PLAYING;
                    deliverItemCallback(callback);
                    return true;
                }
                case MediaControlIntent.ACTION_STOP: {
                    sendSimpleMediaCommand(activeBackend, "STOP");
                    currentPlaybackState = MediaItemStatus.PLAYBACK_STATE_CANCELED;
                    deliverItemCallback(callback);
                    return true;
                }
                case MediaControlIntent.ACTION_SEEK: {
                    long seekMs = intent.getLongExtra(MediaControlIntent.EXTRA_ITEM_CONTENT_POSITION, 0L);
                    long reqId = requestCounter.getAndIncrement();
                    JSONObject seekCmd = new JSONObject()
                            .put("type", "SEEK")
                            .put("requestId", reqId)
                            .put("mediaSessionId", 1)
                            .put("currentTime", seekMs / 1000.0);
                    activeBackend.sendMessage(CastAppIdMapper.NAMESPACE_MEDIA, seekCmd.toString(), reqId);
                    currentPositionMs = seekMs;
                    deliverItemCallback(callback);
                    return true;
                }
                case MediaControlIntent.ACTION_GET_STATUS:
                case CastMediaControlIntent.ACTION_SYNC_STATUS: {
                    sendSimpleMediaCommand(activeBackend, "GET_STATUS");
                    deliverItemCallback(callback);
                    return true;
                }
                case MediaControlIntent.ACTION_GET_SESSION_STATUS: {
                    if (callback != null) {
                        Bundle res = new Bundle();
                        res.putString(MediaControlIntent.EXTRA_SESSION_ID, currentSessionId);
                        res.putBundle(MediaControlIntent.EXTRA_SESSION_STATUS, buildSessionStatus().asBundle());
                        callback.onResult(res);
                    }
                    return true;
                }
                case MediaControlIntent.ACTION_END_SESSION: {
                    activeBackend.stopApplication(currentSessionId);
                    currentPlaybackState = MediaItemStatus.PLAYBACK_STATE_PENDING;
                    if (callback != null) {
                        Bundle res = new Bundle();
                        res.putBundle(MediaControlIntent.EXTRA_SESSION_STATUS,
                                new MediaSessionStatus.Builder(MediaSessionStatus.SESSION_STATE_ENDED).build().asBundle());
                        callback.onResult(res);
                    }
                    return true;
                }
                default:
                    return false;
            }
        } catch (Exception e) {
            Log.w(TAG, "Control request failed for " + action + ": " + e.getMessage());
            if (callback != null) {
                callback.onError(e.getMessage(), null);
            }
            return true;
        }
    }

    private void sendSimpleMediaCommand(CastReceiverBackend activeBackend, String commandType) throws Exception {
        long reqId = requestCounter.getAndIncrement();
        JSONObject cmd = new JSONObject()
                .put("type", commandType)
                .put("requestId", reqId)
                .put("mediaSessionId", 1);
        activeBackend.sendMessage(CastAppIdMapper.NAMESPACE_MEDIA, cmd.toString(), reqId);
    }

    private void deliverItemCallback(MediaRouter.ControlRequestCallback callback) {
        if (callback != null) {
            Bundle res = new Bundle();
            res.putString(MediaControlIntent.EXTRA_SESSION_ID, currentSessionId);
            if (currentItemId != null) {
                res.putString(MediaControlIntent.EXTRA_ITEM_ID, currentItemId);
            }
            res.putBundle(MediaControlIntent.EXTRA_ITEM_STATUS, buildItemStatus().asBundle());
            callback.onResult(res);
        }
    }

    private MediaItemStatus buildItemStatus() {
        MediaItemStatus.Builder builder = new MediaItemStatus.Builder(currentPlaybackState)
                .setTimestamp(SystemClock.elapsedRealtime())
                .setContentPosition(currentPositionMs);
        if (currentDurationMs > 0) {
            builder.setContentDuration(currentDurationMs);
        }
        return builder.build();
    }

    private MediaSessionStatus buildSessionStatus() {
        return new MediaSessionStatus.Builder(MediaSessionStatus.SESSION_STATE_ACTIVE)
                .setTimestamp(SystemClock.elapsedRealtime())
                .build();
    }
}
