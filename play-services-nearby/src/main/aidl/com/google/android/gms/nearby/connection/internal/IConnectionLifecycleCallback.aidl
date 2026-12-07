/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection.internal;

import com.google.android.gms.common.api.Status;

oneway interface IConnectionLifecycleCallback {
    void onConnectionInitiated(
        String endpointId,
        String endpointName,
        String authDigits,
        String authToken,
        in byte[] rawAuthToken,
        boolean isIncoming,
        boolean isVerified,
        in byte[] endpointInfo
    );
    void onConnectionResult(String endpointId, in Status status);
    void onDisconnected(String endpointId);
}
