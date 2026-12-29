/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 * Notice: Portions of this file are reproduced from work created and shared by Google and used
 *         according to terms described in the Creative Commons 4.0 Attribution License.
 *         See https://developers.google.com/readme/policies for details.
 */

package com.google.android.gms.fitness.result;

import android.os.Parcel;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.gms.common.api.Result;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.internal.safeparcel.AbstractSafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelableCreatorAndWriter;
import com.google.android.gms.fitness.data.DataSet;

import org.microg.gms.common.Hide;

/**
 * Result of {@link HistoryApi.readDailyTotal(com.google.android.gms.common.api.GoogleApiClient, DataType)}. Use
 * {@link #getTotal()} to access the data point containing the daily total for the requested data type.
 */
@SafeParcelable.Class
public class DailyTotalResult extends AbstractSafeParcelable implements Result {
    @Field(value = 1, getterName = "getStatus")
    @NonNull
    private final Status status;
    @Field(value = 2, getterName = "getTotal")
    @Nullable
    private final DataSet total;

    @Constructor
    @Hide
    public DailyTotalResult(@Param(1) @NonNull Status status, @Param(2) @Nullable DataSet total) {
        this.status = status;
        this.total = total;
    }

    @NonNull
    @Override
    public Status getStatus() {
        return status;
    }

    /**
     * Returns the resulting data set containing the daily total for the requested data type.
     *
     * @return The resulting data set, empty if there was no data for the data type, and {@code null} if the request failed.
     */
    @Nullable
    public DataSet getTotal() {
        return total;
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    public static final SafeParcelableCreatorAndWriter<DailyTotalResult> CREATOR = findCreator(DailyTotalResult.class);
}
