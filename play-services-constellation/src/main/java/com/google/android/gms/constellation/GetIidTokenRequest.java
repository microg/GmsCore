/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.constellation;

import android.os.Parcel;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.gms.common.internal.safeparcel.AbstractSafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelableCreatorAndWriter;

import org.microg.gms.utils.ToStringHelper;

@SafeParcelable.Class
public class GetIidTokenRequest extends AbstractSafeParcelable {
    public static final SafeParcelableCreatorAndWriter<GetIidTokenRequest> CREATOR =
            findCreator(GetIidTokenRequest.class);

    @Field(1)
    @Nullable
    public final Long projectNumber;

    @Constructor
    public GetIidTokenRequest(@Param(1) @Nullable Long projectNumber) {
        this.projectNumber = projectNumber;
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("GetIidTokenRequest")
                .field("projectNumber", projectNumber)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }
}
