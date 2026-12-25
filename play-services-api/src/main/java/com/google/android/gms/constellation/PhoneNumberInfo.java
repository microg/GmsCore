/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.constellation;

import android.os.Bundle;

import org.microg.safeparcel.AutoSafeParcelable;

public class PhoneNumberInfo extends AutoSafeParcelable {
    @Field(1)
    public int resultType;
    @Field(2)
    public String number;
    @Field(3)
    public long verificationTimeMillis;
    @Field(4)
    public Bundle data;

    public static final Creator<PhoneNumberInfo> CREATOR = new AutoCreator<>(PhoneNumberInfo.class);
}
