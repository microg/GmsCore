/*
 * Copyright (C) 2013-2017 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;

public class ChannelEventParcelable extends AutoSafeParcelable {
    public static final int CHANNEL_OPENED = 1;
    public static final int CHANNEL_CLOSED = 2;
    public static final int INPUT_CLOSED = 3;
    public static final int OUTPUT_CLOSED = 4;

    @SafeParceled(1)
    private int versionCode = 1;
    @SafeParceled(2)
    public ChannelParcelable channel;
    @SafeParceled(3)
    public int eventType;
    @SafeParceled(4)
    public int closeReason;
    @SafeParceled(5)
    public int appSpecificErrorCode;

    public ChannelEventParcelable() {
    }

    public ChannelEventParcelable(ChannelParcelable channel, int eventType, int closeReason, int appSpecificErrorCode) {
        this.channel = channel;
        this.eventType = eventType;
        this.closeReason = closeReason;
        this.appSpecificErrorCode = appSpecificErrorCode;
    }

    public static final Creator<ChannelEventParcelable> CREATOR = new AutoCreator<ChannelEventParcelable>(ChannelEventParcelable.class);
}
