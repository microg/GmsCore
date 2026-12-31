/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import org.microg.safeparcel.AutoSafeParcelable;

public class PackageStorageInfoParcelable extends AutoSafeParcelable {
    @Field(1)
    private int versionCode = 1;
    @Field(2)
    public String packageName;
    @Field(3)
    public String label;
    @Field(4)
    public long totalSizeBytes;

    public PackageStorageInfoParcelable() {
    }

    public PackageStorageInfoParcelable(String packageName, String label, long totalSizeBytes) {
        this.packageName = packageName;
        this.label = label;
        this.totalSizeBytes = totalSizeBytes;
    }

    public static final Creator<PackageStorageInfoParcelable> CREATOR = findCreator(PackageStorageInfoParcelable.class);
}
