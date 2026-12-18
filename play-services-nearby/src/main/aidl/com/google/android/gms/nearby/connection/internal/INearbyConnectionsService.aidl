/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection.internal;

import com.google.android.gms.common.api.internal.IStatusCallback;
import com.google.android.gms.nearby.connection.AdvertisingOptions;
import com.google.android.gms.nearby.connection.DiscoveryOptions;
import com.google.android.gms.nearby.connection.internal.IConnectionLifecycleCallback;
import com.google.android.gms.nearby.connection.internal.IEndpointDiscoveryCallback;
import com.google.android.gms.nearby.connection.internal.IPayloadCallback;
import com.google.android.gms.nearby.connection.internal.ParcelablePayload;

interface INearbyConnectionsService {
    void startAdvertising(
        in byte[] endpointInfo,
        String serviceId,
        in AdvertisingOptions options,
        in IConnectionLifecycleCallback callback,
        in IStatusCallback statusCallback
    );
    void stopAdvertising();
    void startDiscovery(
        String serviceId,
        in DiscoveryOptions options,
        in IEndpointDiscoveryCallback callback,
        in IStatusCallback statusCallback
    );
    void stopDiscovery();
    void requestConnection(
        in byte[] endpointInfo,
        String endpointId,
        in IConnectionLifecycleCallback callback,
        in IStatusCallback statusCallback
    );
    void acceptConnection(String endpointId, in IPayloadCallback callback, in IStatusCallback statusCallback);
    void rejectConnection(String endpointId, in IStatusCallback statusCallback);
    void sendPayload(in List<String> endpointIds, in ParcelablePayload payload, in IStatusCallback statusCallback);
    void cancelPayload(long payloadId, in IStatusCallback statusCallback);
    void disconnectFromEndpoint(String endpointId);
    void stopAllEndpoints();
}
