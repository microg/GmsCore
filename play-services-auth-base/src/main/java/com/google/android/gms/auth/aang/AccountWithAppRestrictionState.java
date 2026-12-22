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
public class AccountWithAppRestrictionState extends AbstractSafeParcelable {
    @Field(1)
    public final GoogleAccount googleAccount;

    @Field(2)
    public final AppRestrictionState appRestrictionState;

    @Constructor
    public AccountWithAppRestrictionState(@Param(1) GoogleAccount googleAccount, @Param(2) AppRestrictionState appRestrictionState) {
        this.googleAccount = googleAccount;
        this.appRestrictionState = appRestrictionState;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AccountWithAppRestrictionState)) return false;
        AccountWithAppRestrictionState that = (AccountWithAppRestrictionState) o;
        return Objects.equals(googleAccount, that.googleAccount)
                && Objects.equals(appRestrictionState, that.appRestrictionState);
    }

    @Override
    public int hashCode() {
        return Objects.hash(googleAccount, appRestrictionState);
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("AccountWithAppRestrictionState")
                .field("googleAccount", googleAccount)
                .field("appRestrictionState", appRestrictionState)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<AccountWithAppRestrictionState> CREATOR = findCreator(AccountWithAppRestrictionState.class);
}
