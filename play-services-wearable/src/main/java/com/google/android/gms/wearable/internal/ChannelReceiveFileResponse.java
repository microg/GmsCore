/*
 * Copyright (C) 2019 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import org.microg.safeparcel.AutoSafeParcelable;

public class ChannelReceiveFileResponse extends AutoSafeParcelable {
    @Field(1)
    private int versionCode = 1;
    @Field(2)
    public int statusCode;

    public ChannelReceiveFileResponse() {
    }

    public ChannelReceiveFileResponse(int statusCode) {
        this.statusCode = statusCode;
    }

    public static final Creator<ChannelReceiveFileResponse> CREATOR = findCreator(ChannelReceiveFileResponse.class);
}
