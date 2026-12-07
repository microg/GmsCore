/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import androidx.annotation.NonNull;

public abstract class PayloadCallback {
    public abstract void onPayloadReceived(@NonNull String endpointId, @NonNull Payload payload);

    public abstract void onPayloadTransferUpdate(@NonNull String endpointId, @NonNull PayloadTransferUpdate update);
}
