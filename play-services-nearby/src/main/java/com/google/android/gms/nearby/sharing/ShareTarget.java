/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing;

import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.microg.safeparcel.AutoSafeParcelable;

import java.util.Objects;

public class ShareTarget extends AutoSafeParcelable {
    @Field(1)
    private long id;
    @Field(2)
    private String deviceName;
    @Field(3)
    @Nullable
    private Uri iconUri;
    @Field(4)
    private int deviceType;
    @Field(5)
    private Bundle extras;
    @Field(6)
    private boolean isIncoming;
    @Field(7)
    @Nullable
    private String fullName;
    @Field(8)
    private boolean forRemoteCopy;
    @Field(9)
    private boolean isKnown;
    @Field(10)
    private int vendorId;

    private ShareTarget() {
        this.extras = Bundle.EMPTY;
    }

    private ShareTarget(Builder builder) {
        this.id = builder.id;
        this.deviceName = builder.deviceName;
        this.iconUri = builder.iconUri;
        this.deviceType = builder.deviceType;
        this.extras = builder.extras != null ? new Bundle(builder.extras) : Bundle.EMPTY;
        this.isIncoming = builder.isIncoming;
        this.fullName = builder.fullName;
        this.forRemoteCopy = builder.forRemoteCopy;
        this.isKnown = builder.isKnown;
        this.vendorId = builder.vendorId;
    }

    public long getId() {
        return id;
    }

    @NonNull
    public String getDeviceName() {
        return deviceName != null ? deviceName : "";
    }

    @Nullable
    public Uri getIconUri() {
        return iconUri;
    }

    @DeviceType
    public int getDeviceType() {
        return deviceType;
    }

    @NonNull
    public Bundle getExtras() {
        return extras != null ? extras : Bundle.EMPTY;
    }

    public boolean isIncoming() {
        return isIncoming;
    }

    @Nullable
    public String getFullName() {
        return fullName;
    }

    public boolean isForRemoteCopy() {
        return forRemoteCopy;
    }

    public boolean isKnown() {
        return isKnown;
    }

    public int getVendorId() {
        return vendorId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ShareTarget)) return false;
        ShareTarget that = (ShareTarget) o;
        return id == that.id &&
                deviceType == that.deviceType &&
                isIncoming == that.isIncoming &&
                forRemoteCopy == that.forRemoteCopy &&
                isKnown == that.isKnown &&
                vendorId == that.vendorId &&
                Objects.equals(deviceName, that.deviceName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, deviceName, deviceType, isIncoming);
    }

    public static class Builder {
        private final long id;
        private String deviceName = "";
        @Nullable
        private Uri iconUri;
        private int deviceType = DeviceType.UNKNOWN;
        private Bundle extras;
        private boolean isIncoming;
        @Nullable
        private String fullName;
        private boolean forRemoteCopy;
        private boolean isKnown;
        private int vendorId;

        public Builder(long id) {
            this.id = id;
        }

        public Builder setDeviceName(@NonNull String deviceName) {
            this.deviceName = deviceName;
            return this;
        }

        public Builder setIconUri(@Nullable Uri iconUri) {
            this.iconUri = iconUri;
            return this;
        }

        public Builder setDeviceType(@DeviceType int deviceType) {
            this.deviceType = deviceType;
            return this;
        }

        public Builder setExtras(@NonNull Bundle extras) {
            this.extras = extras;
            return this;
        }

        public Builder setIsIncoming(boolean isIncoming) {
            this.isIncoming = isIncoming;
            return this;
        }

        public Builder setFullName(@Nullable String fullName) {
            this.fullName = fullName;
            return this;
        }

        public Builder setForRemoteCopy(boolean forRemoteCopy) {
            this.forRemoteCopy = forRemoteCopy;
            return this;
        }

        public Builder setIsKnown(boolean isKnown) {
            this.isKnown = isKnown;
            return this;
        }

        public Builder setVendorId(int vendorId) {
            this.vendorId = vendorId;
            return this;
        }

        public ShareTarget build() {
            return new ShareTarget(this);
        }
    }

    public static final Creator<ShareTarget> CREATOR = new AutoCreator<>(ShareTarget.class);
}
