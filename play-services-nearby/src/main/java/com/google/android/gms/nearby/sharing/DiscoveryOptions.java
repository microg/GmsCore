/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing;

import androidx.annotation.NonNull;

import org.microg.safeparcel.AutoSafeParcelable;

public class DiscoveryOptions extends AutoSafeParcelable {
    public @interface DiscoveryMode {
        int NORMAL = 0;
        int FAST_INIT = 1;
    }

    @Field(1)
    private int discoveryMode;

    private DiscoveryOptions() {
    }

    private DiscoveryOptions(int discoveryMode) {
        this.discoveryMode = discoveryMode;
    }

    @DiscoveryMode
    public int getDiscoveryMode() {
        return discoveryMode;
    }

    public static class Builder {
        private int discoveryMode = DiscoveryMode.NORMAL;

        public Builder setDiscoveryMode(@DiscoveryMode int discoveryMode) {
            this.discoveryMode = discoveryMode;
            return this;
        }

        @NonNull
        public DiscoveryOptions build() {
            return new DiscoveryOptions(discoveryMode);
        }
    }

    public static final Creator<DiscoveryOptions> CREATOR = new AutoCreator<>(DiscoveryOptions.class);
}
