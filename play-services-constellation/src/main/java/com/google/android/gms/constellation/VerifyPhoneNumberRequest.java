/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.constellation;

import android.os.Bundle;
import android.os.Parcel;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.gms.common.internal.safeparcel.AbstractSafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelable;
import com.google.android.gms.common.internal.safeparcel.SafeParcelableCreatorAndWriter;

import java.util.Collections;
import java.util.List;

@SafeParcelable.Class
public class VerifyPhoneNumberRequest extends AbstractSafeParcelable {
    public static final SafeParcelableCreatorAndWriter<VerifyPhoneNumberRequest> CREATOR =
            findCreator(VerifyPhoneNumberRequest.class);

    @Field(1)
    @NonNull
    public final String policyId;

    @Field(2)
    public final long timeout;

    @Field(3)
    @Nullable
    public final IdTokenRequest idTokenRequest;

    @Field(4)
    @NonNull
    public final Bundle extras;

    @Field(5)
    @NonNull
    public final List<ImsiRequest> targetedSims;

    @Field(6)
    public final boolean includeUnverified;

    @Field(7)
    public final int apiVersion;

    @Field(8)
    @NonNull
    public final List<Integer> verificationMethodsValues;

    @Constructor
    public VerifyPhoneNumberRequest(
            @Param(1) @Nullable String policyId,
            @Param(2) long timeout,
            @Param(3) @Nullable IdTokenRequest idTokenRequest,
            @Param(4) @Nullable Bundle extras,
            @Param(5) @Nullable List<ImsiRequest> targetedSims,
            @Param(6) boolean includeUnverified,
            @Param(7) int apiVersion,
            @Param(8) @Nullable List<Integer> verificationMethodsValues
    ) {
        this.policyId = policyId != null ? policyId : "";
        this.timeout = timeout;
        this.idTokenRequest = idTokenRequest;
        this.extras = extras != null ? extras : new Bundle();
        this.targetedSims = targetedSims != null ? targetedSims : Collections.<ImsiRequest>emptyList();
        this.includeUnverified = includeUnverified;
        this.apiVersion = apiVersion;
        this.verificationMethodsValues = verificationMethodsValues != null
                ? verificationMethodsValues
                : Collections.<Integer>emptyList();
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        CREATOR.writeToParcel(this, dest, flags);
    }

    @SafeParcelable.Class
    public static class IdTokenRequest extends AbstractSafeParcelable {
        public static final SafeParcelableCreatorAndWriter<IdTokenRequest> CREATOR =
                findCreator(IdTokenRequest.class);

        @Field(1)
        @Nullable
        public final String idToken;

        @Field(2)
        @Nullable
        public final String subscriberHash;

        @Constructor
        public IdTokenRequest(
                @Param(1) @Nullable String idToken,
                @Param(2) @Nullable String subscriberHash
        ) {
            this.idToken = idToken;
            this.subscriberHash = subscriberHash;
        }

        @Override
        public void writeToParcel(@NonNull Parcel dest, int flags) {
            CREATOR.writeToParcel(this, dest, flags);
        }
    }

    @SafeParcelable.Class
    public static class ImsiRequest extends AbstractSafeParcelable {
        public static final SafeParcelableCreatorAndWriter<ImsiRequest> CREATOR =
                findCreator(ImsiRequest.class);

        @Field(1)
        @NonNull
        public final String imsi;

        @Field(2)
        @NonNull
        public final String phoneNumberHint;

        @Constructor
        public ImsiRequest(
                @Param(1) @Nullable String imsi,
                @Param(2) @Nullable String phoneNumberHint
        ) {
            this.imsi = imsi != null ? imsi : "";
            this.phoneNumberHint = phoneNumberHint != null ? phoneNumberHint : "";
        }

        @Override
        public void writeToParcel(@NonNull Parcel dest, int flags) {
            CREATOR.writeToParcel(this, dest, flags);
        }
    }
}
