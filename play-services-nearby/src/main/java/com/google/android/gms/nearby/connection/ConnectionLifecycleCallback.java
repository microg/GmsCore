/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import org.microg.gms.common.PublicApi;

@PublicApi
public abstract class ConnectionLifecycleCallback {
    public void onConnectionInitiated(String endpointId, ConnectionInfo connectionInfo) {
    }

    public void onConnectionResult(String endpointId, int statusCode) {
    }

    public void onDisconnected(String endpointId) {
    }
}
