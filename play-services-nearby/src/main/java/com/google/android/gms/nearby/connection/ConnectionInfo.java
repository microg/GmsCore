/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import org.microg.gms.common.PublicApi;

@PublicApi
public class ConnectionInfo {
    private final String endpointName;
    private final boolean isIncomingConnection;

    public ConnectionInfo(String endpointName, boolean isIncomingConnection) {
        this.endpointName = endpointName;
        this.isIncomingConnection = isIncomingConnection;
    }

    public String getEndpointName() {
        return endpointName;
    }

    public boolean isIncomingConnection() {
        return isIncomingConnection;
    }
}
