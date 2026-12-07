/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import org.microg.gms.common.PublicApi;

@PublicApi
public class DiscoveredEndpointInfo {
    private final String endpointId;
    private final String endpointName;
    private final String serviceId;

    public DiscoveredEndpointInfo(String endpointId, String endpointName, String serviceId) {
        this.endpointId = endpointId;
        this.endpointName = endpointName;
        this.serviceId = serviceId;
    }

    public String getEndpointId() {
        return endpointId;
    }

    public String getEndpointName() {
        return endpointName;
    }

    public String getServiceId() {
        return serviceId;
    }
}
