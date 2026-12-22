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

import org.microg.gms.common.Hide;
import org.microg.gms.utils.ToStringHelper;

@Hide
@SafeParcelable.Class
public class GetTokenResponse extends AbstractSafeParcelable {
    @Field(1)
    public final String token;

    @Field(2)
    public final Oauth2TokenMetadata metadata;

    @Constructor
    public GetTokenResponse(@Param(1) String token, @Param(2) Oauth2TokenMetadata metadata) {
        this.token = token;
        this.metadata = metadata;
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("GetTokenResponse")
                .field("hasToken", token != null)
                .field("metadata", metadata)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<GetTokenResponse> CREATOR = findCreator(GetTokenResponse.class);
}
