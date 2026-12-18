/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.fitness.result;

import android.os.Parcel;

import androidx.annotation.NonNull;

import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.common.internal.safeparcel.AbstractSafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelableCreatorAndWriter;
import org.microg.gms.common.Hide;

import java.io.Closeable;

@Hide
@SafeParcelable.Class
public class DataSourceChangesResult extends AbstractSafeParcelable implements Closeable {
    @Field(1)
    public DataHolder dataHolder;

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<DataSourceChangesResult> CREATOR = findCreator(DataSourceChangesResult.class);

    @Override
    public void close() {
        if (dataHolder != null) {
            dataHolder.close();
        }
    }
}
