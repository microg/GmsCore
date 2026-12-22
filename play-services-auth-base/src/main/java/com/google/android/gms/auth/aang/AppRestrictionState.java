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

import java.util.Objects;

@Hide
@SafeParcelable.Class
public class AppRestrictionState extends AbstractSafeParcelable {
    @Field(1)
    public final boolean isAccountRestricted;

    @Field(2)
    public final boolean isAccountHidden;

    @Constructor
    public AppRestrictionState(@Param(1) boolean isAccountRestricted, @Param(2) boolean isAccountHidden) {
        this.isAccountRestricted = isAccountRestricted;
        this.isAccountHidden = isAccountHidden;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AppRestrictionState)) return false;
        AppRestrictionState that = (AppRestrictionState) o;
        return isAccountRestricted == that.isAccountRestricted
                && isAccountHidden == that.isAccountHidden;
    }

    @Override
    public int hashCode() {
        return Objects.hash(isAccountRestricted, isAccountHidden);
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("AppRestrictionState")
                .field("isAccountRestricted", isAccountRestricted)
                .field("isAccountHidden", isAccountHidden)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<AppRestrictionState> CREATOR = findCreator(AppRestrictionState.class);
}
