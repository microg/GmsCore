/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import org.microg.gms.common.PublicApi;

@PublicApi
public abstract class PayloadCallback {
    public abstract void onPayloadReceived(String endpointId, Payload payload);

    public abstract void onPayloadTransferUpdate(String endpointId, PayloadTransferUpdate update);
}
