/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast;

import org.json.JSONException;
import org.json.JSONObject;
import org.microg.gms.common.PublicApi;
import org.microg.safeparcel.AutoSafeParcelable;

@PublicApi
public class MediaStatus extends AutoSafeParcelable {
    public static final long COMMAND_PAUSE = 1L;
    public static final long COMMAND_SEEK = 2L;
    public static final long COMMAND_SET_VOLUME = 4L;
    public static final long COMMAND_TOGGLE_MUTE = 8L;
    public static final long COMMAND_SKIP_FORWARD = 16L;
    public static final long COMMAND_SKIP_BACKWARD = 32L;

    public static final int PLAYER_STATE_UNKNOWN = 0;
    public static final int PLAYER_STATE_IDLE = 1;
    public static final int PLAYER_STATE_PLAYING = 2;
    public static final int PLAYER_STATE_PAUSED = 3;
    public static final int PLAYER_STATE_BUFFERING = 4;
    public static final int PLAYER_STATE_LOADING = 5;

    public static final int IDLE_REASON_NONE = 0;
    public static final int IDLE_REASON_FINISHED = 1;
    public static final int IDLE_REASON_CANCELED = 2;
    public static final int IDLE_REASON_INTERRUPTED = 3;
    public static final int IDLE_REASON_ERROR = 4;

    public static final int REPEAT_MODE_REPEAT_OFF = 0;
    public static final int REPEAT_MODE_REPEAT_ALL = 1;
    public static final int REPEAT_MODE_REPEAT_SINGLE = 2;
    public static final int REPEAT_MODE_REPEAT_ALL_AND_SHUFFLE = 3;

    @Field(2)
    private MediaInfo mediaInfo;
    @Field(3)
    private long mediaSessionId;
    @Field(4)
    private int currentItemId;
    @Field(5)
    private double playbackRate = 1.0;
    @Field(6)
    private int playerState = PLAYER_STATE_IDLE;
    @Field(7)
    private int idleReason = IDLE_REASON_NONE;
    @Field(8)
    private long streamPosition;
    @Field(9)
    private long supportedMediaCommands;
    @Field(10)
    private double streamVolume = 1.0;
    @Field(11)
    private boolean isMute;
    @Field(13)
    private int preloadedItemId;
    @Field(14)
    private int loadingItemId;
    @Field(15)
    private String customDataJson;
    @Field(16)
    private int queueRepeatMode = REPEAT_MODE_REPEAT_OFF;
    @Field(18)
    private boolean isPlayingAd;

    private transient JSONObject customData;

    public MediaStatus() {
    }

    public MediaInfo getMediaInfo() {
        return mediaInfo;
    }

    public long getMediaSessionId() {
        return mediaSessionId;
    }

    public int getCurrentItemId() {
        return currentItemId;
    }

    public double getPlaybackRate() {
        return playbackRate;
    }

    public int getPlayerState() {
        return playerState;
    }

    public int getIdleReason() {
        return idleReason;
    }

    public long getStreamPosition() {
        return streamPosition;
    }

    public boolean isMediaCommandSupported(long mediaCommand) {
        return (supportedMediaCommands & mediaCommand) != 0L;
    }

    public double getStreamVolume() {
        return streamVolume;
    }

    public boolean isMute() {
        return isMute;
    }

    public int getPreloadedItemId() {
        return preloadedItemId;
    }

    public int getLoadingItemId() {
        return loadingItemId;
    }

    public int getQueueRepeatMode() {
        return queueRepeatMode;
    }

    public boolean isPlayingAd() {
        return isPlayingAd;
    }

    public JSONObject getCustomData() {
        if (customData == null && customDataJson != null && !customDataJson.isEmpty()) {
            try {
                customData = new JSONObject(customDataJson);
            } catch (JSONException ignored) {
            }
        }
        return customData;
    }

    public int updateFromJson(JSONObject json) {
        if (json == null) return 0;
        if (json.has("mediaSessionId")) {
            this.mediaSessionId = json.optLong("mediaSessionId", this.mediaSessionId);
        }
        if (json.has("playbackRate")) {
            this.playbackRate = json.optDouble("playbackRate", 1.0);
        }
        if (json.has("playerState")) {
            String ps = json.optString("playerState", "IDLE");
            switch (ps) {
                case "PLAYING":
                    this.playerState = PLAYER_STATE_PLAYING;
                    break;
                case "PAUSED":
                    this.playerState = PLAYER_STATE_PAUSED;
                    break;
                case "BUFFERING":
                    this.playerState = PLAYER_STATE_BUFFERING;
                    break;
                case "LOADING":
                    this.playerState = PLAYER_STATE_LOADING;
                    break;
                case "IDLE":
                    this.playerState = PLAYER_STATE_IDLE;
                    break;
                default:
                    this.playerState = PLAYER_STATE_UNKNOWN;
                    break;
            }
        }
        if (json.has("idleReason")) {
            String ir = json.optString("idleReason", "");
            switch (ir) {
                case "FINISHED":
                    this.idleReason = IDLE_REASON_FINISHED;
                    break;
                case "CANCELLED":
                case "CANCELED":
                    this.idleReason = IDLE_REASON_CANCELED;
                    break;
                case "INTERRUPTED":
                    this.idleReason = IDLE_REASON_INTERRUPTED;
                    break;
                case "ERROR":
                    this.idleReason = IDLE_REASON_ERROR;
                    break;
                default:
                    this.idleReason = IDLE_REASON_NONE;
                    break;
            }
        } else if (this.playerState != PLAYER_STATE_IDLE) {
            this.idleReason = IDLE_REASON_NONE;
        }
        if (json.has("currentTime")) {
            this.streamPosition = (long) (json.optDouble("currentTime", 0.0) * 1000.0);
        }
        if (json.has("supportedMediaCommands")) {
            this.supportedMediaCommands = json.optLong("supportedMediaCommands", 0L);
        }
        JSONObject vol = json.optJSONObject("volume");
        if (vol != null) {
            if (vol.has("level")) this.streamVolume = vol.optDouble("level", this.streamVolume);
            if (vol.has("muted")) this.isMute = vol.optBoolean("muted", this.isMute);
        }
        if (json.has("currentItemId")) {
            this.currentItemId = json.optInt("currentItemId", 0);
        }
        if (json.has("preloadedItemId")) {
            this.preloadedItemId = json.optInt("preloadedItemId", 0);
        }
        if (json.has("loadingItemId")) {
            this.loadingItemId = json.optInt("loadingItemId", 0);
        }
        JSONObject mediaObj = json.optJSONObject("media");
        if (mediaObj != null) {
            this.mediaInfo = MediaInfo.fromJson(mediaObj);
        }
        JSONObject cd = json.optJSONObject("customData");
        if (cd != null) {
            this.customData = cd;
            this.customDataJson = cd.toString();
        }
        return 1;
    }

    public static final Creator<MediaStatus> CREATOR = new AutoCreator<>(MediaStatus.class);
}
