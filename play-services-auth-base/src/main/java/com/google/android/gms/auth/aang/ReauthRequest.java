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
public class ReauthRequest extends AbstractSafeParcelable {
    @Field(1)
    public final GoogleAccount account;
    @Field(2)
    public final String reauthRequestToken;
    @Field(3)
    public final String packagedLookupToken;

    @Constructor
    public ReauthRequest(@Param(1) GoogleAccount account, @Param(2) String reauthRequestToken, @Param(3) String packagedLookupToken) {
        this.account = account;
        this.reauthRequestToken = reauthRequestToken;
        this.packagedLookupToken = packagedLookupToken;
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("ReauthRequest")
                .field("account", account)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<ReauthRequest> CREATOR = findCreator(ReauthRequest.class);
}
