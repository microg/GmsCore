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
public class SyncAccountStateRequest extends AbstractSafeParcelable {
    @Field(1)
    public final GoogleAccount account;
    @Field(2)
    public final int flowName;

    @Constructor
    public SyncAccountStateRequest(@Param(1) GoogleAccount account, @Param(2) int flowName) {
        this.account = account;
        this.flowName = flowName;
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("SyncAccountStateRequest")
                .field("account", account)
                .field("flowName", flowName)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<SyncAccountStateRequest> CREATOR = findCreator(SyncAccountStateRequest.class);
}
