/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.fitness.request;

import android.os.Parcel;

import androidx.annotation.NonNull;

import com.google.android.gms.common.internal.safeparcel.AbstractSafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelableCreatorAndWriter;
import com.google.android.gms.fitness.internal.IDataSourceChangesCallback;
import org.microg.gms.common.Hide;

@Hide
@SafeParcelable.Class
public class DataSourceChangesRequest extends AbstractSafeParcelable {

    @Field(1)
    public IDataSourceChangesCallback callback;
    @Field(2)
    public long unknownLong2;

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<DataSourceChangesRequest> CREATOR = findCreator(DataSourceChangesRequest.class);
}
