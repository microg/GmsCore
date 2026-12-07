/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import android.os.Parcel;
import android.os.Parcelable;

import org.microg.gms.common.PublicApi;

@PublicApi
public final class Strategy implements Parcelable {
    public static final Strategy P2P_CLUSTER = new Strategy("P2P_CLUSTER");
    public static final Strategy P2P_STAR = new Strategy("P2P_STAR");
    public static final Strategy P2P_POINT_TO_POINT = new Strategy("P2P_POINT_TO_POINT");

    public static final Parcelable.Creator<Strategy> CREATOR = new Parcelable.Creator<Strategy>() {
        @Override
        public Strategy createFromParcel(Parcel source) {
            String name = source.readString();
            if ("P2P_CLUSTER".equals(name)) return P2P_CLUSTER;
            if ("P2P_STAR".equals(name)) return P2P_STAR;
            if ("P2P_POINT_TO_POINT".equals(name)) return P2P_POINT_TO_POINT;
            return new Strategy(name == null ? "" : name);
        }

        @Override
        public Strategy[] newArray(int size) {
            return new Strategy[size];
        }
    };

    private final String name;

    private Strategy(String name) {
        this.name = name;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Strategy)) return false;
        return name.equals(((Strategy) o).name);
    }

    @Override
    public int hashCode() {
        return name.hashCode();
    }

    @Override
    public String toString() {
        return name;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeString(name);
    }
}
