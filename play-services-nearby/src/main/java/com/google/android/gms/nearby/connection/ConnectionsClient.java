/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import androidx.annotation.NonNull;

import com.google.android.gms.common.api.HasApiKey;
import com.google.android.gms.tasks.Task;

import org.microg.gms.common.PublicApi;

import java.util.List;

@PublicApi
public interface ConnectionsClient extends HasApiKey<ConnectionsOptions> {
    int MAX_BYTES_DATA_SIZE = 32768;

    @NonNull
    Task<Void> startAdvertising(
            @NonNull String name,
            @NonNull String serviceId,
            @NonNull ConnectionLifecycleCallback connectionLifecycleCallback,
            @NonNull AdvertisingOptions options
    );

    @NonNull
    Task<Void> startAdvertising(
            @NonNull byte[] endpointInfo,
            @NonNull String serviceId,
            @NonNull ConnectionLifecycleCallback connectionLifecycleCallback,
            @NonNull AdvertisingOptions options
    );

    void stopAdvertising();

    @NonNull
    Task<Void> startDiscovery(
            @NonNull String serviceId,
            @NonNull EndpointDiscoveryCallback endpointDiscoveryCallback,
            @NonNull DiscoveryOptions options
    );

    void stopDiscovery();

    @NonNull
    Task<Void> requestConnection(
            @NonNull String name,
            @NonNull String endpointId,
            @NonNull ConnectionLifecycleCallback connectionLifecycleCallback
    );

    @NonNull
    Task<Void> requestConnection(
            @NonNull byte[] endpointInfo,
            @NonNull String endpointId,
            @NonNull ConnectionLifecycleCallback connectionLifecycleCallback
    );

    @NonNull
    Task<Void> acceptConnection(@NonNull String endpointId, @NonNull PayloadCallback payloadCallback);

    @NonNull
    Task<Void> rejectConnection(@NonNull String endpointId);

    @NonNull
    Task<Void> sendPayload(@NonNull String endpointId, @NonNull Payload payload);

    @NonNull
    Task<Void> sendPayload(@NonNull List<String> endpointIds, @NonNull Payload payload);

    @NonNull
    Task<Void> cancelPayload(long payloadId);

    void disconnectFromEndpoint(@NonNull String endpointId);

    void stopAllEndpoints();
}
