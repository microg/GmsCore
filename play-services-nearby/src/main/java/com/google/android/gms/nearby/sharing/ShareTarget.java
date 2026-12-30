/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing;

import android.net.Uri;
import android.os.Parcel;
import android.os.Parcelable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.microg.gms.common.PublicApi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

@PublicApi
public class ShareTarget implements Parcelable {
    public static final int DEVICE_TYPE_UNKNOWN = 0;
    public static final int DEVICE_TYPE_PHONE = 1;
    public static final int DEVICE_TYPE_TABLET = 2;
    public static final int DEVICE_TYPE_LAPTOP = 3;
    public static final int DEVICE_TYPE_CAR = 4;
    public static final int DEVICE_TYPE_FOLDABLE = 5;

    private final long id;
    @NonNull
    private final String endpointId;
    @NonNull
    private final String deviceName;
    private final int deviceType;
    private final boolean incoming;
    private final boolean known;
    private final boolean verified;
    @Nullable
    private final String attachmentSummary;
    private final long totalBytes;
    @NonNull
    private final List<Uri> receivedUris;
    @Nullable
    private final String textPayload;

    public ShareTarget(
            long id,
            @NonNull String endpointId,
            @NonNull String deviceName,
            int deviceType,
            boolean incoming,
            boolean known,
            boolean verified,
            @Nullable String attachmentSummary,
            long totalBytes,
            @Nullable List<Uri> receivedUris,
            @Nullable String textPayload
    ) {
        this.id = id;
        this.endpointId = endpointId;
        this.deviceName = deviceName;
        this.deviceType = deviceType;
        this.incoming = incoming;
        this.known = known;
        this.verified = verified;
        this.attachmentSummary = attachmentSummary;
        this.totalBytes = totalBytes;
        this.receivedUris = receivedUris != null
                ? Collections.unmodifiableList(new ArrayList<>(receivedUris))
                : Collections.<Uri>emptyList();
        this.textPayload = textPayload;
    }

    protected ShareTarget(Parcel in) {
        this.id = in.readLong();
        String ep = in.readString();
        this.endpointId = ep != null ? ep : "";
        String name = in.readString();
        this.deviceName = name != null ? name : "Nearby device";
        this.deviceType = in.readInt();
        this.incoming = in.readByte() != 0;
        this.known = in.readByte() != 0;
        this.verified = in.readByte() != 0;
        this.attachmentSummary = in.readString();
        this.totalBytes = in.readLong();
        List<Uri> uris = new ArrayList<>();
        in.readTypedList(uris, Uri.CREATOR);
        this.receivedUris = Collections.unmodifiableList(uris);
        this.textPayload = in.readString();
    }

    public long getId() {
        return id;
    }

    @NonNull
    public String getEndpointId() {
        return endpointId;
    }

    @NonNull
    public String getDeviceName() {
        return deviceName;
    }

    public int getDeviceType() {
        return deviceType;
    }

    public boolean isIncoming() {
        return incoming;
    }

    public boolean isKnown() {
        return known;
    }

    public boolean isVerified() {
        return verified;
    }

    @Nullable
    public String getAttachmentSummary() {
        return attachmentSummary;
    }

    public long getTotalBytes() {
        return totalBytes;
    }

    @NonNull
    public List<Uri> getReceivedUris() {
        return receivedUris;
    }

    @Nullable
    public String getTextPayload() {
        return textPayload;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        dest.writeLong(id);
        dest.writeString(endpointId);
        dest.writeString(deviceName);
        dest.writeInt(deviceType);
        dest.writeByte((byte) (incoming ? 1 : 0));
        dest.writeByte((byte) (known ? 1 : 0));
        dest.writeByte((byte) (verified ? 1 : 0));
        dest.writeString(attachmentSummary);
        dest.writeLong(totalBytes);
        dest.writeTypedList(receivedUris);
        dest.writeString(textPayload);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ShareTarget)) return false;
        ShareTarget that = (ShareTarget) o;
        return id == that.id && Objects.equals(endpointId, that.endpointId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, endpointId);
    }

    public static final Creator<ShareTarget> CREATOR = new Creator<ShareTarget>() {
        @Override
        public ShareTarget createFromParcel(Parcel in) {
            return new ShareTarget(in);
        }

        @Override
        public ShareTarget[] newArray(int size) {
            return new ShareTarget[size];
        }
    };
}
