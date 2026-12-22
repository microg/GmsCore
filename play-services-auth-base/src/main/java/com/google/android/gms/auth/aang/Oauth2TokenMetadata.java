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

import java.util.List;

@Hide
@SafeParcelable.Class
public class Oauth2TokenMetadata extends AbstractSafeParcelable {
    @Field(1)
    public final Long expirationTimeSecs;

    @Field(2)
    public final List<String> scopes;

    @Constructor
    public Oauth2TokenMetadata(@Param(1) Long expirationTimeSecs, @Param(2) List<String> scopes) {
        this.expirationTimeSecs = expirationTimeSecs;
        this.scopes = scopes;
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("Oauth2TokenMetadata")
                .field("expirationTimeSecs", expirationTimeSecs)
                .field("scopes", scopes)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<Oauth2TokenMetadata> CREATOR = findCreator(Oauth2TokenMetadata.class);
}
