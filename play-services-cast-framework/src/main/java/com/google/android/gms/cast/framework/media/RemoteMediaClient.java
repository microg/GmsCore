/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework.media;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.NonNull;

import com.google.android.gms.cast.Cast;
import com.google.android.gms.cast.CastDevice;
import com.google.android.gms.cast.CastStatusCodes;
import com.google.android.gms.cast.MediaInfo;
import com.google.android.gms.cast.MediaLoadOptions;
import com.google.android.gms.cast.MediaLoadRequestData;
import com.google.android.gms.cast.MediaSeekOptions;
import com.google.android.gms.cast.MediaStatus;
import com.google.android.gms.common.api.PendingResult;
import com.google.android.gms.common.api.Result;
import com.google.android.gms.common.api.ResultCallback;
import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.common.api.Status;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.microg.gms.common.PublicApi;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

@PublicApi
public class RemoteMediaClient implements Cast.MessageReceivedCallback {
    public static final String NAMESPACE = "urn:x-cast:com.google.cast.media";
    public static final int RESUME_STATE_UNCHANGED = 0;
    public static final int RESUME_STATE_PLAY = 1;
    public static final int RESUME_STATE_PAUSE = 2;

    public interface MessageSender {
        void sendMessage(String namespace, String payload, ResultCallback<Status> callback);
    }

    public interface MediaChannelResult extends Result {
        JSONObject getCustomData();
    }

    public interface Listener {
        void onStatusUpdated();
        void onMetadataUpdated();
        void onQueueStatusUpdated();
        void onPreloadStatusUpdated();
        void onSendingRemoteMediaRequest();
        void onAdBreakStatusUpdated();
    }

    public abstract static class Callback {
        public void onStatusUpdated() {}
        public void onMetadataUpdated() {}
        public void onQueueStatusUpdated() {}
        public void onPreloadStatusUpdated() {}
        public void onSendingRemoteMediaRequest() {}
        public void onAdBreakStatusUpdated() {}
    }

    public interface ProgressListener {
        void onProgressUpdated(long progressMs, long durationMs);
    }

    private final MessageSender sender;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicLong requestIdGenerator = new AtomicLong(1);
    private final Map<Long, SimpleMediaPendingResult> pendingRequests = new ConcurrentHashMap<>();
    private final List<Listener> legacyListeners = new CopyOnWriteArrayList<>();
    private final List<Callback> callbacks = new CopyOnWriteArrayList<>();
    private final Map<ProgressListener, Long> progressListeners = new ConcurrentHashMap<>();

    private final Object lock = new Object();
    private MediaStatus mediaStatus;
    private long lastStatusRealtimeMs;

