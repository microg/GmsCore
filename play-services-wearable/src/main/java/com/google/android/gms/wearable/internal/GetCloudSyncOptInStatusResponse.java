/*
 * Copyright (C) 2019 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import org.microg.safeparcel.AutoSafeParcelable;

public class GetCloudSyncOptInStatusResponse extends AutoSafeParcelable {
    @Field(1)
    private int versionCode = 1;
    @Field(2)
    public int statusCode;
    @Field(3)
    public boolean isOptInDone;
    @Field(4)
    public boolean isOptInEnabled;

    public GetCloudSyncOptInStatusResponse() {
    }

    public GetCloudSyncOptInStatusResponse(int statusCode, boolean isOptInDone, boolean isOptInEnabled) {
        this.statusCode = statusCode;
        this.isOptInDone = isOptInDone;
        this.isOptInEnabled = isOptInEnabled;
    }

    public static final Creator<GetCloudSyncOptInStatusResponse> CREATOR = findCreator(GetCloudSyncOptInStatusResponse.class);
}
