/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import org.microg.gms.common.PublicApi;

@PublicApi
public abstract class ConnectionLifecycleCallback {
    public void onBandwidthChanged(String endpointId, BandwidthInfo bandwidthInfo) {
    }

    public abstract void onConnectionInitiated(String endpointId, ConnectionInfo connectionInfo);

    public abstract void onConnectionResult(String endpointId, ConnectionResolution resolution);

    public abstract void onDisconnected(String endpointId);

    public byte[] onEndpointIdRotation(String endpointId) {
        return null;
    }
}
