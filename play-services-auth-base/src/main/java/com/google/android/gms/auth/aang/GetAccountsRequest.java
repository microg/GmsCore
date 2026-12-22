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
public class GetAccountsRequest extends AbstractSafeParcelable {
    @Field(1)
    public final String accountType;

    @Field(2)
    public final List<String> capabilities;

    @Field(3)
    public final List<String> features;

    @Field(4)
    public final boolean includeRestrictedAccounts;

    @Field(5)
    public final boolean includeTransientAccounts;

    @Constructor
    public GetAccountsRequest(
            @Param(1) String accountType,
            @Param(2) List<String> capabilities,
            @Param(3) List<String> features,
            @Param(4) boolean includeRestrictedAccounts,
            @Param(5) boolean includeTransientAccounts) {
        this.accountType = accountType;
        this.capabilities = capabilities;
        this.features = features;
        this.includeRestrictedAccounts = includeRestrictedAccounts;
        this.includeTransientAccounts = includeTransientAccounts;
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("GetAccountsRequest")
                .field("accountType", accountType)
                .field("capabilities", capabilities)
                .field("features", features)
                .field("includeRestrictedAccounts", includeRestrictedAccounts)
                .field("includeTransientAccounts", includeTransientAccounts)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<GetAccountsRequest> CREATOR = findCreator(GetAccountsRequest.class);
}
