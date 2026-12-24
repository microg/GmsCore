/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.gms.ads.internal.signals;

import com.google.android.gms.ads.internal.AdRequestParcel;
import com.google.android.gms.ads.internal.client.AdSizeParcel;
import android.os.Parcel;
import androidx.annotation.NonNull;
import com.google.android.gms.common.internal.safeparcel.AbstractSafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelableCreatorAndWriter;

/** Configuration of a query info request, built by the client from {@code QueryInfo.generate()}. */
@SafeParcelable.Class
public class SignalConfigurationParcel extends AbstractSafeParcelable {
    @Field(1)
    public String adUnitId;
    @Field(2)
    public String adFormat;
    @Field(3)
    public AdSizeParcel adSize;
    @Field(4)
    public AdRequestParcel adRequest;

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<SignalConfigurationParcel> CREATOR = findCreator(SignalConfigurationParcel.class);
}
