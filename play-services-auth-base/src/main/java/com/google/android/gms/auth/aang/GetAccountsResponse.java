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
public class GetAccountsResponse extends AbstractSafeParcelable {
    @Field(1)
    public final List<GoogleAccount> visibleAccounts;

    @Field(2)
    public final List<AccountWithAppRestrictionState> accountsWithAppRestrictionState;

    @Constructor
    public GetAccountsResponse(
            @Param(1) List<GoogleAccount> visibleAccounts,
            @Param(2) List<AccountWithAppRestrictionState> accountsWithAppRestrictionState) {
        this.visibleAccounts = visibleAccounts;
        this.accountsWithAppRestrictionState = accountsWithAppRestrictionState;
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("GetAccountsResponse")
                .field("visibleAccounts", visibleAccounts)
                .field("accountsWithAppRestrictionState", accountsWithAppRestrictionState)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<GetAccountsResponse> CREATOR = findCreator(GetAccountsResponse.class);
}
