/*
 * Copyright (C) 2019 microG Project Team
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.microg.gms.wearable;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.text.TextUtils;
import android.util.Log;

import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.wearable.CapabilityApi;
import com.google.android.gms.wearable.WearableStatusCodes;
import com.google.android.gms.wearable.internal.CapabilityInfoParcelable;
import com.google.android.gms.wearable.internal.NodeParcelable;

import org.microg.gms.common.PackageUtils;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class CapabilityManager {
    private static final String TAG = "GmsWearCap";
    private static final String CAPABILITY_PATH_ROOT = "/capabilities/";
    private static final Uri ROOT = Uri.parse("wear:/capabilities/");

    private final Context context;
    private final WearableImpl wearable;
    private final String packageName;
    private final Set<String> localCapabilities = Collections.synchronizedSet(new HashSet<>());

    public CapabilityManager(Context context, WearableImpl wearable, String packageName) {
        this.context = context;
        this.wearable = wearable;
        this.packageName = packageName;
    }

    public static boolean isValidNodeFilter(int nodeFilter) {
        return nodeFilter == CapabilityApi.FILTER_ALL || nodeFilter == CapabilityApi.FILTER_REACHABLE;
    }

    public static String extractCapabilityNameFromPath(String path, String expectedPrefix) {
        if (path == null || expectedPrefix == null || !path.startsWith(expectedPrefix)) {
            return null;
        }
        String suffix = path.substring(expectedPrefix.length());
        if (suffix.isEmpty()) return null;
        int slash = suffix.indexOf('/');
        String encoded = slash >= 0 ? suffix.substring(0, slash) : suffix;
        if (encoded.isEmpty()) return null;
        return percentDecode(encoded);
    }

    private static String percentDecode(String input) {
        if (input.indexOf('%') < 0) return input;
        ByteArrayOutputStream out = new ByteArrayOutputStream(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '%' && i + 2 < input.length()) {
                int hi = Character.digit(input.charAt(i + 1), 16);
                int lo = Character.digit(input.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    out.write((hi << 4) | lo);
                    i += 2;
                    continue;
                }
            }
            byte[] utf8 = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
            out.write(utf8, 0, utf8.length);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private String safeSignatureDigest() {
        try {
            return PackageUtils.firstSignatureDigest(context, packageName);
        } catch (Exception e) {
            Log.w(TAG, "Unable to read signature digest for " + packageName);
            return "";
        }
    }

    private String buildPackageCapabilityPrefix() {
        return CAPABILITY_PATH_ROOT + packageName + "/" + safeSignatureDigest() + "/";
    }

    private Uri buildCapabilityUri(String capability, boolean withAuthority) {
        Uri.Builder builder = ROOT.buildUpon();
        if (withAuthority) builder.authority(wearable.getLocalNodeId());
        builder.appendPath(packageName);
        builder.appendPath(safeSignatureDigest());
        builder.appendPath(Uri.encode(capability));
        return builder.build();
    }

    public Set<String> getNodesForCapability(String capability) {
        if (TextUtils.isEmpty(capability)) return Collections.emptySet();
        Map<String, Set<String>> all = discoverCapabilitiesFromDb();
        Set<String> hosts = all.get(capability);
        if (hosts == null) return Collections.emptySet();
        return new HashSet<>(hosts);
    }

    public CapabilityInfoParcelable getCapabilityInfo(String capability, int nodeFilter) {
        Set<String> hosts = getNodesForCapability(capability);
        List<NodeParcelable> nodes = resolveAndFilterNodes(hosts, nodeFilter);
        return new CapabilityInfoParcelable(capability, nodes);
    }

    public List<CapabilityInfoParcelable> getAllCapabilities(int nodeFilter) {
        Map<String, Set<String>> discovered = discoverCapabilitiesFromDb();
        synchronized (localCapabilities) {
            for (String localCap : localCapabilities) {
                Set<String> hosts = discovered.get(localCap);
                if (hosts == null) {
                    hosts = new HashSet<>();
                    discovered.put(localCap, hosts);
                }
                hosts.add(wearable.getLocalNodeId());
            }
        }
        List<CapabilityInfoParcelable> results = new ArrayList<>(discovered.size());
        for (Map.Entry<String, Set<String>> entry : discovered.entrySet()) {
            List<NodeParcelable> filteredNodes = resolveAndFilterNodes(entry.getValue(), nodeFilter);
            results.add(new CapabilityInfoParcelable(entry.getKey(), filteredNodes));
        }
        return results;
    }

    private Map<String, Set<String>> discoverCapabilitiesFromDb() {
        Map<String, Set<String>> capToHosts = new LinkedHashMap<>();
        String sig = safeSignatureDigest();
        String prefix = CAPABILITY_PATH_ROOT + packageName + "/" + sig + "/";
        Cursor cursor = wearable.getCapabilityItemsCursor(packageName, sig, prefix);
        if (cursor != null) {
            try {
                while (cursor.moveToNext()) {
                    String host = cursor.getString(0);
                    String path = cursor.getString(1);
                    String capName = extractCapabilityNameFromPath(path, prefix);
                    if (!TextUtils.isEmpty(capName) && !TextUtils.isEmpty(host)) {
                        Set<String> hosts = capToHosts.get(capName);
                        if (hosts == null) {
                            hosts = new HashSet<>();
                            capToHosts.put(capName, hosts);
                        }
                        hosts.add(host);
                    }
                }
            } finally {
                cursor.close();
            }
        }
        return capToHosts;
    }

    private List<NodeParcelable> resolveAndFilterNodes(Set<String> hosts, int nodeFilter) {
        if (hosts == null || hosts.isEmpty()) return Collections.emptyList();
        String localId = wearable.getLocalNodeId();
        Map<String, NodeParcelable> connectedById = new HashMap<>();
        for (NodeParcelable node : wearable.getConnectedNodesParcelableList()) {
            connectedById.put(node.getId(), node);
        }

        List<NodeParcelable> result = new ArrayList<>();
        for (String host : hosts) {
            // Per CapabilityApi contract, local node is excluded from remote capability node sets
            if (localId.equals(host)) continue;
            NodeParcelable connected = connectedById.get(host);
            if (nodeFilter == CapabilityApi.FILTER_REACHABLE) {
                if (connected != null) {
                    result.add(connected);
                }
            } else {
                result.add(connected != null ? connected : new NodeParcelable(host, host, 1, false));
            }
        }
        return result;
    }

    public int add(String capability) {
        if (TextUtils.isEmpty(capability)) {
            return CommonStatusCodes.DEVELOPER_ERROR;
        }
        synchronized (localCapabilities) {
            if (localCapabilities.contains(capability)) {
                return WearableStatusCodes.DUPLICATE_CAPABILITY;
            }
            DataItemInternal dataItem = new DataItemInternal(buildCapabilityUri(capability, true));
            DataItemRecord record = wearable.putDataItem(packageName, safeSignatureDigest(), wearable.getLocalNodeId(), dataItem);
            localCapabilities.add(capability);
            wearable.syncRecordToAll(record);
        }
        wearable.notifyCapabilityChanged(packageName, getCapabilityInfo(capability, CapabilityApi.FILTER_REACHABLE));
        return CommonStatusCodes.SUCCESS;
    }

    public int remove(String capability) {
        if (TextUtils.isEmpty(capability)) {
            return CommonStatusCodes.DEVELOPER_ERROR;
        }
        synchronized (localCapabilities) {
            if (!localCapabilities.contains(capability)) {
                return WearableStatusCodes.UNKNOWN_CAPABILITY;
            }
            wearable.deleteDataItems(buildCapabilityUri(capability, true), packageName);
            localCapabilities.remove(capability);
        }
        wearable.notifyCapabilityChanged(packageName, getCapabilityInfo(capability, CapabilityApi.FILTER_REACHABLE));
        return CommonStatusCodes.SUCCESS;
    }
}
