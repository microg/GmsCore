/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import com.google.android.gms.tasks.Task;

import org.microg.gms.common.PublicApi;

import java.util.List;

@PublicApi
public interface ConnectionsClient {
    int MAX_BYTES_DATA_SIZE = 1047552;

    Task<Void> startAdvertising(String name, String serviceId, ConnectionLifecycleCallback callback, AdvertisingOptions options);

    Task<Void> startAdvertising(byte[] endpointInfo, String serviceId, ConnectionLifecycleCallback callback, AdvertisingOptions options);

    void stopAdvertising();

    Task<Void> startDiscovery(String serviceId, EndpointDiscoveryCallback callback, DiscoveryOptions options);

    void stopDiscovery();

    void stopAllEndpoints();

    Task<Void> requestConnection(String name, String endpointId, ConnectionLifecycleCallback callback);

    Task<Void> requestConnection(String name, String endpointId, ConnectionLifecycleCallback callback, ConnectionOptions options);

    Task<Void> requestConnection(byte[] endpointInfo, String endpointId, ConnectionLifecycleCallback callback);

    Task<Void> requestConnection(byte[] endpointInfo, String endpointId, ConnectionLifecycleCallback callback, ConnectionOptions options);

    Task<Void> acceptConnection(String endpointId, PayloadCallback callback);

    Task<Void> rejectConnection(String endpointId);

    Task<Void> sendPayload(String endpointId, Payload payload);

    Task<Void> sendPayload(List<String> endpointIds, Payload payload);

    Task<Void> cancelPayload(long payloadId);

    void disconnectFromEndpoint(String endpointId);
}
