/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection.internal;

import android.os.ParcelFileDescriptor;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.microg.safeparcel.AutoSafeParcelable;

public class ParcelablePayload extends AutoSafeParcelable {
    @Field(1)
    public long id;
    @Field(2)
    public int type;
    @Field(3)
    @Nullable
    public byte[] bytes;
    @Field(4)
    @Nullable
    public ParcelFileDescriptor filePfd;
    @Field(5)
    @Nullable
    public String fileName;
    @Field(6)
    public long fileSize;
    @Field(7)
    public long offset;
    @Field(8)
    public boolean sensitive;

    public ParcelablePayload() {
    }

    public ParcelablePayload(
            long id,
            int type,
            @Nullable byte[] bytes,
            @Nullable ParcelFileDescriptor filePfd,
            @Nullable String fileName,
            long fileSize,
            long offset,
            boolean sensitive
    ) {
        this.id = id;
        this.type = type;
        this.bytes = bytes;
        this.filePfd = filePfd;
        this.fileName = fileName;
        this.fileSize = fileSize;
        this.offset = offset;
        this.sensitive = sensitive;
    }

    public static final Creator<ParcelablePayload> CREATOR = new AutoCreator<>(ParcelablePayload.class);
}
