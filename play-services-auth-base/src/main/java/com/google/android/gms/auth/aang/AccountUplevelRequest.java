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
public class AccountUplevelRequest extends AbstractSafeParcelable {
    @Field(1)
    public final GoogleAccount account;
    @Field(2)
    public final AccountUplevelPayload payload;

    @Constructor
    public AccountUplevelRequest(@Param(1) GoogleAccount account, @Param(2) AccountUplevelPayload payload) {
        this.account = account;
        this.payload = payload;
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("AccountUplevelRequest")
                .field("account", account)
                .field("payload", payload)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<AccountUplevelRequest> CREATOR = findCreator(AccountUplevelRequest.class);
}
