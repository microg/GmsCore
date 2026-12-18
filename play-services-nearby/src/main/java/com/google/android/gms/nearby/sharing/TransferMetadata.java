/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing;

import androidx.annotation.IntDef;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.microg.safeparcel.AutoSafeParcelable;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

public class TransferMetadata extends AutoSafeParcelable {
    @Retention(RetentionPolicy.SOURCE)
    @IntDef({
            Status.UNKNOWN,
            Status.CONNECTING,
            Status.AWAITING_LOCAL_CONFIRMATION,
            Status.AWAITING_REMOTE_ACCEPTANCE,
            Status.AWAITING_REMOTE_ACCEPTANCE_FAILED,
            Status.IN_PROGRESS,
            Status.COMPLETE,
            Status.FAILED,
            Status.REJECTED,
            Status.CANCELLED,
            Status.TIMED_OUT,
            Status.MEDIA_UNAVAILABLE,
            Status.NOT_ENOUGH_SPACE,
            Status.UNSUPPORTED_ATTACHMENT_TYPE,
            Status.EXTERNAL_PROVIDER_LAUNCHED,
            Status.MEDIA_DOWNLOADING
    })
    public @interface Status {
        int UNKNOWN = 1000;
        int CONNECTING = 1001;
        int AWAITING_LOCAL_CONFIRMATION = 1002;
        int AWAITING_REMOTE_ACCEPTANCE = 1003;
        int AWAITING_REMOTE_ACCEPTANCE_FAILED = 1004;
        int IN_PROGRESS = 1005;
        int COMPLETE = 1006;
        int FAILED = 1007;
        int REJECTED = 1008;
        int CANCELLED = 1009;
        int TIMED_OUT = 1010;
        int MEDIA_UNAVAILABLE = 1011;
        int NOT_ENOUGH_SPACE = 1012;
        int UNSUPPORTED_ATTACHMENT_TYPE = 1013;
        int EXTERNAL_PROVIDER_LAUNCHED = 1014;
        int MEDIA_DOWNLOADING = 1015;
    }

    @Field(1)
    private int status;
    @Field(2)
    private float progress;
    @Field(3)
    @Nullable
    private String token;
    @Field(4)
    private boolean isOriginal;
    @Field(5)
    private boolean isExternal;

    private TransferMetadata() {
    }

    private TransferMetadata(Builder builder) {
        this.status = builder.status;
        this.progress = builder.progress;
        this.token = builder.token;
        this.isOriginal = builder.isOriginal;
        this.isExternal = builder.isExternal;
    }

    @Status
    public int getStatus() {
        return status;
    }

    public float getProgress() {
        return progress;
    }

    @Nullable
    public String getToken() {
        return token;
    }

    public boolean isOriginal() {
        return isOriginal;
    }

    public boolean isExternal() {
        return isExternal;
    }

    public static boolean isFinalStatus(@Status int status) {
        switch (status) {
            case Status.COMPLETE:
            case Status.FAILED:
            case Status.REJECTED:
            case Status.CANCELLED:
            case Status.TIMED_OUT:
            case Status.MEDIA_UNAVAILABLE:
            case Status.NOT_ENOUGH_SPACE:
            case Status.UNSUPPORTED_ATTACHMENT_TYPE:
            case Status.AWAITING_REMOTE_ACCEPTANCE_FAILED:
            case Status.EXTERNAL_PROVIDER_LAUNCHED:
                return true;
            default:
                return false;
        }
    }

    public boolean isFinalStatus() {
        return isFinalStatus(status);
    }

    public static class Builder {
        private final int status;
        private float progress = 0f;
        @Nullable
        private String token;
        private boolean isOriginal = true;
        private boolean isExternal = false;

        public Builder(@Status int status) {
            this.status = status;
        }

        public Builder setProgress(float progress) {
            this.progress = progress;
            return this;
        }

        public Builder setToken(@Nullable String token) {
            this.token = token;
            return this;
        }

        public Builder setIsOriginal(boolean isOriginal) {
            this.isOriginal = isOriginal;
            return this;
        }

        public Builder setIsExternal(boolean isExternal) {
            this.isExternal = isExternal;
            return this;
        }

        @NonNull
        public TransferMetadata build() {
            return new TransferMetadata(this);
        }
    }

    public static final Creator<TransferMetadata> CREATOR = new AutoCreator<>(TransferMetadata.class);
}
