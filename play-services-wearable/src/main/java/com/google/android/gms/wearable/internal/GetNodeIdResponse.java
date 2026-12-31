/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import org.microg.safeparcel.AutoSafeParcelable;

public class GetNodeIdResponse extends AutoSafeParcelable {
    @Field(1)
    private int versionCode = 1;
    @Field(2)
    public int statusCode;
    @Field(3)
    public String nodeId;

    public GetNodeIdResponse() {
    }

    public GetNodeIdResponse(int statusCode, String nodeId) {
        this.statusCode = statusCode;
        this.nodeId = nodeId;
    }

    public static final Creator<GetNodeIdResponse> CREATOR = findCreator(GetNodeIdResponse.class);
}
