/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;

public class RpcResponse extends AutoSafeParcelable {
    @SafeParceled(1)
    public int statusCode;
    @SafeParceled(2)
    public int requestId;
    @SafeParceled(3)
    public byte[] responseData;

    private RpcResponse() {
    }

    public RpcResponse(int statusCode, int requestId, byte[] responseData) {
        this.statusCode = statusCode;
        this.requestId = requestId;
        this.responseData = responseData;
    }

    public static final Creator<RpcResponse> CREATOR = new AutoCreator<RpcResponse>(RpcResponse.class);
}
