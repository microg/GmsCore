/*
 * Copyright (C) 2019 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import org.microg.safeparcel.AutoSafeParcelable;

public class OpenChannelResponse extends AutoSafeParcelable {
    @Field(1)
    private int versionCode = 1;
    @Field(2)
    public int statusCode;
    @Field(3)
    public ChannelParcelable channel;

    public OpenChannelResponse() {
    }

    public OpenChannelResponse(int statusCode, ChannelParcelable channel) {
        this.statusCode = statusCode;
        this.channel = channel;
    }

    public static final Creator<OpenChannelResponse> CREATOR = findCreator(OpenChannelResponse.class);
}
