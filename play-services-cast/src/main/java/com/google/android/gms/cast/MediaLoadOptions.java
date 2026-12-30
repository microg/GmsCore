/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast;

import org.json.JSONObject;
import org.microg.gms.common.PublicApi;

@PublicApi
public class MediaLoadOptions {
    public static final double PLAYBACK_RATE_MIN = 0.5;
    public static final double PLAYBACK_RATE_MAX = 2.0;

    private final boolean autoplay;
    private final long playPosition;
    private final double playbackRate;
    private final long[] activeTrackIds;
    private final JSONObject customData;
    private final String credentials;
    private final String credentialsType;

    private MediaLoadOptions(
            boolean autoplay,
            long playPosition,
            double playbackRate,
            long[] activeTrackIds,
            JSONObject customData,
            String credentials,
            String credentialsType) {
        this.autoplay = autoplay;
        this.playPosition = playPosition;
        this.playbackRate = playbackRate;
        this.activeTrackIds = activeTrackIds;
        this.customData = customData;
        this.credentials = credentials;
        this.credentialsType = credentialsType;
    }

    public boolean getAutoplay() {
        return autoplay;
    }

    public long getPlayPosition() {
        return playPosition;
    }

    public double getPlaybackRate() {
        return playbackRate;
    }

    public long[] getActiveTrackIds() {
        return activeTrackIds;
    }

    public JSONObject getCustomData() {
        return customData;
    }

    public String getCredentials() {
        return credentials;
    }

    public String getCredentialsType() {
        return credentialsType;
    }

    public static class Builder {
        private boolean autoplay = true;
        private long playPosition = -1L;
        private double playbackRate = 1.0;
        private long[] activeTrackIds;
        private JSONObject customData;
        private String credentials;
        private String credentialsType;

        public Builder setAutoplay(boolean autoplay) {
            this.autoplay = autoplay;
            return this;
        }

        public Builder setPlayPosition(long playPosition) {
            this.playPosition = playPosition;
            return this;
        }

        public Builder setPlaybackRate(double playbackRate) {
            this.playbackRate = playbackRate;
            return this;
        }

        public Builder setActiveTrackIds(long[] activeTrackIds) {
            this.activeTrackIds = activeTrackIds;
            return this;
        }

        public Builder setCustomData(JSONObject customData) {
            this.customData = customData;
            return this;
        }

        public Builder setCredentials(String credentials) {
            this.credentials = credentials;
            return this;
        }

        public Builder setCredentialsType(String credentialsType) {
            this.credentialsType = credentialsType;
            return this;
        }

        public MediaLoadOptions build() {
            return new MediaLoadOptions(
                    autoplay, playPosition, playbackRate, activeTrackIds, customData, credentials, credentialsType);
        }
    }
}
