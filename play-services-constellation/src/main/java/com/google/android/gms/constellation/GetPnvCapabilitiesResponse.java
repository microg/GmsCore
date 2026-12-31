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

import java.util.Collections;
import java.util.List;

@SafeParcelable.Class
public class GetPnvCapabilitiesResponse extends AbstractSafeParcelable {
    public static final SafeParcelableCreatorAndWriter<GetPnvCapabilitiesResponse> CREATOR =
            findCreator(GetPnvCapabilitiesResponse.class);

    @Field(1)
    @NonNull
    public final List<SimCapability> simCapabilities;

    @Constructor
    public GetPnvCapabilitiesResponse(@Param(1) @Nullable List<SimCapability> simCapabilities) {
        this.simCapabilities = simCapabilities != null ? simCapabilities : Collections.<SimCapability>emptyList();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    @SafeParcelable.Class
    public static class SimCapability extends AbstractSafeParcelable {
        public static final SafeParcelableCreatorAndWriter<SimCapability> CREATOR =
                findCreator(SimCapability.class);

        @Field(1)
        public final int slotValue;

        @Field(2)
        @Nullable
        public final String subscriberIdDigest;

        @Field(3)
        public final int carrierId;

        @Field(4)
        @Nullable
        public final String operatorName;

        @Field(5)
        @NonNull
        public final List<VerificationCapability> verificationCapabilities;

        @Constructor
        public SimCapability(
                @Param(1) int slotValue,
                @Param(2) @Nullable String subscriberIdDigest,
                @Param(3) int carrierId,
                @Param(4) @Nullable String operatorName,
                @Param(5) @Nullable List<VerificationCapability> verificationCapabilities
        ) {
            this.slotValue = slotValue;
            this.subscriberIdDigest = subscriberIdDigest;
            this.carrierId = carrierId;
            this.operatorName = operatorName;
            this.verificationCapabilities = verificationCapabilities != null
                    ? verificationCapabilities
                    : Collections.<VerificationCapability>emptyList();
        }

        @Override
        public void writeToParcel(@NonNull Parcel dest, int flags) {
            CREATOR.writeToParcel(this, dest, flags);
        }
    }

    @SafeParcelable.Class
    public static class VerificationCapability extends AbstractSafeParcelable {
        public static final SafeParcelableCreatorAndWriter<VerificationCapability> CREATOR =
                findCreator(VerificationCapability.class);

        @Field(1)
        public final int verificationMethod;

        @Field(2)
        public final int statusValue;

        @Constructor
        public VerificationCapability(
                @Param(1) int verificationMethod,
                @Param(2) int statusValue
        ) {
            this.verificationMethod = verificationMethod;
            this.statusValue = statusValue;
        }

        @Override
        public void writeToParcel(@NonNull Parcel dest, int flags) {
            CREATOR.writeToParcel(this, dest, flags);
        }
    }
}
