/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.constellation;

import android.os.Bundle;

import org.microg.safeparcel.AutoSafeParcelable;

public class VerifyPhoneNumberResponse extends AutoSafeParcelable {
    @Field(1)
    public PhoneNumberVerification[] phoneNumberVerifications;
    @Field(2)
    public Bundle data;

    public static final Creator<VerifyPhoneNumberResponse> CREATOR = new AutoCreator<>(VerifyPhoneNumberResponse.class);
}
