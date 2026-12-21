/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing;

import android.os.Bundle;

import androidx.annotation.NonNull;

import java.util.concurrent.atomic.AtomicLong;

public class WifiCredentialsAttachment extends Attachment {
    private static final AtomicLong NEXT_ID = new AtomicLong(1);

    public @interface SecurityType {
        int UNKNOWN = 0;
        int OPEN = 1;
        int WPA_PSK = 2;
        int WEP = 3;
        int SAE = 4;
    }

    @Field(1)
    private String ssid;
    @Field(2)
    private int securityType;
    @Field(3)
    private Bundle extras;
    @Field(4)
    private String password;
    @Field(5)
    private boolean isHidden;
    @Field(6)
    private long id;

    private WifiCredentialsAttachment() {
        this.extras = Bundle.EMPTY;
    }

    private WifiCredentialsAttachment(Builder builder) {
        this.id = builder.id;
        this.ssid = builder.ssid;
        this.securityType = builder.securityType;
        this.extras = builder.extras != null ? new Bundle(builder.extras) : Bundle.EMPTY;
        this.password = builder.password != null ? builder.password : "";
        this.isHidden = builder.isHidden;
    }

    @NonNull
    public String getSsid() {
        return ssid != null ? ssid : "";
    }

    public int getSecurityType() {
        return securityType;
    }

    @NonNull
    public Bundle getExtras() {
        return extras != null ? extras : Bundle.EMPTY;
    }

    @NonNull
    public String getPassword() {
        return password != null ? password : "";
    }

    public boolean isHidden() {
        return isHidden;
    }

    @Override
    public long getId() {
        return id;
    }

    @Override
    public long getSize() {
        return getSsid().length() + getPassword().length();
    }

    @Override
    public int getType() {
        return securityType;
    }

    @Override
    public int getFamily() {
        return Family.WIFI_CREDENTIALS;
    }

    public static class Builder {
        private final String ssid;
        private final int securityType;
        private long id = NEXT_ID.getAndIncrement();
        private Bundle extras;
        private String password = "";
        private boolean isHidden;

        public Builder(@NonNull String ssid, @SecurityType int securityType) {
            this.ssid = ssid;
            this.securityType = securityType;
        }

        public Builder setId(long id) {
            this.id = id;
            return this;
        }

        public Builder setExtras(@NonNull Bundle extras) {
            this.extras = extras;
            return this;
        }

        public Builder setPassword(@NonNull String password) {
            this.password = password;
            return this;
        }

        public Builder setIsHidden(boolean isHidden) {
            this.isHidden = isHidden;
            return this;
        }

        public WifiCredentialsAttachment build() {
            return new WifiCredentialsAttachment(this);
        }
    }

    public static final Creator<WifiCredentialsAttachment> CREATOR = new AutoCreator<>(WifiCredentialsAttachment.class);
}
