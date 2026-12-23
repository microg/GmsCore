/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.auth.aang;

import android.os.Parcel;

import androidx.annotation.NonNull;

import com.google.android.gms.common.internal.safeparcel.AbstractSafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelableCreatorAndWriter;

import org.microg.gms.utils.ToStringHelper;

@SafeParcelable.Class
public class AccountUplevelPayload extends AbstractSafeParcelable {
    @Field(1)
    public final String googleSignInUrl;
    @Field(2)
    public final int interruptHandlingRequirements;
    @Field(3)
    public final String packagedLookupToken;
    @Field(4)
    public final int uplevelFlowName;

    @Constructor
    public AccountUplevelPayload(
            @Param(1) String googleSignInUrl,
            @Param(2) int interruptHandlingRequirements,
            @Param(3) String packagedLookupToken,
            @Param(4) int uplevelFlowName) {
        this.googleSignInUrl = googleSignInUrl;
        this.interruptHandlingRequirements = interruptHandlingRequirements;
        this.packagedLookupToken = packagedLookupToken;
        this.uplevelFlowName = uplevelFlowName;
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("AccountUplevelPayload")
                .field("googleSignInUrl", googleSignInUrl)
                .field("interruptHandlingRequirements", interruptHandlingRequirements)
                .field("packagedLookupToken", packagedLookupToken)
                .field("uplevelFlowName", uplevelFlowName)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<AccountUplevelPayload> CREATOR = findCreator(AccountUplevelPayload.class);
}
