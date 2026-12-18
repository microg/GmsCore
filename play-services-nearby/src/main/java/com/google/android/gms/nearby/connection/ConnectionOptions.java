/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import android.os.Parcel;
import android.os.Parcelable;

import org.microg.gms.common.PublicApi;

@PublicApi
public final class ConnectionOptions implements Parcelable {
    public static final Parcelable.Creator<ConnectionOptions> CREATOR = new Parcelable.Creator<ConnectionOptions>() {
        @Override
        public ConnectionOptions createFromParcel(Parcel source) {
            return new ConnectionOptions(source.readInt() != 0);
        }

        @Override
        public ConnectionOptions[] newArray(int size) {
            return new ConnectionOptions[size];
        }
    };

    private final boolean lowPower;

    private ConnectionOptions(boolean lowPower) {
        this.lowPower = lowPower;
    }

    public boolean getLowPower() {
        return lowPower;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ConnectionOptions)) return false;
        return lowPower == ((ConnectionOptions) o).lowPower;
    }

    @Override
    public int hashCode() {
        return lowPower ? 1 : 0;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeInt(lowPower ? 1 : 0);
    }

    public static final class Builder {
        private boolean lowPower;

        public Builder setLowPower(boolean lowPower) {
            this.lowPower = lowPower;
            return this;
        }

        public ConnectionOptions build() {
            return new ConnectionOptions(lowPower);
        }
    }
}
