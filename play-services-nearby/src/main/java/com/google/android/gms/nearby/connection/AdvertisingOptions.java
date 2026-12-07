/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.microg.safeparcel.AutoSafeParcelable;

public final class AdvertisingOptions extends AutoSafeParcelable {
    @Field(1)
    private Strategy strategy;
    @Field(2)
    private boolean autoUpgradeBandwidth = true;
    @Field(3)
    private boolean enforceTopologyConstraints = true;
    @Field(4)
    private boolean lowPower = false;

    private AdvertisingOptions() {
        this.strategy = Strategy.P2P_CLUSTER;
    }

    private AdvertisingOptions(Builder builder) {
        this.strategy = builder.strategy;
        this.autoUpgradeBandwidth = builder.autoUpgradeBandwidth;
        this.enforceTopologyConstraints = builder.enforceTopologyConstraints;
        this.lowPower = builder.lowPower;
    }

    @NonNull
    public Strategy getStrategy() {
        return strategy != null ? strategy : Strategy.P2P_CLUSTER;
    }

    public boolean getAutoUpgradeBandwidth() {
        return autoUpgradeBandwidth;
    }

    public boolean getEnforceTopologyConstraints() {
        return enforceTopologyConstraints;
    }

    public boolean isLowPower() {
        return lowPower;
    }

    public static final class Builder {
        private Strategy strategy = Strategy.P2P_CLUSTER;
        private boolean autoUpgradeBandwidth = true;
        private boolean enforceTopologyConstraints = true;
        private boolean lowPower = false;

        public Builder() {
        }

        public Builder(@NonNull Strategy strategy) {
            this.strategy = strategy;
        }

        @NonNull
        public Builder setStrategy(@NonNull Strategy strategy) {
            this.strategy = strategy;
            return this;
        }

        @NonNull
        public Builder setAutoUpgradeBandwidth(boolean autoUpgradeBandwidth) {
            this.autoUpgradeBandwidth = autoUpgradeBandwidth;
            return this;
        }

        @NonNull
        public Builder setEnforceTopologyConstraints(boolean enforceTopologyConstraints) {
            this.enforceTopologyConstraints = enforceTopologyConstraints;
            return this;
        }

        @NonNull
        public Builder setLowPower(boolean lowPower) {
            this.lowPower = lowPower;
            return this;
        }

        @NonNull
        public AdvertisingOptions build() {
            return new AdvertisingOptions(this);
        }

        @Nullable
        @Override
        public String toString() {
            return "AdvertisingOptions.Builder";
        }
    }

    public static final Creator<AdvertisingOptions> CREATOR = new AutoCreator<>(AdvertisingOptions.class);
}
