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
public class AppRestrictionInfo extends AbstractSafeParcelable {
    @Field(1)
    public final String title;

    @Field(3)
    public final String dismissButtonLabel;

    @Field(4)
    public final String actionButtonLabel;

    @Field(5)
    public final String actionButtonUrl;

    @Field(6)
    public final byte[] richBodyTextHtmlProtoBytes;

    @Constructor
    public AppRestrictionInfo(
            @Param(1) String title,
            @Param(3) String dismissButtonLabel,
            @Param(4) String actionButtonLabel,
            @Param(5) String actionButtonUrl,
            @Param(6) byte[] richBodyTextHtmlProtoBytes) {
        this.title = title;
        this.dismissButtonLabel = dismissButtonLabel;
        this.actionButtonLabel = actionButtonLabel;
        this.actionButtonUrl = actionButtonUrl;
        this.richBodyTextHtmlProtoBytes = richBodyTextHtmlProtoBytes;
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("AppRestrictionInfo")
                .field("title", title)
                .field("dismissButtonLabel", dismissButtonLabel)
                .field("actionButtonLabel", actionButtonLabel)
                .field("actionButtonUrl", actionButtonUrl)
                .field("hasRichBodyTextHtmlProtoBytes", richBodyTextHtmlProtoBytes != null)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<AppRestrictionInfo> CREATOR = findCreator(AppRestrictionInfo.class);
}
