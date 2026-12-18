/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing;

import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.concurrent.atomic.AtomicLong;

public class FileAttachment extends Attachment {
    private static final AtomicLong NEXT_ID = new AtomicLong(1);

    public @interface Type {
        int UNKNOWN = 0;
        int IMAGE = 1;
        int VIDEO = 2;
        int APP = 3;
        int AUDIO = 4;
        int DOCUMENT = 5;
    }

    @Field(1)
    private String fileName;
    @Field(2)
    private int type;
    @Field(3)
    private long size;
    @Field(4)
    private Uri uri;
    @Field(5)
    private Bundle extras;
    @Field(6)
    private String mimeType;
    @Field(7)
    private long id;
    @Field(8)
    @Nullable
    private String parentFolder;

    private FileAttachment() {
        this.extras = Bundle.EMPTY;
        this.mimeType = "application/octet-stream";
    }

    private FileAttachment(Builder builder) {
        this.id = builder.id;
        this.uri = builder.uri;
        this.fileName = builder.fileName;
        this.type = builder.type;
        this.size = builder.size;
        this.mimeType = builder.mimeType != null ? builder.mimeType : "application/octet-stream";
        this.extras = builder.extras != null ? new Bundle(builder.extras) : Bundle.EMPTY;
        this.parentFolder = builder.parentFolder;
    }

    @NonNull
    public String getFileName() {
        return fileName != null ? fileName : "";
    }

    @Override
    public int getType() {
        return type;
    }

    @Override
    public long getSize() {
        return size;
    }

    @NonNull
    public Uri getUri() {
        return uri;
    }

    @NonNull
    public Bundle getExtras() {
        return extras != null ? extras : Bundle.EMPTY;
    }

    @NonNull
    public String getMimeType() {
        return mimeType != null ? mimeType : "application/octet-stream";
    }

    @Override
    public long getId() {
        return id;
    }

    @Nullable
    public String getParentFolder() {
        return parentFolder;
    }

    @Override
    public int getFamily() {
        return Family.FILE;
    }

    public static class Builder {
        private final Uri uri;
        private long id = NEXT_ID.getAndIncrement();
        private String fileName = "";
        private int type = Type.UNKNOWN;
        private long size;
        private String mimeType = "application/octet-stream";
        private Bundle extras;
        @Nullable
        private String parentFolder;

        public Builder(@NonNull Uri uri) {
            this.uri = uri;
        }

        public Builder setId(long id) {
            this.id = id;
            return this;
        }

        public Builder setFileName(@NonNull String fileName) {
            this.fileName = fileName;
            return this;
        }

        public Builder setType(@Type int type) {
            this.type = type;
            return this;
        }

        public Builder setSize(long size) {
            this.size = size;
            return this;
        }

        public Builder setMimeType(@NonNull String mimeType) {
            this.mimeType = mimeType;
            return this;
        }

        public Builder setExtras(@NonNull Bundle extras) {
            this.extras = extras;
            return this;
        }

        public Builder setParentFolder(@Nullable String parentFolder) {
            this.parentFolder = parentFolder;
            return this;
        }

        public FileAttachment build() {
            return new FileAttachment(this);
        }
    }

    public static final Creator<FileAttachment> CREATOR = new AutoCreator<>(FileAttachment.class);
}
