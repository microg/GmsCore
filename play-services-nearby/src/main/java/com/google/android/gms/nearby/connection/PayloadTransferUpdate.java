/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import androidx.annotation.IntDef;
import androidx.annotation.NonNull;

import org.microg.safeparcel.AutoSafeParcelable;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.Objects;

public final class PayloadTransferUpdate extends AutoSafeParcelable {
    @Retention(RetentionPolicy.SOURCE)
    @IntDef({Status.SUCCESS, Status.FAILURE, Status.IN_PROGRESS, Status.CANCELED})
    public @interface Status {
        int SUCCESS = 1;
        int FAILURE = 2;
        int IN_PROGRESS = 3;
        int CANCELED = 4;
    }

    @Field(1)
    private long payloadId;
    @Field(2)
    private int status;
    @Field(3)
    private long totalBytes;
    @Field(4)
    private long bytesTransferred;

    private PayloadTransferUpdate() {
    }

    private PayloadTransferUpdate(Builder builder) {
        this.payloadId = builder.payloadId;
        this.status = builder.status;
        this.totalBytes = builder.totalBytes;
        this.bytesTransferred = builder.bytesTransferred;
    }

    public long getPayloadId() {
        return payloadId;
    }

    @Status
    public int getStatus() {
        return status;
    }

    public long getTotalBytes() {
        return totalBytes;
    }

    public long getBytesTransferred() {
        return bytesTransferred;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PayloadTransferUpdate)) return false;
        PayloadTransferUpdate that = (PayloadTransferUpdate) o;
        return payloadId == that.payloadId &&
                status == that.status &&
                totalBytes == that.totalBytes &&
                bytesTransferred == that.bytesTransferred;
    }

    @Override
    public int hashCode() {
        return Objects.hash(payloadId, status, totalBytes, bytesTransferred);
    }

    public static final class Builder {
        private long payloadId;
        private int status;
        private long totalBytes;
        private long bytesTransferred;

        public Builder() {
        }

        public Builder(@NonNull PayloadTransferUpdate update) {
            this.payloadId = update.payloadId;
            this.status = update.status;
            this.totalBytes = update.totalBytes;
            this.bytesTransferred = update.bytesTransferred;
        }

        @NonNull
        public Builder setPayloadId(long payloadId) {
            this.payloadId = payloadId;
            return this;
        }

        @NonNull
        public Builder setStatus(@Status int status) {
            this.status = status;
            return this;
        }

        @NonNull
        public Builder setTotalBytes(long totalBytes) {
            this.totalBytes = totalBytes;
            return this;
        }

        @NonNull
        public Builder setBytesTransferred(long bytesTransferred) {
            this.bytesTransferred = bytesTransferred;
            return this;
        }

        @NonNull
        public PayloadTransferUpdate build() {
            return new PayloadTransferUpdate(this);
        }
    }

    public static final Creator<PayloadTransferUpdate> CREATOR = new AutoCreator<>(PayloadTransferUpdate.class);
}
