/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import org.microg.safeparcel.AutoSafeParcelable;

public class SendRequestResponse extends AutoSafeParcelable {
    @Field(1)
    public int statusCode;
    @Field(2)
    public int requestId;
    @Field(3)
    public byte[] response;

    public SendRequestResponse() {
    }

    public SendRequestResponse(int statusCode, int requestId, byte[] response) {
        this.statusCode = statusCode;
        this.requestId = requestId;
        this.response = response;
    }

    public static final Creator<SendRequestResponse> CREATOR = findCreator(SendRequestResponse.class);
}
