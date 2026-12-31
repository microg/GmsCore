/*
 * Copyright (C) 2019 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import android.os.ParcelFileDescriptor;

import org.microg.safeparcel.AutoSafeParcelable;

public class GetChannelOutputStreamResponse extends AutoSafeParcelable {
    @Field(1)
    private int versionCode = 1;
    @Field(2)
    public int statusCode;
    @Field(3)
    public ParcelFileDescriptor fileDescriptor;

    public GetChannelOutputStreamResponse() {
    }

    public GetChannelOutputStreamResponse(int statusCode, ParcelFileDescriptor fileDescriptor) {
        this.statusCode = statusCode;
        this.fileDescriptor = fileDescriptor;
    }

    public static final Creator<GetChannelOutputStreamResponse> CREATOR = findCreator(GetChannelOutputStreamResponse.class);
}
