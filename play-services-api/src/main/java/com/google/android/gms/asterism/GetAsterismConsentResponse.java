/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.asterism;

import org.microg.safeparcel.AutoSafeParcelable;

public class GetAsterismConsentResponse extends AutoSafeParcelable {
    @Field(1)
    public int requestCode;
    @Field(2)
    public int consentValue;
    @Field(3)
    public String responseId;
    @Field(4)
    public String gmscoreIidToken;
    @Field(5)
    public int consentMechanism;

    public static final Creator<GetAsterismConsentResponse> CREATOR = new AutoCreator<>(GetAsterismConsentResponse.class);
}
