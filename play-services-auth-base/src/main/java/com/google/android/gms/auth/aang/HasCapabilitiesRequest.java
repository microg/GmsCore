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
public class HasCapabilitiesRequest extends AbstractSafeParcelable {
    @Field(1)
    public final GoogleAccount account;

    @Field(2)
    public final List<String> capabilities;

    @Constructor
    public HasCapabilitiesRequest(@Param(1) GoogleAccount account, @Param(2) List<String> capabilities) {
        this.account = account;
        this.capabilities = capabilities;
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("HasCapabilitiesRequest")
                .field("account", account)
                .field("capabilities", capabilities)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<HasCapabilitiesRequest> CREATOR = findCreator(HasCapabilitiesRequest.class);
}
