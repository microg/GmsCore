/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import com.google.android.gms.tasks.Task;

import org.microg.gms.common.PublicApi;

@PublicApi
public interface ConnectionsClient {
    Task<Void> startAdvertising(String endpointName, String serviceId, ConnectionLifecycleCallback callback, AdvertisingOptions options);

    Task<Void> stopAdvertising();

    Task<Void> startDiscovery(String serviceId, EndpointDiscoveryCallback callback, DiscoveryOptions options);

    Task<Void> stopDiscovery();

    void stopAllEndpoints();

    Task<Void> requestConnection(String endpointName, String endpointId, ConnectionLifecycleCallback callback);

    Task<Void> acceptConnection(String endpointId, PayloadCallback callback);

    Task<Void> rejectConnection(String endpointId);

    Task<Void> sendPayload(String endpointId, Payload payload);

    void disconnectFromEndpoint(String endpointId);
}
