/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.constellation;

import org.microg.safeparcel.AutoSafeParcelable;

public class ImsiRequest extends AutoSafeParcelable {
    @Field(1)
    public String imsi;
    @Field(2)
    public String mccMnc;

    public static final Creator<ImsiRequest> CREATOR = new AutoCreator<>(ImsiRequest.class);
}
