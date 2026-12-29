/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.gms.ads.internal.signals;

import android.os.IBinder;
import android.os.Parcel;
import androidx.annotation.NonNull;
import com.google.android.gms.common.internal.safeparcel.AbstractSafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelableCreatorAndWriter;

/** Views of an ad reported by the client, both passed as {@code IObjectWrapper} binders. */
@SafeParcelable.Class
public class ReportingInfoParcel extends AbstractSafeParcelable {
    /** Wrapped {@code android.view.View} of the ad. */
    @Field(1)
    public IBinder adView;
    /** Wrapped {@code Map<String, View>} of the ad's asset views. */
    @Field(2)
    public IBinder assetViews;

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<ReportingInfoParcel> CREATOR = findCreator(ReportingInfoParcel.class);
}
