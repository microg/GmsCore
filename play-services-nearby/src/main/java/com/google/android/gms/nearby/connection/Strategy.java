/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import org.microg.safeparcel.AutoSafeParcelable;

import java.util.Objects;

public final class Strategy extends AutoSafeParcelable {
    public static final Strategy P2P_CLUSTER = new Strategy(1, 3);
    public static final Strategy P2P_STAR = new Strategy(1, 2);
    public static final Strategy P2P_POINT_TO_POINT = new Strategy(1, 1);

    @Field(3)
    private int connectionType;
    @Field(4)
    private int topology;

    private Strategy() {
    }

    private Strategy(int connectionType, int topology) {
        this.connectionType = connectionType;
        this.topology = topology;
    }

    public int getConnectionType() {
        return connectionType;
    }

    public int getTopology() {
        return topology;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Strategy)) return false;
        Strategy that = (Strategy) o;
        return connectionType == that.connectionType && topology == that.topology;
    }

    @Override
    public int hashCode() {
        return Objects.hash(connectionType, topology);
    }

    public static final Creator<Strategy> CREATOR = new AutoCreator<>(Strategy.class);
}
