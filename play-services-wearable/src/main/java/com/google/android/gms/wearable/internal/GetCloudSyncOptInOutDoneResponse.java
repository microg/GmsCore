/*
 * Copyright (C) 2019 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import org.microg.safeparcel.AutoSafeParcelable;

public class GetCloudSyncOptInOutDoneResponse extends AutoSafeParcelable {
    @Field(1)
    private int versionCode = 1;
    @Field(2)
    public int statusCode;
    @Field(3)
    public boolean optInOutDone;

    public GetCloudSyncOptInOutDoneResponse() {
    }

    public GetCloudSyncOptInOutDoneResponse(int statusCode, boolean optInOutDone) {
        this.statusCode = statusCode;
        this.optInOutDone = optInOutDone;
    }

    public static final Creator<GetCloudSyncOptInOutDoneResponse> CREATOR = findCreator(GetCloudSyncOptInOutDoneResponse.class);
}
