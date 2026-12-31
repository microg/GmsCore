/*
 * Copyright (C) 2013-2017 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable;

import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;

import java.util.Arrays;
import java.util.List;

public class ConnectionConfiguration extends AutoSafeParcelable {
    public static final int TYPE_BLUETOOTH_CLASSIC = 1;
    public static final int TYPE_NETWORK = 2;
    public static final int TYPE_BLUETOOTH_LE = 3;
    public static final int TYPE_WEAR_OS_3_BTC = 5;

    public static final int ROLE_CLIENT = 1;
    public static final int ROLE_SERVER = 2;

    @SafeParceled(1)
    private int versionCode = 1;
    @SafeParceled(2)
    public final String name;
    @SafeParceled(3)
    public final String address;
    @SafeParceled(4)
    public final int type;
    @SafeParceled(5)
    public final int role;
    @SafeParceled(6)
    public final boolean enabled;
    @SafeParceled(7)
    public boolean connected = false;
    @SafeParceled(8)
    public String peerNodeId;
    @SafeParceled(9)
    public boolean btlePriority = true;
    @SafeParceled(10)
    public String nodeId;
    @SafeParceled(11)
    public String packageName;
    @SafeParceled(12)
    public int connectionRetryStrategy = 0;
    @SafeParceled(value = 13, subClass = String.class)
    public List<String> allowedConfigPackages;
    @SafeParceled(14)
    public boolean migrating = false;
    @SafeParceled(15)
    public boolean dataItemSyncEnabled = true;

    private ConnectionConfiguration() {
        name = address = null;
        type = role = 0;
        enabled = false;
    }

    public ConnectionConfiguration(String name, String address, int type, int role, boolean enabled) {
        this.name = name;
        this.address = address;
        this.type = type;
        this.role = role;
        this.enabled = enabled;
    }

    public ConnectionConfiguration(String name, String address, int type, int role, boolean enabled, String nodeId) {
        this.name = name;
        this.address = address;
        this.type = type;
        this.role = role;
        this.enabled = enabled;
        this.nodeId = nodeId;
    }

    public ConnectionConfiguration(String name, String address, int type, int role, boolean enabled, boolean connected, String peerNodeId, boolean btlePriority, String nodeId, String packageName) {
        this.name = name;
        this.address = address;
        this.type = type;
        this.role = role;
        this.enabled = enabled;
        this.connected = connected;
        this.peerNodeId = peerNodeId;
        this.btlePriority = btlePriority;
        this.nodeId = nodeId;
        this.packageName = packageName;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ConnectionConfiguration)) return false;
        ConnectionConfiguration that = (ConnectionConfiguration) o;
        return type == that.type
                && role == that.role
                && enabled == that.enabled
                && btlePriority == that.btlePriority
                && migrating == that.migrating
                && dataItemSyncEnabled == that.dataItemSyncEnabled
                && (name != null ? name.equals(that.name) : that.name == null)
                && (address != null ? address.equals(that.address) : that.address == null);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(new Object[]{name, address, type, role, enabled, btlePriority, migrating, dataItemSyncEnabled});
    }

    @Override
    public String toString() {
        final StringBuilder sb = new StringBuilder("ConnectionConfiguration[");
        sb.append("Name=").append(name);
        sb.append(", Address=").append(address);
        sb.append(", Type=").append(type);
        sb.append(", Role=").append(role);
        sb.append(", Enabled=").append(enabled);
        sb.append(", IsConnected=").append(connected);
        sb.append(", PeerNodeId=").append(peerNodeId);
        sb.append(", BtlePriority=").append(btlePriority);
        sb.append(", NodeId=").append(nodeId);
        sb.append(", PackageName=").append(packageName);
        sb.append(", ConnectionRetryStrategy=").append(connectionRetryStrategy);
        sb.append(", allowedConfigPackages=").append(allowedConfigPackages);
        sb.append(", Migrating=").append(migrating);
        sb.append(", DataItemSyncEnabled=").append(dataItemSyncEnabled);
        sb.append(']');
        return sb.toString();
    }

    public static final Creator<ConnectionConfiguration> CREATOR = new AutoCreator<ConnectionConfiguration>(ConnectionConfiguration.class);
}
