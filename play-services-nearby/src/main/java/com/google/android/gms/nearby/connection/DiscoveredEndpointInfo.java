/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import androidx.annotation.NonNull;

import java.nio.charset.StandardCharsets;

public final class DiscoveredEndpointInfo {
    private final String serviceId;
    private final String endpointName;
    private final byte[] endpointInfo;

    public DiscoveredEndpointInfo(@NonNull String serviceId, @NonNull String endpointName) {
        this.serviceId = serviceId;
        this.endpointName = endpointName;
        this.endpointInfo = endpointName.getBytes(StandardCharsets.UTF_8);
    }

    public DiscoveredEndpointInfo(@NonNull String serviceId, @NonNull byte[] endpointInfo) {
        this.serviceId = serviceId;
        this.endpointInfo = endpointInfo.clone();
        this.endpointName = new String(this.endpointInfo, StandardCharsets.UTF_8);
    }

    @NonNull
    public String getServiceId() {
        return serviceId;
    }

    @NonNull
    public String getEndpointName() {
        return endpointName;
    }

    @NonNull
    public byte[] getEndpointInfo() {
        return endpointInfo.clone();
    }
}
