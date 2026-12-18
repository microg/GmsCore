/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing;

import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;

public class TextAttachment extends Attachment {
    private static final AtomicLong NEXT_ID = new AtomicLong(1);

    public @interface Type {
        int UNKNOWN = 0;
        int TEXT = 1;
        int URL = 2;
        int ADDRESS = 3;
        int PHONE_NUMBER = 4;
    }

    @Field(1)
    private String textBody;
    @Field(2)
    private int type;
    @Field(3)
    private long size;
    @Field(4)
    private Bundle extras;
    @Field(5)
    @Nullable
    private String textTitle;
    @Field(6)
    private long id;

    private TextAttachment() {
        this.extras = Bundle.EMPTY;
    }

    private TextAttachment(Builder builder) {
        this.id = builder.id;
        this.textBody = builder.textBody;
        this.type = builder.type;
        this.size = builder.size > 0 ? builder.size : builder.textBody.getBytes(StandardCharsets.UTF_8).length;
        this.extras = builder.extras != null ? new Bundle(builder.extras) : Bundle.EMPTY;
        this.textTitle = builder.textTitle;
    }

    @NonNull
    public String getTextBody() {
        return textBody != null ? textBody : "";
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
    public Bundle getExtras() {
        return extras != null ? extras : Bundle.EMPTY;
    }

    @Nullable
    public String getTextTitle() {
        return textTitle;
    }

    @Override
    public long getId() {
        return id;
    }

    @Override
    public int getFamily() {
        return Family.TEXT;
    }

    public static class Builder {
        private final String textBody;
        private long id = NEXT_ID.getAndIncrement();
        private int type = Type.TEXT;
        private long size = -1;
        private Bundle extras;
        @Nullable
        private String textTitle;

        public Builder(@NonNull String textBody) {
            this.textBody = textBody;
        }

        public Builder setId(long id) {
            this.id = id;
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

        public Builder setExtras(@NonNull Bundle extras) {
            this.extras = extras;
            return this;
        }

        public Builder setTextTitle(@Nullable String textTitle) {
            this.textTitle = textTitle;
            return this;
        }

        public TextAttachment build() {
            return new TextAttachment(this);
        }
    }

    public static final Creator<TextAttachment> CREATOR = new AutoCreator<>(TextAttachment.class);
}
