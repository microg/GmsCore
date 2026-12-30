/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast;

import org.microg.safeparcel.AutoSafeParcelable;

import java.util.Objects;

public class EqualizerBandSettings extends AutoSafeParcelable {
    @Field(2)
    private float frequency;
    @Field(3)
    private float gainDb;
    @Field(4)
    private float qualityFactor;

    public EqualizerBandSettings() {
    }

    public EqualizerBandSettings(float frequency, float gainDb, float qualityFactor) {
        this.frequency = frequency;
        this.gainDb = gainDb;
        this.qualityFactor = qualityFactor;
    }

    public float getFrequency() {
        return frequency;
    }

    public float getGainDb() {
        return gainDb;
    }

    public float getQualityFactor() {
        return qualityFactor;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof EqualizerBandSettings)) return false;
        EqualizerBandSettings other = (EqualizerBandSettings) obj;
        return Float.compare(frequency, other.frequency) == 0
                && Float.compare(gainDb, other.gainDb) == 0
                && Float.compare(qualityFactor, other.qualityFactor) == 0;
    }

    @Override
    public int hashCode() {
        return Objects.hash(frequency, gainDb, qualityFactor);
    }

    public static final Creator<EqualizerBandSettings> CREATOR = new AutoCreator<>(EqualizerBandSettings.class);
}
