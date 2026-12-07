/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import com.google.android.gms.tasks.Task;

import org.microg.gms.common.PublicApi;

@PublicApi
public interface ConnectionsClient {
    Task<Void> startAdvertising(String endpointName, String serviceId, EndpointDiscoveryCallback callback, AdvertisingOptions options);

    Task<Void> stopAdvertising();

    Task<Void> startDiscovery(String serviceId, EndpointDiscoveryCallback callback, DiscoveryOptions options);

    Task<Void> stopDiscovery();

    void stopAllEndpoints();
}