    private final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            if (!progressListeners.isEmpty()) {
                long pos = getApproximateStreamPosition();
                long dur = getStreamDuration();
                for (ProgressListener pl : progressListeners.keySet()) {
                    pl.onProgressUpdated(pos, dur);
                }
                mainHandler.postDelayed(this, 500L);
            }
        }
    };

    public RemoteMediaClient(MessageSender sender) {
        this.sender = sender;
    }

    public String getNamespace() {
        return NAMESPACE;
    }

    @Override
    public void onMessageReceived(CastDevice castDevice, String namespace, String message) {
        if (!NAMESPACE.equals(namespace) || message == null) {
            return;
        }
        try {
            JSONObject json = new JSONObject(message);
            String type = json.optString("type", "");
            long requestId = json.optLong("requestId", 0L);

            if ("MEDIA_STATUS".equals(type)) {
                JSONArray statuses = json.optJSONArray("status");
                synchronized (lock) {
                    if (statuses != null && statuses.length() > 0) {
                        if (mediaStatus == null) {
                            mediaStatus = new MediaStatus();
                        }
                        mediaStatus.updateFromJson(statuses.optJSONObject(0));
                        lastStatusRealtimeMs = SystemClock.elapsedRealtime();
                    }
                }
                completePending(requestId, CastStatusCodes.SUCCESS, json.optJSONObject("customData"));
                notifyStatusAndMetadataUpdated();
            } else if ("INVALID_PLAYER_STATE".equals(type) || "LOAD_FAILED".equals(type)
                    || "LOAD_CANCELLED".equals(type) || "INVALID_REQUEST".equals(type)) {
                int code = "LOAD_CANCELED".equals(type) || "LOAD_CANCELLED".equals(type)
                        ? CastStatusCodes.CANCELED
                        : CastStatusCodes.FAILED;
                completePending(requestId, code, json.optJSONObject("customData"));
            }
        } catch (JSONException ignored) {
        }
    }

    public PendingResult<MediaChannelResult> load(MediaInfo mediaInfo) {
        return load(mediaInfo, new MediaLoadOptions.Builder().build());
    }

    public PendingResult<MediaChannelResult> load(MediaInfo mediaInfo, boolean autoplay) {
        return load(mediaInfo, new MediaLoadOptions.Builder().setAutoplay(autoplay).build());
    }

    public PendingResult<MediaChannelResult> load(MediaInfo mediaInfo, boolean autoplay, long playPosition) {
        return load(mediaInfo, new MediaLoadOptions.Builder().setAutoplay(autoplay).setPlayPosition(playPosition).build());
    }

    public PendingResult<MediaChannelResult> load(MediaInfo mediaInfo, boolean autoplay, long playPosition, JSONObject customData) {
        return load(mediaInfo, new MediaLoadOptions.Builder()
                .setAutoplay(autoplay)
                .setPlayPosition(playPosition)
                .setCustomData(customData)
                .build());
    }

    public PendingResult<MediaChannelResult> load(MediaInfo mediaInfo, MediaLoadOptions options) {
        MediaLoadRequestData.Builder builder = new MediaLoadRequestData.Builder().setMediaInfo(mediaInfo);
        if (options != null) {
            builder.setAutoplay(options.getAutoplay())
                    .setCurrentTime(options.getPlayPosition())
                    .setPlaybackRate(options.getPlaybackRate())
                    .setActiveTrackIds(options.getActiveTrackIds())
                    .setCustomData(options.getCustomData())
                    .setCredentials(options.getCredentials())
                    .setCredentialsType(options.getCredentialsType());
        }
        return load(builder.build());
    }

    public PendingResult<MediaChannelResult> load(MediaLoadRequestData requestData) {
        if (requestData == null || requestData.getMediaInfo() == null) {
            return immediateFailure(CastStatusCodes.INVALID_REQUEST);
        }
        long reqId = requestIdGenerator.getAndIncrement();
        JSONObject payload = requestData.toJson(reqId);
        return dispatchCommand(reqId, payload);
    }

    public PendingResult<MediaChannelResult> play() {
        return play(null);
    }

    public PendingResult<MediaChannelResult> play(JSONObject customData) {
        return dispatchSessionCommand("PLAY", customData);
    }

    public PendingResult<MediaChannelResult> pause() {
        return pause(null);
    }

    public PendingResult<MediaChannelResult> pause(JSONObject customData) {
        return dispatchSessionCommand("PAUSE", customData);
    }

    public PendingResult<MediaChannelResult> stop() {
        return stop(null);
    }

    public PendingResult<MediaChannelResult> stop(JSONObject customData) {
        return dispatchSessionCommand("STOP", customData);
    }

    public void togglePlayback() {
        if (isPlaying()) {
            pause();
        } else {
            play();
        }
    }

    @Deprecated
    public PendingResult<MediaChannelResult> seek(long positionMs) {
        return seek(new MediaSeekOptions.Builder().setPosition(positionMs).build());
    }

    @Deprecated
    public PendingResult<MediaChannelResult> seek(long positionMs, int resumeState) {
        return seek(new MediaSeekOptions.Builder().setPosition(positionMs).setResumeState(resumeState).build());
    }

    @Deprecated
    public PendingResult<MediaChannelResult> seek(long positionMs, int resumeState, JSONObject customData) {
        return seek(new MediaSeekOptions.Builder()
                .setPosition(positionMs)
                .setResumeState(resumeState)
                .setCustomData(customData)
                .build());
    }

    public PendingResult<MediaChannelResult> seek(MediaSeekOptions seekOptions) {
        if (seekOptions == null) {
            return immediateFailure(CastStatusCodes.INVALID_REQUEST);
        }
        long reqId = requestIdGenerator.getAndIncrement();
        JSONObject json = new JSONObject();
        try {
            json.put("type", "SEEK");
            json.put("requestId", reqId);
            json.put("mediaSessionId", getCurrentMediaSessionId());
            json.put("currentTime", Math.max(0L, seekOptions.getPosition()) / 1000.0);
            if (seekOptions.getResumeState() == RESUME_STATE_PLAY) {
                json.put("resumeState", "PLAYBACK_START");
            } else if (seekOptions.getResumeState() == RESUME_STATE_PAUSE) {
                json.put("resumeState", "PLAYBACK_PAUSE");
            }
            if (seekOptions.getCustomData() != null) {
                json.put("customData", seekOptions.getCustomData());
            }
        } catch (JSONException ignored) {
        }
        return dispatchCommand(reqId, json);
    }

    public PendingResult<MediaChannelResult> queueNext(JSONObject customData) {
        return dispatchQueueStep(1, customData);
    }

    public PendingResult<MediaChannelResult> queuePrev(JSONObject customData) {
        return dispatchQueueStep(-1, customData);
    }

    public PendingResult<MediaChannelResult> setStreamVolume(double volume) {
        return setStreamVolume(volume, null);
    }

    public PendingResult<MediaChannelResult> setStreamVolume(double volume, JSONObject customData) {
        long reqId = requestIdGenerator.getAndIncrement();
        JSONObject json = new JSONObject();
        try {
            json.put("type", "SET_VOLUME");
            json.put("requestId", reqId);
            json.put("mediaSessionId", getCurrentMediaSessionId());
            json.put("volume", new JSONObject().put("level", Math.max(0.0, Math.min(1.0, volume))));
            if (customData != null) json.put("customData", customData);
        } catch (JSONException ignored) {
        }
        return dispatchCommand(reqId, json);
    }

    public PendingResult<MediaChannelResult> setStreamMute(boolean mute) {
        return setStreamMute(mute, null);
    }

    public PendingResult<MediaChannelResult> setStreamMute(boolean mute, JSONObject customData) {
        long reqId = requestIdGenerator.getAndIncrement();
        JSONObject json = new JSONObject();
        try {
            json.put("type", "SET_VOLUME");
            json.put("requestId", reqId);
            json.put("mediaSessionId", getCurrentMediaSessionId());
            json.put("volume", new JSONObject().put("muted", mute));
            if (customData != null) json.put("customData", customData);
        } catch (JSONException ignored) {
        }
        return dispatchCommand(reqId, json);
    }

    public PendingResult<MediaChannelResult> requestStatus() {
        long reqId = requestIdGenerator.getAndIncrement();
        JSONObject json = new JSONObject();
        try {
            json.put("type", "GET_STATUS");
            json.put("requestId", reqId);
            long sid = getCurrentMediaSessionId();
            if (sid > 0) {
                json.put("mediaSessionId", sid);
            }
        } catch (JSONException ignored) {
        }
        return dispatchCommand(reqId, json);
    }

    public MediaStatus getMediaStatus() {
        synchronized (lock) {
            return mediaStatus;
        }
    }

    public MediaInfo getMediaInfo() {
        synchronized (lock) {
            return mediaStatus != null ? mediaStatus.getMediaInfo() : null;
        }
    }

    public int getPlayerState() {
        synchronized (lock) {
            return mediaStatus != null ? mediaStatus.getPlayerState() : MediaStatus.PLAYER_STATE_UNKNOWN;
        }
    }

    public int getIdleReason() {
        synchronized (lock) {
            return mediaStatus != null ? mediaStatus.getIdleReason() : MediaStatus.IDLE_REASON_NONE;
        }
    }

    public boolean hasMediaSession() {
        synchronized (lock) {
            return mediaStatus != null && (mediaStatus.getPlayerState() != MediaStatus.PLAYER_STATE_IDLE
                    || mediaStatus.getLoadingItemId() != 0);
        }
    }

    public boolean isPlaying() {
        return getPlayerState() == MediaStatus.PLAYER_STATE_PLAYING;
    }

    public boolean isPaused() {
        return getPlayerState() == MediaStatus.PLAYER_STATE_PAUSED;
    }

    public boolean isBuffering() {
        return getPlayerState() == MediaStatus.PLAYER_STATE_BUFFERING;
    }

    public boolean isLiveStream() {
        MediaInfo info = getMediaInfo();
        return info != null && info.getStreamType() == MediaInfo.STREAM_TYPE_LIVE;
    }

    public boolean isPlayingAd() {
        synchronized (lock) {
            return mediaStatus != null && mediaStatus.isPlayingAd();
        }
    }

    public long getStreamDuration() {
        MediaInfo info = getMediaInfo();
        return info != null ? info.getStreamDuration() : 0L;
    }

    public long getApproximateStreamPosition() {
        synchronized (lock) {
            if (mediaStatus == null) return 0L;
            long base = mediaStatus.getStreamPosition();
            if (mediaStatus.getPlayerState() == MediaStatus.PLAYER_STATE_PLAYING && lastStatusRealtimeMs > 0) {
                long delta = Math.max(0L, SystemClock.elapsedRealtime() - lastStatusRealtimeMs);
                long approx = base + (long) (delta * mediaStatus.getPlaybackRate());
                long dur = getStreamDuration();
                return (dur > 0 && approx > dur) ? dur : approx;
            }
            return base;
        }
    }

    @Deprecated
    public void addListener(Listener listener) {
        if (listener != null && !legacyListeners.contains(listener)) {
            legacyListeners.add(listener);
        }
    }

    @Deprecated
    public void removeListener(Listener listener) {
        if (listener != null) {
            legacyListeners.remove(listener);
        }
    }

    public void registerCallback(Callback callback) {
        if (callback != null && !callbacks.contains(callback)) {
            callbacks.add(callback);
        }
    }

    public void unregisterCallback(Callback callback) {
        if (callback != null) {
            callbacks.remove(callback);
        }
    }

    public boolean addProgressListener(ProgressListener listener, long periodMs) {
        if (listener == null || periodMs <= 0) return false;
        boolean wasEmpty = progressListeners.isEmpty();
        progressListeners.put(listener, periodMs);
        if (wasEmpty) {
            mainHandler.post(progressTick);
        }
        return true;
    }

    public void removeProgressListener(ProgressListener listener) {
        if (listener != null) {
            progressListeners.remove(listener);
            if (progressListeners.isEmpty()) {
                mainHandler.removeCallbacks(progressTick);
            }
        }
    }

    private long getCurrentMediaSessionId() {
        synchronized (lock) {
            return (mediaStatus != null && mediaStatus.getMediaSessionId() > 0)
                    ? mediaStatus.getMediaSessionId()
                    : 1L;
        }
    }

    private PendingResult<MediaChannelResult> dispatchSessionCommand(String type, JSONObject customData) {
        long reqId = requestIdGenerator.getAndIncrement();
        JSONObject json = new JSONObject();
        try {
            json.put("type", type);
            json.put("requestId", reqId);
            json.put("mediaSessionId", getCurrentMediaSessionId());
            if (customData != null) json.put("customData", customData);
        } catch (JSONException ignored) {
        }
        return dispatchCommand(reqId, json);
    }

    private PendingResult<MediaChannelResult> dispatchQueueStep(int jump, JSONObject customData) {
        long reqId = requestIdGenerator.getAndIncrement();
        JSONObject json = new JSONObject();
        try {
            json.put("type", "QUEUE_UPDATE");
            json.put("requestId", reqId);
            json.put("mediaSessionId", getCurrentMediaSessionId());
            json.put("jump", jump);
            if (customData != null) json.put("customData", customData);
        } catch (JSONException ignored) {
        }
        return dispatchCommand(reqId, json);
    }

    private PendingResult<MediaChannelResult> dispatchCommand(long requestId, JSONObject payload) {
        notifySendingRequest();
        SimpleMediaPendingResult pending = new SimpleMediaPendingResult();
        pendingRequests.put(requestId, pending);
        sender.sendMessage(NAMESPACE, payload.toString(), status -> {
            if (status != null && !status.isSuccess()) {
                completePending(requestId, status.getStatusCode(), null);
            }
        });
        return pending;
    }

    private PendingResult<MediaChannelResult> immediateFailure(int statusCode) {
        SimpleMediaPendingResult result = new SimpleMediaPendingResult();
        result.setResult(new MediaChannelResultImpl(new Status(statusCode), null));
        return result;
    }

    private void completePending(long requestId, int statusCode, JSONObject customData) {
        if (requestId <= 0) return;
        SimpleMediaPendingResult pending = pendingRequests.remove(requestId);
        if (pending != null) {
            pending.setResult(new MediaChannelResultImpl(new Status(statusCode), customData));
        }
    }

    private void notifySendingRequest() {
        for (Listener l : legacyListeners) l.onSendingRemoteMediaRequest();
        for (Callback cb : callbacks) cb.onSendingRemoteMediaRequest();
    }

    private void notifyStatusAndMetadataUpdated() {
        Runnable notifyTask = () -> {
            for (Listener l : legacyListeners) {
                l.onStatusUpdated();
                l.onMetadataUpdated();
            }
            for (Callback cb : callbacks) {
                cb.onStatusUpdated();
                cb.onMetadataUpdated();
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            notifyTask.run();
        } else {
            mainHandler.post(notifyTask);
        }
    }

    private static final class MediaChannelResultImpl implements MediaChannelResult {
        private final Status status;
        private final JSONObject customData;

        MediaChannelResultImpl(Status status, JSONObject customData) {
            this.status = status;
            this.customData = customData;
        }

        @NonNull
        @Override
        public Status getStatus() {
            return status;
        }

        @Override
        public JSONObject getCustomData() {
            return customData;
        }
    }

    private static final class SimpleMediaPendingResult extends PendingResult<MediaChannelResult> {
        private final CountDownLatch latch = new CountDownLatch(1);
        private MediaChannelResult value;
        private ResultCallback<MediaChannelResult> callback;
        private boolean canceled;

        synchronized void setResult(MediaChannelResult res) {
            if (canceled || latch.getCount() == 0) return;
            this.value = res;
            latch.countDown();
            if (callback != null) {
                callback.onResult(res);
            }
        }

        @NonNull
        @Override
        public MediaChannelResult await() {
            try {
                latch.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new MediaChannelResultImpl(new Status(CommonStatusCodes.INTERRUPTED), null);
            }
            return value != null ? value : new MediaChannelResultImpl(Status.CANCELED, null);
        }

        @NonNull
        @Override
        public MediaChannelResult await(long time, @NonNull TimeUnit units) {
            try {
                if (!latch.await(time, units)) {
                    return new MediaChannelResultImpl(new Status(CastStatusCodes.TIMEOUT), null);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return new MediaChannelResultImpl(new Status(CommonStatusCodes.INTERRUPTED), null);
            }
            return value != null ? value : new MediaChannelResultImpl(Status.CANCELED, null);
        }

        @Override
        public void cancel() {
            synchronized (this) {
                canceled = true;
                latch.countDown();
            }
        }

        @Override
        public boolean isCanceled() {
            return canceled;
        }

        @Override
        public void setResultCallback(@NonNull ResultCallback<MediaChannelResult> cb) {
            MediaChannelResult ready;
            synchronized (this) {
                if (canceled) return;
                if (latch.getCount() == 0) {
                    ready = value;
                } else {
                    this.callback = cb;
                    return;
                }
            }
            if (ready != null) {
                cb.onResult(ready);
            }
        }

        @Override
        public void setResultCallback(@NonNull ResultCallback<MediaChannelResult> cb, long time, @NonNull TimeUnit units) {
            setResultCallback(cb);
        }

    }
}
