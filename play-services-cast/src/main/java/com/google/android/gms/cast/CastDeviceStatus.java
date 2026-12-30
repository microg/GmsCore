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

package com.google.android.gms.cast;

import org.microg.safeparcel.AutoSafeParcelable;

import java.util.Objects;

public class CastDeviceStatus extends AutoSafeParcelable {

    @Field(2)
    private double volume = Double.NaN;
    @Field(3)
    private boolean mute;
    @Field(4)
    private int activeInputState = Cast.ACTIVE_INPUT_STATE_UNKNOWN;
    @Field(5)
    private ApplicationMetadata applicationMetadata;
    @Field(6)
    private int standbyState = Cast.STANDBY_STATE_UNKNOWN;
    @Field(7)
    private EqualizerSettings equalizerSettings;
    @Field(8)
    private double stepInterval = 0.05;

    public CastDeviceStatus() {
    }

    public CastDeviceStatus(double volume, boolean mute, int activeInputState, ApplicationMetadata applicationMetadata, int standbyState) {
        this(volume, mute, activeInputState, applicationMetadata, standbyState, null, 0.05);
    }

    public CastDeviceStatus(
            double volume, boolean mute, int activeInputState,
            ApplicationMetadata applicationMetadata, int standbyState,
            EqualizerSettings equalizerSettings, double stepInterval) {
        this.volume = volume;
        this.mute = mute;
        this.activeInputState = activeInputState;
        this.applicationMetadata = applicationMetadata;
        this.standbyState = standbyState;
        this.equalizerSettings = equalizerSettings;
        this.stepInterval = stepInterval;
    }

    public double getVolume() {
        return volume;
    }

    public boolean isMute() {
        return mute;
    }

    public int getActiveInputState() {
        return activeInputState;
    }

    public ApplicationMetadata getApplicationMetadata() {
        return applicationMetadata;
    }

    public int getStandbyState() {
        return standbyState;
    }

    public EqualizerSettings getEqualizerSettings() {
        return equalizerSettings;
    }

    public double getStepInterval() {
        return stepInterval;
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) return true;
        if (!(obj instanceof CastDeviceStatus)) return false;
        CastDeviceStatus other = (CastDeviceStatus) obj;
        return Double.compare(volume, other.volume) == 0
                && mute == other.mute
                && activeInputState == other.activeInputState
                && Objects.equals(applicationMetadata, other.applicationMetadata)
                && standbyState == other.standbyState
                && Objects.equals(equalizerSettings, other.equalizerSettings)
                && Double.compare(stepInterval, other.stepInterval) == 0;
    }

    @Override
    public int hashCode() {
        return Objects.hash(volume, mute, activeInputState, applicationMetadata, standbyState, equalizerSettings, stepInterval);
    }

    public static final Creator<CastDeviceStatus> CREATOR = new AutoCreator<>(CastDeviceStatus.class);
}
