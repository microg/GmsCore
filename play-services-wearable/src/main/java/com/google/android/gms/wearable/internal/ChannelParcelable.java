/*
 * Copyright (C) 2013-2017 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;

public class ChannelParcelable extends AutoSafeParcelable {
    @SafeParceled(1)
    private int versionCode = 1;
    @SafeParceled(2)
    public String token;
    @SafeParceled(3)
    public String nodeId;
    @SafeParceled(4)
    public String path;

    protected ChannelParcelable() {
    }

    public ChannelParcelable(String token, String nodeId, String path) {
        this.token = token;
        this.nodeId = nodeId;
        this.path = path;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ChannelParcelable)) return false;
        ChannelParcelable that = (ChannelParcelable) o;
        return (token != null ? token.equals(that.token) : that.token == null)
                && (nodeId != null ? nodeId.equals(that.nodeId) : that.nodeId == null)
                && (path != null ? path.equals(that.path) : that.path == null);
    }

    @Override
    public int hashCode() {
        int res = token != null ? token.hashCode() : 0;
        res = 31 * res + (nodeId != null ? nodeId.hashCode() : 0);
        res = 31 * res + (path != null ? path.hashCode() : 0);
        return res;
    }

    @Override
    public String toString() {
        return "ChannelImpl{token='" + token + "', nodeId='" + nodeId + "', path='" + path + "'}";
    }

    public static final Creator<ChannelParcelable> CREATOR = new AutoCreator<ChannelParcelable>(ChannelParcelable.class);
}
