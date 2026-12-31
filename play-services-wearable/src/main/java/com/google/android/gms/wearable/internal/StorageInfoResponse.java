/*
 * Copyright (C) 2013-2017 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import org.microg.safeparcel.AutoSafeParcelable;

import java.util.List;

public class StorageInfoResponse extends AutoSafeParcelable {
    @Field(1)
    private int versionCode = 1;
    @Field(2)
    public int statusCode;
    @Field(3)
    public long totalSizeBytes;
    @Field(value = 4, subClass = PackageStorageInfoParcelable.class)
    public List<PackageStorageInfoParcelable> packageStorageInfo;

    public StorageInfoResponse() {
    }

    public StorageInfoResponse(int statusCode, long totalSizeBytes, List<PackageStorageInfoParcelable> packageStorageInfo) {
        this.statusCode = statusCode;
        this.totalSizeBytes = totalSizeBytes;
        this.packageStorageInfo = packageStorageInfo;
    }

    public static final Creator<StorageInfoResponse> CREATOR = findCreator(StorageInfoResponse.class);
}
