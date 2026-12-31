/*
 * Copyright (C) 2019 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.net.Uri;
import android.text.TextUtils;

import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.wearable.CapabilityApi;
import com.google.android.gms.wearable.WearableStatusCodes;
import com.google.android.gms.wearable.internal.CapabilityInfoParcelable;
import com.google.android.gms.wearable.internal.NodeParcelable;

import org.microg.gms.common.PackageUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class CapabilityManager {
    public static final String CAPABILITY_PATH_PREFIX = "/capabilities/";
    private static final Uri ROOT = Uri.parse("wear:/capabilities/");

    private final Context context;
    private final WearableImpl wearable;
    private final String packageName;

    public CapabilityManager(Context context, WearableImpl wearable, String packageName) {
        this.context = context;
        this.wearable = wearable;
        this.packageName = packageName;
    }

    private String signatureDigest() {
        return PackageUtils.firstSignatureDigest(context, packageName);
    }

    public Uri buildCapabilityUri(String capability, boolean withAuthority) {
        String sig = signatureDigest();
        Uri.Builder builder = ROOT.buildUpon();
        if (withAuthority) builder.authority(wearable.getLocalNodeId());
        builder.appendPath(packageName);
        if (sig != null) builder.appendPath(sig);
        builder.appendPath(Uri.encode(capability));
        return builder.build();
    }

    public Set<String> readStaticManifestCapabilities() {
        Set<String> staticCaps = new LinkedHashSet<String>();
        try {
            Resources res = context.getPackageManager().getResourcesForApplication(packageName);
            int arrayId = res.getIdentifier("android_wear_capabilities", "array", packageName);
            if (arrayId != 0) {
                String[] values = res.getStringArray(arrayId);
                if (values != null) {
                    for (String cap : values) {
                        if (!TextUtils.isEmpty(cap)) {
                            staticCaps.add(cap);
                        }
                    }
                }
            }
        } catch (PackageManager.NameNotFoundException | Resources.NotFoundException ignored) {
        }
        return staticCaps;
    }

    public void syncStaticCapabilitiesToLocalNode() {
        String sig = signatureDigest();
        if (TextUtils.isEmpty(sig)) return;
        Map<String, Set<String>> existing = wearable.getNodeDatabase().getCapabilityNodeMap(packageName, sig);
        String localId = wearable.getLocalNodeId();
        for (String cap : readStaticManifestCapabilities()) {
            Set<String> hosts = existing.get(cap);
            if (hosts == null || !hosts.contains(localId)) {
                DataItemInternal item = new DataItemInternal(buildCapabilityUri(cap, true));
                DataItemRecord record = wearable.putDataItem(packageName, sig, localId, item);
                wearable.syncRecordToAll(record);
            }
        }
    }

    public List<NodeParcelable> getNodesForCapability(String capability, int nodeFilter) {
        if (TextUtils.isEmpty(capability)) return Collections.emptyList();
        CapabilityInfoParcelable info = getCapabilityInfo(capability, nodeFilter);
        List<NodeParcelable> out = new ArrayList<NodeParcelable>();
        for (com.google.android.gms.wearable.Node n : info.getNodes()) {
            out.add(n instanceof NodeParcelable ? (NodeParcelable) n : new NodeParcelable(n));
        }
        return out;
    }

    public CapabilityInfoParcelable getCapabilityInfo(String capability, int nodeFilter) {
        Map<String, CapabilityInfoParcelable> all = getAllCapabilitiesMap(nodeFilter);
        CapabilityInfoParcelable found = all.get(capability);
        if (found != null) return found;
        return new CapabilityInfoParcelable(capability, Collections.<NodeParcelable>emptyList());
    }

    public List<CapabilityInfoParcelable> getAllCapabilities(int nodeFilter) {
        return new ArrayList<CapabilityInfoParcelable>(getAllCapabilitiesMap(nodeFilter).values());
    }

    private Map<String, CapabilityInfoParcelable> getAllCapabilitiesMap(int nodeFilter) {
        syncStaticCapabilitiesToLocalNode();
        String sig = signatureDigest();
        Map<String, Set<String>> rawMap = wearable.getNodeDatabase().getCapabilityNodeMap(packageName, sig);
        Map<String, NodeParcelable> connectedById = new LinkedHashMap<String, NodeParcelable>();
        for (NodeParcelable connected : wearable.getConnectedNodesParcelableList()) {
            connectedById.put(connected.getId(), connected);
        }
        String localId = wearable.getLocalNodeId();
        Map<String, CapabilityInfoParcelable> result = new LinkedHashMap<String, CapabilityInfoParcelable>();
        for (Map.Entry<String, Set<String>> entry : rawMap.entrySet()) {
            List<NodeParcelable> nodes = new ArrayList<NodeParcelable>();
            for (String host : entry.getValue()) {
                if (host == null || host.equals(localId)) {
                    // Per GMS CapabilityApi specification: "The local node will never be returned in the set of nodes."
                    continue;
                }
                NodeParcelable live = connectedById.get(host);
                if (live != null) {
                    nodes.add(live);
                } else if (nodeFilter == CapabilityApi.FILTER_ALL) {
                    nodes.add(new NodeParcelable(host, host, 0, false));
                }
            }
            if (!nodes.isEmpty()) {
                result.put(entry.getKey(), new CapabilityInfoParcelable(entry.getKey(), nodes));
            }
        }
        return result;
    }

    public int add(String capability) {
        if (TextUtils.isEmpty(capability)) {
            return CommonStatusCodes.DEVELOPER_ERROR;
        }
        String sig = signatureDigest();
        if (TextUtils.isEmpty(sig)) {
            return CommonStatusCodes.ERROR;
        }
        String localId = wearable.getLocalNodeId();
        Map<String, Set<String>> existing = wearable.getNodeDatabase().getCapabilityNodeMap(packageName, sig);
        Set<String> hosts = existing.get(capability);
        if ((hosts != null && hosts.contains(localId)) || readStaticManifestCapabilities().contains(capability)) {
            return WearableStatusCodes.DUPLICATE_CAPABILITY;
        }
        DataItemInternal dataItem = new DataItemInternal(buildCapabilityUri(capability, true));
        DataItemRecord record = wearable.putDataItem(packageName, sig, localId, dataItem);
        wearable.syncRecordToAll(record);
        wearable.notifyCapabilityChanged(packageName, getCapabilityInfo(capability, CapabilityApi.FILTER_REACHABLE));
        return CommonStatusCodes.SUCCESS;
    }

    public int remove(String capability) {
        if (TextUtils.isEmpty(capability)) {
            return CommonStatusCodes.DEVELOPER_ERROR;
        }
        if (readStaticManifestCapabilities().contains(capability)) {
            return WearableStatusCodes.UNKNOWN_CAPABILITY;
        }
        String sig = signatureDigest();
        if (TextUtils.isEmpty(sig)) {
            return CommonStatusCodes.ERROR;
        }
        String localId = wearable.getLocalNodeId();
        Map<String, Set<String>> existing = wearable.getNodeDatabase().getCapabilityNodeMap(packageName, sig);
        Set<String> hosts = existing.get(capability);
        if (hosts == null || !hosts.contains(localId)) {
            return WearableStatusCodes.UNKNOWN_CAPABILITY;
        }
        wearable.deleteDataItems(buildCapabilityUri(capability, true), packageName);
        wearable.notifyCapabilityChanged(packageName, getCapabilityInfo(capability, CapabilityApi.FILTER_REACHABLE));
        return CommonStatusCodes.SUCCESS;
    }
}
