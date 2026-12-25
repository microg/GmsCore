/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.constellation;

import android.os.Bundle;

import org.microg.safeparcel.AutoSafeParcelable;

import java.util.List;

public class VerifyPhoneNumberRequest extends AutoSafeParcelable {
    @Field(1)
    public String policyId;
    @Field(2)
    public long targetTimeMillis;
    @Field(3)
    public IdTokenRequest idTokenRequest;
    @Field(4)
    public Bundle policyParams;
    @Field(5)
    public List<ImsiRequest> imsiRequests;
    @Field(6)
    public boolean requireConsent;
    @Field(7)
    public int verificationType;
    @Field(8)
    public List<Integer> subscriptionIds;

    public static final Creator<VerifyPhoneNumberRequest> CREATOR = new AutoCreator<>(VerifyPhoneNumberRequest.class);
}
