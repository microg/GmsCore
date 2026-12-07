/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import android.os.Parcel;
import android.os.Parcelable;

import org.microg.gms.common.PublicApi;

@PublicApi
public final class AdvertisingOptions implements Parcelable {
    public static final Parcelable.Creator<AdvertisingOptions> CREATOR = new Parcelable.Creator<AdvertisingOptions>() {
        @Override
        public AdvertisingOptions createFromParcel(Parcel source) {
            Strategy strategy = source.readParcelable(Strategy.class.getClassLoader());
            AdvertisingOptions options = new AdvertisingOptions(strategy == null ? Strategy.P2P_STAR : strategy);
            options.lowPower = source.readInt() != 0;
            return options;
        }

        @Override
        public AdvertisingOptions[] newArray(int size) {
            return new AdvertisingOptions[size];
        }
    };

    private final Strategy strategy;
    private boolean lowPower;

    @Deprecated
    public AdvertisingOptions(Strategy strategy) {
        this.strategy = strategy == null ? Strategy.P2P_STAR : strategy;
    }

    private AdvertisingOptions(Strategy strategy, boolean lowPower) {
        this.strategy = strategy;
        this.lowPower = lowPower;
    }

    public Strategy getStrategy() {
        return strategy;
    }

    public boolean getLowPower() {
        return lowPower;
    }

    @Deprecated
    public boolean getDisruptiveUpgrade() {
        return true;
    }

    public int getConnectionType() {
        return 0;
    }

    public static String convertConnectionTypeToString(int connectionType) {
        return String.valueOf(connectionType);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AdvertisingOptions)) return false;
        AdvertisingOptions other = (AdvertisingOptions) o;
        return lowPower == other.lowPower && strategy.equals(other.strategy);
    }

    @Override
    public int hashCode() {
        return 31 * strategy.hashCode() + (lowPower ? 1 : 0);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeParcelable(strategy, flags);
        dest.writeInt(lowPower ? 1 : 0);
    }

    public static final class Builder {
        private Strategy strategy = Strategy.P2P_STAR;
        private boolean lowPower;

        public Builder setStrategy(Strategy strategy) {
            if (strategy != null) this.strategy = strategy;
            return this;
        }

        public Builder setLowPower(boolean lowPower) {
            this.lowPower = lowPower;
            return this;
        }

        public AdvertisingOptions build() {
            return new AdvertisingOptions(strategy, lowPower);
        }
    }
}
