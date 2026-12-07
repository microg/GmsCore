/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import org.microg.gms.common.PublicApi;

@PublicApi
public final class AdvertisingOptions {
    private final Strategy strategy;

    private AdvertisingOptions(Strategy strategy) {
        this.strategy = strategy;
    }

    public Strategy getStrategy() {
        return strategy;
    }

    public static final class Builder {
        private Strategy strategy = Strategy.P2P_STAR;

        public Builder setStrategy(Strategy strategy) {
            if (strategy != null) this.strategy = strategy;
            return this;
        }

        public AdvertisingOptions build() {
            return new AdvertisingOptions(strategy);
        }
    }
}
