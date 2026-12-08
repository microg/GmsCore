/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;

public class GetCompanionPackageForNodeResponse extends AutoSafeParcelable {
    @SafeParceled(1)
    private int versionCode = 1;
    @SafeParceled(2)
    public int statusCode;
    @SafeParceled(3)
    public String companionPackage;

    private GetCompanionPackageForNodeResponse() {
    }

    public GetCompanionPackageForNodeResponse(int statusCode, String companionPackage) {
        this.statusCode = statusCode;
        this.companionPackage = companionPackage;
    }

    public static final Creator<GetCompanionPackageForNodeResponse> CREATOR =
            new AutoCreator<GetCompanionPackageForNodeResponse>(GetCompanionPackageForNodeResponse.class);
}
