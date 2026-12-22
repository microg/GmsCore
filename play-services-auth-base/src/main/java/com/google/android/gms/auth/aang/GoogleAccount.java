/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.auth.aang;

import android.accounts.Account;
import android.os.Parcel;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.gms.common.internal.safeparcel.AbstractSafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelableCreatorAndWriter;

import org.microg.gms.common.Hide;
import org.microg.gms.utils.ToStringHelper;

import java.util.Objects;

@Hide
@SafeParcelable.Class
public class GoogleAccount extends AbstractSafeParcelable {
    @Field(1)
    public final String obfuscatedGaiaId;

    @Field(2)
    public final String accountType;

    @Field(3)
    public final String email;

    @Constructor
    public GoogleAccount(@Param(1) String obfuscatedGaiaId, @Param(2) String accountType, @Param(3) String email) {
        this.obfuscatedGaiaId = obfuscatedGaiaId;
        this.accountType = accountType;
        this.email = email;
    }

    @Nullable
    public Account toAccount() {
        if (email == null || email.trim().isEmpty() || accountType == null || accountType.trim().isEmpty()) {
            return null;
        }
        return new Account(email, accountType);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof GoogleAccount)) return false;
        GoogleAccount that = (GoogleAccount) o;
        return Objects.equals(obfuscatedGaiaId, that.obfuscatedGaiaId)
                && Objects.equals(accountType, that.accountType)
                && Objects.equals(email, that.email);
    }

    @Override
    public int hashCode() {
        return Objects.hash(obfuscatedGaiaId, accountType, email);
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("GoogleAccount")
                .field("obfuscatedGaiaId", obfuscatedGaiaId)
                .field("accountType", accountType)
                .field("email", email)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<GoogleAccount> CREATOR = findCreator(GoogleAccount.class);
}
