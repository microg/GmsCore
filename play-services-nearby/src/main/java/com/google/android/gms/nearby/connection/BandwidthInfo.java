/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import org.microg.gms.common.PublicApi;

@PublicApi
public final class BandwidthInfo {
    public @interface Quality {
        int UNKNOWN = 0;
        int LOW = 1;
        int MEDIUM = 2;
        int HIGH = 3;
    }

    private final int quality;

    public BandwidthInfo(int quality) {
        this.quality = quality;
    }

    public int getQuality() {
        return quality;
    }
}
