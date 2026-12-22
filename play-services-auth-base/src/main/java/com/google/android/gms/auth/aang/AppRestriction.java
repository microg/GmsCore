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
public class AppRestriction extends AbstractSafeParcelable {
    @Field(1)
    public final AppRestrictionState state;

    @Field(2)
    public final AppRestrictionInfo info;

    @Constructor
    public AppRestriction(@Param(1) AppRestrictionState state, @Param(2) AppRestrictionInfo info) {
        this.state = state;
        this.info = info;
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("AppRestriction")
                .field("state", state)
                .field("info", info)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<AppRestriction> CREATOR = findCreator(AppRestriction.class);
}
