/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.constellation;

import android.os.Bundle;

import org.microg.safeparcel.AutoSafeParcelable;

public class PhoneNumberVerification extends AutoSafeParcelable {
    @Field(1)
    public String number;
    @Field(2)
    public long verificationTimeMillis;
    @Field(3)
    public int verificationMethod;
    @Field(4)
    public int verificationState;
    @Field(5)
    public String carrierName;
    @Field(6)
    public Bundle data;
    @Field(7)
    public int simSlotIndex;
    @Field(8)
    public long imsiHash;

    public static final Creator<PhoneNumberVerification> CREATOR = new AutoCreator<>(PhoneNumberVerification.class);
}
