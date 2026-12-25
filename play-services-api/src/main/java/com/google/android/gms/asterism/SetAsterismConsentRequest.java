/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.asterism;

import android.os.Bundle;

import org.microg.safeparcel.AutoSafeParcelable;

public class SetAsterismConsentRequest extends AutoSafeParcelable {
    @Field(1)
    public int requestCode;
    @Field(2)
    public int asterismClient;
    @Field(3)
    public int consentValue;
    @Field(4)
    public int[] simIdList;
    @Field(5)
    public Long consentTimestamp;
    @Field(6)
    public int consentMechanism;
    @Field(7)
    public Bundle auditToken;
    @Field(8)
    public int consentSource;
    @Field(9)
    public String tosVersion;
    @Field(10)
    public String sessionId;
    @Field(11)
    public String deviceId;
    @Field(12)
    public String simId;
    @Field(13)
    public String gmscoreIidToken;
    @Field(14)
    public String droidGuardToken;
    @Field(15)
    public String phoneNumber;
    @Field(16)
    public int consentType;
    @Field(17)
    public int consentReason;
    @Field(18)
    public int consentAction;
    @Field(19)
    public int consentState;

    public static final Creator<SetAsterismConsentRequest> CREATOR = new AutoCreator<>(SetAsterismConsentRequest.class);
}
