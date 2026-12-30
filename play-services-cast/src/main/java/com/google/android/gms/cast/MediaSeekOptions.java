/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast;

import org.json.JSONObject;
import org.microg.gms.common.PublicApi;

import java.util.Objects;

@PublicApi
public class MediaSeekOptions {
    public static final int RESUME_STATE_UNCHANGED = 0;
    public static final int RESUME_STATE_PLAY = 1;
    public static final int RESUME_STATE_PAUSE = 2;

    private final long position;
    private final int resumeState;
    private final boolean isSeekToInfinite;
    private final JSONObject customData;

    private MediaSeekOptions(long position, int resumeState, boolean isSeekToInfinite, JSONObject customData) {
        this.position = position;
        this.resumeState = resumeState;
        this.isSeekToInfinite = isSeekToInfinite;
        this.customData = customData;
    }

    public long getPosition() {
        return position;
    }

    public int getResumeState() {
        return resumeState;
    }

    public boolean isSeekToInfinite() {
        return isSeekToInfinite;
    }

    public JSONObject getCustomData() {
        return customData;
    }

    public static class Builder {
        private long position;
        private int resumeState = RESUME_STATE_UNCHANGED;
        private boolean isSeekToInfinite;
        private JSONObject customData;

        public Builder setPosition(long position) {
            this.position = position;
            return this;
        }

        public Builder setResumeState(int resumeState) {
            this.resumeState = resumeState;
            return this;
        }

        public Builder setIsSeekToInfinite(boolean isSeekToInfinite) {
            this.isSeekToInfinite = isSeekToInfinite;
            return this;
        }

        public Builder setCustomData(JSONObject customData) {
            this.customData = customData;
            return this;
        }

        public MediaSeekOptions build() {
            return new MediaSeekOptions(position, resumeState, isSeekToInfinite, customData);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof MediaSeekOptions)) return false;
        MediaSeekOptions that = (MediaSeekOptions) o;
        return position == that.position
                && resumeState == that.resumeState
                && isSeekToInfinite == that.isSeekToInfinite;
    }

    @Override
    public int hashCode() {
        return Objects.hash(position, resumeState, isSeekToInfinite);
    }
}
