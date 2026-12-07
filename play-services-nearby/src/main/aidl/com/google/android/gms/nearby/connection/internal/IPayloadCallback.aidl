/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection.internal;

import com.google.android.gms.nearby.connection.PayloadTransferUpdate;
import com.google.android.gms.nearby.connection.internal.ParcelablePayload;

oneway interface IPayloadCallback {
    void onPayloadReceived(String endpointId, in ParcelablePayload payload);
    void onPayloadTransferUpdate(String endpointId, in PayloadTransferUpdate update);
}
