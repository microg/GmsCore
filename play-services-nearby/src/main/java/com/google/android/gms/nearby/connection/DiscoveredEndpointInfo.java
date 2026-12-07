/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import org.microg.gms.common.PublicApi;

@PublicApi
public final class DiscoveredEndpointInfo {
    private final String serviceId;
    private final String endpointName;
    private final byte[] endpointInfo;

    public DiscoveredEndpointInfo(String serviceId, String endpointName) {
        this.serviceId = serviceId == null ? "" : serviceId;
        this.endpointName = endpointName == null ? "" : endpointName;
        this.endpointInfo = this.endpointName.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    public String getServiceId() {
        return serviceId;
    }

    public String getEndpointName() {
        return endpointName;
    }

    public byte[] getEndpointInfo() {
        return endpointInfo.clone();
    }
}
