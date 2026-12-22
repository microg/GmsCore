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
public class ErrorDetails extends AbstractSafeParcelable {
    @Field(1)
    public final boolean suppressNotifications;

    @Field(2)
    public final boolean isNotificationPosted;

    @Constructor
    public ErrorDetails(@Param(1) boolean suppressNotifications, @Param(2) boolean isNotificationPosted) {
        this.suppressNotifications = suppressNotifications;
        this.isNotificationPosted = isNotificationPosted;
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("ErrorDetails")
                .field("suppressNotifications", suppressNotifications)
                .field("isNotificationPosted", isNotificationPosted)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<ErrorDetails> CREATOR = findCreator(ErrorDetails.class);
}
