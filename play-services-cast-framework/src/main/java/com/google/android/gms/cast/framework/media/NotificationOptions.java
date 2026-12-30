/*
 * SPDX-FileCopyrightText: 2022 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework.media;

import android.os.IBinder;

import org.microg.gms.common.PublicApi;
import org.microg.safeparcel.AutoSafeParcelable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@PublicApi
public class NotificationOptions extends AutoSafeParcelable {
    public static final long SKIP_STEP_TEN_SECONDS_IN_MS = 10000L;
    public static final long SKIP_STEP_THIRTY_SECONDS_IN_MS = 30000L;

    @Field(value = 2, subClass = String.class)
    private List<String> actions = new ArrayList<>(Arrays.asList(
            MediaIntentReceiver.ACTION_TOGGLE_PLAYBACK,
            MediaIntentReceiver.ACTION_STOP_CASTING
    ));
    @Field(3)
    private int[] compatActionIndices = new int[]{0, 1};
    @Field(4)
    private long skipStepMs = SKIP_STEP_TEN_SECONDS_IN_MS;
    @Field(5)
    private String targetActivityClassName;
    @Field(6)
    private int smallIconDrawableResId;
    @Field(7)
    private int stopLiveStreamDrawableResId;
    @Field(8)
    private int pauseDrawableResId;
    @Field(9)
    private int playDrawableResId;
    @Field(10)
    private int skipNextDrawableResId;
    @Field(11)
    private int skipPrevDrawableResId;
    @Field(12)
    private int forwardDrawableResId;
    @Field(13)
    private int forward10DrawableResId;
    @Field(14)
    private int forward30DrawableResId;
    @Field(15)
    private int rewindDrawableResId;
    @Field(16)
    private int rewind10DrawableResId;
    @Field(17)
    private int rewind30DrawableResId;
    @Field(18)
    private int disconnectDrawableResId;
    @Field(19)
    private int imageSizeDimenResId;
    @Field(20)
    private int castingToDeviceStringResId;
    @Field(21)
    private int stopLiveStreamTitleResId;
    @Field(22)
    private int pauseTitleResId;
    @Field(23)
    private int playTitleResId;
    @Field(24)
    private int skipNextTitleResId;
    @Field(25)
    private int skipPrevTitleResId;
    @Field(26)
    private int forwardTitleResId;
    @Field(27)
    private int forward10TitleResId;
    @Field(28)
    private int forward30TitleResId;
    @Field(29)
    private int rewindTitleResId;
    @Field(30)
    private int rewind10TitleResId;
    @Field(31)
    private int rewind30TitleResId;
    @Field(32)
    private int disconnectTitleResId;
    @Field(33)
    private IBinder notificationActionsProviderBinder;
    @Field(34)
    private boolean skipToPrevSlotReserved;
    @Field(35)
    private boolean skipToNextSlotReserved;

    public NotificationOptions() {
    }

    public List<String> getActions() {
        return actions != null ? Collections.unmodifiableList(actions) : Collections.emptyList();
    }

    public int[] getCompatActionIndices() {
        return compatActionIndices != null ? compatActionIndices.clone() : new int[0];
    }

    public long getSkipStepMs() {
        return skipStepMs;
    }

    public String getTargetActivityClassName() {
        return targetActivityClassName;
    }

    public int getSmallIconDrawableResId() {
        return smallIconDrawableResId;
    }

    public int getStopLiveStreamDrawableResId() {
        return stopLiveStreamDrawableResId;
    }

    public int getPauseDrawableResId() {
        return pauseDrawableResId;
    }

    public int getPlayDrawableResId() {
        return playDrawableResId;
    }

    public int getSkipNextDrawableResId() {
        return skipNextDrawableResId;
    }

    public int getSkipPrevDrawableResId() {
        return skipPrevDrawableResId;
    }

    public int getForwardDrawableResId() {
        return forwardDrawableResId;
    }

    public int getForward10DrawableResId() {
        return forward10DrawableResId;
    }

    public int getForward30DrawableResId() {
        return forward30DrawableResId;
    }

    public int getRewindDrawableResId() {
        return rewindDrawableResId;
    }

    public int getRewind10DrawableResId() {
        return rewind10DrawableResId;
    }

    public int getRewind30DrawableResId() {
        return rewind30DrawableResId;
    }

    public int getDisconnectDrawableResId() {
        return disconnectDrawableResId;
    }

    public int getCastingToDeviceStringResId() {
        return castingToDeviceStringResId;
    }

    public int getStopLiveStreamTitleResId() {
        return stopLiveStreamTitleResId;
    }

    public IBinder getNotificationActionsProviderBinder() {
        return notificationActionsProviderBinder;
    }

    public static final class Builder {
        private List<String> actions = new ArrayList<>(Arrays.asList(
                MediaIntentReceiver.ACTION_TOGGLE_PLAYBACK,
                MediaIntentReceiver.ACTION_STOP_CASTING
        ));
        private int[] compatActionIndices = new int[]{0, 1};
        private long skipStepMs = SKIP_STEP_TEN_SECONDS_IN_MS;
        private String targetActivityClassName;
        private int smallIconDrawableResId;
        private int stopLiveStreamDrawableResId;
        private int pauseDrawableResId;
        private int playDrawableResId;
        private int skipNextDrawableResId;
        private int skipPrevDrawableResId;
        private int forwardDrawableResId;
        private int forward10DrawableResId;
        private int forward30DrawableResId;
        private int rewindDrawableResId;
        private int rewind10DrawableResId;
        private int rewind30DrawableResId;
        private int disconnectDrawableResId;
        private boolean skipToPrevSlotReserved;
        private boolean skipToNextSlotReserved;

        public Builder setActions(List<String> actions, int[] compatActionIndices) {
            this.actions = actions != null ? new ArrayList<>(actions) : new ArrayList<>();
            this.compatActionIndices = compatActionIndices != null ? compatActionIndices.clone() : new int[0];
            return this;
        }

        public Builder setSkipStepMs(long skipStepMs) {
            this.skipStepMs = skipStepMs;
            return this;
        }

        public Builder setTargetActivityClassName(String targetActivityClassName) {
            this.targetActivityClassName = targetActivityClassName;
            return this;
        }

        public Builder setSmallIconDrawableResId(int resId) {
            this.smallIconDrawableResId = resId;
            return this;
        }

        public Builder setStopLiveStreamDrawableResId(int resId) {
            this.stopLiveStreamDrawableResId = resId;
            return this;
        }

        public Builder setPauseDrawableResId(int resId) {
            this.pauseDrawableResId = resId;
            return this;
        }

        public Builder setPlayDrawableResId(int resId) {
            this.playDrawableResId = resId;
            return this;
        }

        public Builder setSkipNextDrawableResId(int resId) {
            this.skipNextDrawableResId = resId;
            return this;
        }

        public Builder setSkipPrevDrawableResId(int resId) {
            this.skipPrevDrawableResId = resId;
            return this;
        }

        public Builder setForwardDrawableResId(int resId) {
            this.forwardDrawableResId = resId;
            return this;
        }

        public Builder setForward10DrawableResId(int resId) {
            this.forward10DrawableResId = resId;
            return this;
        }

        public Builder setForward30DrawableResId(int resId) {
            this.forward30DrawableResId = resId;
            return this;
        }

        public Builder setRewindDrawableResId(int resId) {
            this.rewindDrawableResId = resId;
            return this;
        }

        public Builder setRewind10DrawableResId(int resId) {
            this.rewind10DrawableResId = resId;
            return this;
        }

        public Builder setRewind30DrawableResId(int resId) {
            this.rewind30DrawableResId = resId;
            return this;
        }

        public Builder setDisconnectDrawableResId(int resId) {
            this.disconnectDrawableResId = resId;
            return this;
        }

        public Builder setSkipToPrevSlotReserved(boolean reserved) {
            this.skipToPrevSlotReserved = reserved;
            return this;
        }

        public Builder setSkipToNextSlotReserved(boolean reserved) {
            this.skipToNextSlotReserved = reserved;
            return this;
        }

        public NotificationOptions build() {
            NotificationOptions opts = new NotificationOptions();
            opts.actions = new ArrayList<>(this.actions);
            opts.compatActionIndices = this.compatActionIndices != null ? this.compatActionIndices.clone() : new int[0];
            opts.skipStepMs = this.skipStepMs;
            opts.targetActivityClassName = this.targetActivityClassName;
            opts.smallIconDrawableResId = this.smallIconDrawableResId;
            opts.stopLiveStreamDrawableResId = this.stopLiveStreamDrawableResId;
            opts.pauseDrawableResId = this.pauseDrawableResId;
            opts.playDrawableResId = this.playDrawableResId;
            opts.skipNextDrawableResId = this.skipNextDrawableResId;
            opts.skipPrevDrawableResId = this.skipPrevDrawableResId;
            opts.forwardDrawableResId = this.forwardDrawableResId;
            opts.forward10DrawableResId = this.forward10DrawableResId;
            opts.forward30DrawableResId = this.forward30DrawableResId;
            opts.rewindDrawableResId = this.rewindDrawableResId;
            opts.rewind10DrawableResId = this.rewind10DrawableResId;
            opts.rewind30DrawableResId = this.rewind30DrawableResId;
            opts.disconnectDrawableResId = this.disconnectDrawableResId;
            opts.skipToPrevSlotReserved = this.skipToPrevSlotReserved;
            opts.skipToNextSlotReserved = this.skipToNextSlotReserved;
            return opts;
        }
    }

    public static final Creator<NotificationOptions> CREATOR = new AutoCreator<>(NotificationOptions.class);
}
