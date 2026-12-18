/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import org.microg.gms.common.PublicApi;

@PublicApi
public abstract class EndpointDiscoveryCallback {
    public void onEndpointFound(String endpointId, DiscoveredEndpointInfo info) {
    }

    public void onEndpointLost(String endpointId) {
    }

    public void onScanFailed(int errorCode) {
    }
}
