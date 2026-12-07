/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import org.microg.gms.common.PublicApi;

@PublicApi
public final class Strategy {
    public static final Strategy P2P_CLUSTER = new Strategy("P2P_CLUSTER");
    public static final Strategy P2P_STAR = new Strategy("P2P_STAR");
    public static final Strategy P2P_POINT_TO_POINT = new Strategy("P2P_POINT_TO_POINT");

    private final String name;

    private Strategy(String name) {
        this.name = name;
    }

    @Override
    public String toString() {
        return name;
    }
}
