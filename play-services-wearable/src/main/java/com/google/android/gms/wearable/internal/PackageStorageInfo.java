/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;

public class PackageStorageInfo extends AutoSafeParcelable {
    @SafeParceled(1)
    private int versionCode = 1;
    @SafeParceled(2)
    public String packageName;
    @SafeParceled(3)
    public String label;
    @SafeParceled(4)
    public long totalSizeBytes;

    private PackageStorageInfo() {
    }

    public PackageStorageInfo(String packageName, String label, long totalSizeBytes) {
        this.packageName = packageName;
        this.label = label;
        this.totalSizeBytes = totalSizeBytes;
    }

    public static final Creator<PackageStorageInfo> CREATOR =
            new AutoCreator<PackageStorageInfo>(PackageStorageInfo.class);
}
