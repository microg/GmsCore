/*
 * Copyright (C) 2013-2017 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;

public class DeleteDataItemsResponse extends AutoSafeParcelable {
    @SafeParceled(1)
    private int versionCode = 1;
    @SafeParceled(2)
    public int statusCode;
    @SafeParceled(3)
    public int count;

    public DeleteDataItemsResponse() {
    }

    public DeleteDataItemsResponse(int statusCode, int count) {
        this.statusCode = statusCode;
        this.count = count;
    }

    public static final Creator<DeleteDataItemsResponse> CREATOR = new AutoCreator<DeleteDataItemsResponse>(DeleteDataItemsResponse.class);
}
