/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.constellation;

import android.os.Parcel;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.gms.common.internal.safeparcel.AbstractSafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelableCreatorAndWriter;

import org.microg.gms.utils.ToStringHelper;

import java.util.Collections;
import java.util.List;

@SafeParcelable.Class
public class GetPnvCapabilitiesRequest extends AbstractSafeParcelable {
    public static final SafeParcelableCreatorAndWriter<GetPnvCapabilitiesRequest> CREATOR =
            findCreator(GetPnvCapabilitiesRequest.class);

    @Field(1)
    @Nullable
    public final String policyId;

    @Field(2)
    @NonNull
    public final List<Integer> verificationTypes;

    @Field(3)
    @NonNull
    public final List<Integer> simSlotIndices;

    @Constructor
    public GetPnvCapabilitiesRequest(
            @Param(1) @Nullable String policyId,
            @Param(2) @Nullable List<Integer> verificationTypes,
            @Param(3) @Nullable List<Integer> simSlotIndices
    ) {
        this.policyId = policyId;
        this.verificationTypes = verificationTypes != null ? verificationTypes : Collections.<Integer>emptyList();
        this.simSlotIndices = simSlotIndices != null ? simSlotIndices : Collections.<Integer>emptyList();
    }

    @NonNull
    @Override
    public String toString() {
        return ToStringHelper.name("GetPnvCapabilitiesRequest")
                .field("policyId", policyId)
                .field("verificationTypes", verificationTypes)
                .field("simSlotIndices", simSlotIndices)
                .end();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }
}
