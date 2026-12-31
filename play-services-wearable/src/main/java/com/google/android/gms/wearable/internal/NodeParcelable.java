/*
 * Copyright (C) 2013-2017 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import com.google.android.gms.wearable.Node;

import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;

public class NodeParcelable extends AutoSafeParcelable implements Node {
    @SafeParceled(1)
    private int versionCode = 1;
    @SafeParceled(2)
    private final String nodeId;
    @SafeParceled(3)
    private final String displayName;
    @SafeParceled(4)
    private final int hops;
    @SafeParceled(5)
    private final boolean isNearby;

    private NodeParcelable() {
        nodeId = displayName = null;
        hops = 0;
        isNearby = false;
    }

    public NodeParcelable(String nodeId, String displayName, int hops, boolean isNearby) {
        this.nodeId = nodeId;
        this.displayName = displayName;
        this.hops = hops;
        this.isNearby = isNearby;
    }

    public NodeParcelable(String nodeId, String displayName) {
        this(nodeId, displayName, 1, true);
    }

    public NodeParcelable(Node node) {
        this(node.getId(), node.getDisplayName(), node.isNearby() ? 1 : 2, node.isNearby());
    }

    public int getHopCount() {
        return hops;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof NodeParcelable)) return false;
        NodeParcelable that = (NodeParcelable) o;
        return nodeId != null ? nodeId.equals(that.nodeId) : that.nodeId == null;
    }

    @Override
    public String getDisplayName() {
        return displayName;
    }

    @Override
    public String getId() {
        return nodeId;
    }

    @Override
    public boolean isNearby() {
        return isNearby;
    }

    @Override
    public int hashCode() {
        return nodeId != null ? nodeId.hashCode() : 0;
    }

    @Override
    public String toString() {
        return "NodeParcelable{" + displayName + ", id=" + nodeId + ", hops=" + hops + ", isNearby=" + isNearby + "}";
    }

    public static final Creator<NodeParcelable> CREATOR = new AutoCreator<NodeParcelable>(NodeParcelable.class);
}
