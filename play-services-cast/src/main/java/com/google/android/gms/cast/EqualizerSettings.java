/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast;

import org.microg.safeparcel.AutoSafeParcelable;

import java.util.Objects;

public class EqualizerSettings extends AutoSafeParcelable {
    @Field(2)
    private EqualizerBandSettings lowShelf;
    @Field(3)
    private EqualizerBandSettings highShelf;

    public EqualizerSettings() {
    }

    public EqualizerSettings(EqualizerBandSettings lowShelf, EqualizerBandSettings highShelf) {
        this.lowShelf = lowShelf;
        this.highShelf = highShelf;
    }

    public EqualizerBandSettings getLowShelf() {
        return lowShelf;
    }

    public EqualizerBandSettings getHighShelf() {
        return highShelf;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof EqualizerSettings)) return false;
        EqualizerSettings other = (EqualizerSettings) obj;
        return Objects.equals(lowShelf, other.lowShelf) && Objects.equals(highShelf, other.highShelf);
    }

    @Override
    public int hashCode() {
        return Objects.hash(lowShelf, highShelf);
    }

    public static final Creator<EqualizerSettings> CREATOR = new AutoCreator<>(EqualizerSettings.class);
}
