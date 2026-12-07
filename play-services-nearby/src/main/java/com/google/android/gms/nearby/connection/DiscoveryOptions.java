/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import androidx.annotation.NonNull;

import org.microg.safeparcel.AutoSafeParcelable;

public final class DiscoveryOptions extends AutoSafeParcelable {
    @Field(1)
    private Strategy strategy;
    @Field(4)
    private boolean lowPower = false;

    private DiscoveryOptions() {
        this.strategy = Strategy.P2P_CLUSTER;
    }

    private DiscoveryOptions(Builder builder) {
        this.strategy = builder.strategy;
        this.lowPower = builder.lowPower;
    }

    @NonNull
    public Strategy getStrategy() {
        return strategy != null ? strategy : Strategy.P2P_CLUSTER;
    }

    public boolean isLowPower() {
        return lowPower;
    }

    public static final class Builder {
        private Strategy strategy = Strategy.P2P_CLUSTER;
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
        public Builder setLowPower(boolean lowPower) {
            this.lowPower = lowPower;
            return this;
        }

        @NonNull
        public DiscoveryOptions build() {
            return new DiscoveryOptions(this);
        }
    }

    public static final Creator<DiscoveryOptions> CREATOR = new AutoCreator<>(DiscoveryOptions.class);
}
