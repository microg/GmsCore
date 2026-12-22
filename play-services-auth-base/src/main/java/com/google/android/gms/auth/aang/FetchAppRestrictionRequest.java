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
public class FetchAppRestrictionRequest extends AbstractSafeParcelable {
    @Field(1)
    public final GoogleAccount account;

    @Field(2)
    public final String languageTag;

    @Constructor
    public FetchAppRestrictionRequest(@Param(1) GoogleAccount account, @Param(2) String languageTag) {
        this.account = account;
        this.languageTag = languageTag;
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("FetchAppRestrictionRequest")
                .field("account", account)
                .field("languageTag", languageTag)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<FetchAppRestrictionRequest> CREATOR = findCreator(FetchAppRestrictionRequest.class);
}
