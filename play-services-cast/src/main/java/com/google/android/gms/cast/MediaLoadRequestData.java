/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.microg.gms.common.PublicApi;
import org.microg.safeparcel.AutoSafeParcelable;

@PublicApi
public class MediaLoadRequestData extends AutoSafeParcelable {

    @Field(2)
    private MediaInfo mediaInfo;
    @Field(4)
    private Boolean autoplay = Boolean.TRUE;
    @Field(5)
    private long currentTime = -1L;
    @Field(6)
    private double playbackRate = 1.0;
    @Field(7)
    private long[] activeTrackIds;
    @Field(8)
    private String customDataJson;
    @Field(9)
    private String credentials;
    @Field(10)
    private String credentialsType;
    @Field(13)
    private long requestId;

    private transient JSONObject customData;

    public MediaLoadRequestData() {
    }

    public MediaInfo getMediaInfo() {
        return mediaInfo;
    }

    public Boolean getAutoplay() {
        return autoplay;
    }

    public long getCurrentTime() {
        return currentTime;
    }

    public double getPlaybackRate() {
        return playbackRate;
    }

    public long[] getActiveTrackIds() {
        return activeTrackIds;
    }

    public String getCredentials() {
        return credentials;
    }

    public String getCredentialsType() {
        return credentialsType;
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

    public JSONObject toJson(long outgoingRequestId) {
        JSONObject json = new JSONObject();
        try {
            json.put("type", "LOAD");
            json.put("requestId", outgoingRequestId);
            if (mediaInfo != null) {
                json.put("media", mediaInfo.toJson());
            }
            if (autoplay != null) {
                json.put("autoplay", autoplay.booleanValue());
            }
            if (currentTime >= 0) {
                json.put("currentTime", currentTime / 1000.0);
            }
            json.put("playbackRate", playbackRate > 0 ? playbackRate : 1.0);
            if (activeTrackIds != null) {
                JSONArray tracks = new JSONArray();
                for (long id : activeTrackIds) {
                    tracks.put(id);
                }
                json.put("activeTrackIds", tracks);
            }
            if (credentials != null) json.put("credentials", credentials);
            if (credentialsType != null) json.put("credentialsType", credentialsType);
            JSONObject cd = getCustomData();
            if (cd != null) json.put("customData", cd);
        } catch (JSONException ignored) {
        }
        return json;
    }

    public static class Builder {
        private final MediaLoadRequestData target = new MediaLoadRequestData();

        public Builder setMediaInfo(MediaInfo mediaInfo) {
            target.mediaInfo = mediaInfo;
            return this;
        }

        public Builder setAutoplay(Boolean autoplay) {
            target.autoplay = autoplay;
            return this;
        }

        public Builder setCurrentTime(long currentTime) {
            target.currentTime = currentTime;
            return this;
        }

        public Builder setPlaybackRate(double playbackRate) {
            target.playbackRate = playbackRate;
            return this;
        }

        public Builder setActiveTrackIds(long[] activeTrackIds) {
            target.activeTrackIds = activeTrackIds;
            return this;
        }

        public Builder setCustomData(JSONObject customData) {
            target.customData = customData;
            target.customDataJson = customData != null ? customData.toString() : null;
            return this;
        }

        public Builder setCredentials(String credentials) {
            target.credentials = credentials;
            return this;
        }

        public Builder setCredentialsType(String credentialsType) {
            target.credentialsType = credentialsType;
            return this;
        }

        public MediaLoadRequestData build() {
            return target;
        }
    }

    public static final Creator<MediaLoadRequestData> CREATOR = new AutoCreator<>(MediaLoadRequestData.class);
}
