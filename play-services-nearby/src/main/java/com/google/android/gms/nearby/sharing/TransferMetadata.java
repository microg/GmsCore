/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing;

import android.os.Parcel;
import android.os.Parcelable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.microg.gms.common.PublicApi;

@PublicApi
public class TransferMetadata implements Parcelable {
    public static final int STATUS_UNKNOWN = 0;
    public static final int STATUS_CONNECTING = 1;
    public static final int STATUS_AWAITING_LOCAL_CONFIRMATION = 2;
    public static final int STATUS_AWAITING_REMOTE_ACCEPTANCE = 3;
    public static final int STATUS_IN_PROGRESS = 4;
    public static final int STATUS_COMPLETE = 5;
    public static final int STATUS_FAILED = 6;
    public static final int STATUS_REJECTED = 7;
    public static final int STATUS_CANCELLED = 8;
    public static final int STATUS_TIMED_OUT = 9;
    public static final int STATUS_NOT_ENOUGH_SPACE = 10;
    public static final int STATUS_UNSUPPORTED_ATTACHMENT_TYPE = 11;

    private final int status;
    private final float progress;
    @Nullable
    private final String token;
    private final long transferredBytes;
    private final long totalBytes;
    private final boolean finalStatus;
    @Nullable
    private final String upgradedMedium;

    public TransferMetadata(
            int status,
            float progress,
            @Nullable String token,
            long transferredBytes,
            long totalBytes,
            boolean finalStatus,
            @Nullable String upgradedMedium
    ) {
        this.status = status;
        this.progress = progress;
        this.token = token;
        this.transferredBytes = transferredBytes;
        this.totalBytes = totalBytes;
        this.finalStatus = finalStatus;
        this.upgradedMedium = upgradedMedium;
    }

    protected TransferMetadata(Parcel in) {
        this.status = in.readInt();
        this.progress = in.readFloat();
        this.token = in.readString();
        this.transferredBytes = in.readLong();
        this.totalBytes = in.readLong();
        this.finalStatus = in.readByte() != 0;
        this.upgradedMedium = in.readString();
    }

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

    public long getTransferredBytes() {
        return transferredBytes;
    }

    public long getTotalBytes() {
        return totalBytes;
    }

    public boolean isFinalStatus() {
        return finalStatus;
    }

    @Nullable
    public String getUpgradedMedium() {
        return upgradedMedium;
    }

    public static boolean isTerminalStatus(int status) {
        return status == STATUS_COMPLETE
                || status == STATUS_FAILED
                || status == STATUS_REJECTED
                || status == STATUS_CANCELLED
                || status == STATUS_TIMED_OUT
                || status == STATUS_NOT_ENOUGH_SPACE
                || status == STATUS_UNSUPPORTED_ATTACHMENT_TYPE;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        dest.writeInt(status);
        dest.writeFloat(progress);
        dest.writeString(token);
        dest.writeLong(transferredBytes);
        dest.writeLong(totalBytes);
        dest.writeByte((byte) (finalStatus ? 1 : 0));
        dest.writeString(upgradedMedium);
    }

    public static final Creator<TransferMetadata> CREATOR = new Creator<TransferMetadata>() {
        @Override
        public TransferMetadata createFromParcel(Parcel in) {
            return new TransferMetadata(in);
        }

        @Override
        public TransferMetadata[] newArray(int size) {
            return new TransferMetadata[size];
        }
    };
}
