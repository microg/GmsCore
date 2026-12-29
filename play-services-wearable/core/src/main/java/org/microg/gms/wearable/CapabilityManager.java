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
import android.net.Uri;

import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.WearableStatusCodes;
import com.google.android.gms.wearable.internal.NodeParcelable;

import org.microg.gms.common.PackageUtils;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public class CapabilityManager {
    private static final Uri ROOT = Uri.parse("wear:/capabilities/");
    private final Context context;
    private final WearableImpl wearable;
    private final String packageName;

    public CapabilityManager(Context context, WearableImpl wearable, String packageName) {
        this.context = context;
        this.wearable = wearable;
        this.packageName = packageName;
    }

    private Uri buildCapabilityUri(String capability, boolean withAuthority) {
        Uri.Builder builder = ROOT.buildUpon();
        if (withAuthority) builder.authority(wearable.getLocalNodeId());
        builder.appendPath(packageName);
        builder.appendPath(PackageUtils.firstSignatureDigest(context, packageName));
        builder.appendPath(Uri.encode(capability));
        return builder.build();
    }

    public Set<String> getNodesForCapability(String capability) {
        Set<String> nodes = new HashSet<>();
        DataHolder dataHolder = wearable.getDataItemsByUriAsHolder(buildCapabilityUri(capability, false), packageName);
        if (dataHolder == null) return nodes;
        try {
            for (int i = 0; i < dataHolder.getCount(); i++) {
                nodes.add(dataHolder.getString("host", i, 0));
            }
        } finally {
            dataHolder.close();
        }
        return nodes;
    }

    /**
     * Returns all capabilities known to this device - including copies synced from remote
     * nodes - as a map from capability name to the set of node IDs that declare it.
     * Note that a {@code WearableServiceImpl} is created per request, so this reads the
     * state from the database rather than from an in-memory cache.
     */
    public Map<String, Set<String>> getAllCapabilities() {
        Map<String, Set<String>> result = new LinkedHashMap<>();
        DataHolder dataHolder = wearable.getCapabilitiesAsHolder();
        if (dataHolder == null) return result;
        try {
            for (int row = 0; row < dataHolder.getCount(); row++) {
                String host = dataHolder.getString("host", row, 0);
                String path = dataHolder.getString("path", row, 0);
                if (host == null || path == null) continue;
                // Paths look like /capabilities/{packageName}/{signatureDigest}/{capability}
                String[] parts = path.split("/", 5);
                if (parts.length < 5) continue;
                String capability = Uri.decode(parts[4]);
                Set<String> nodes = result.get(capability);
                if (nodes == null) {
                    nodes = new HashSet<>();
                    result.put(capability, nodes);
                }
                nodes.add(host);
            }
        } finally {
            dataHolder.close();
        }
        return result;
    }

    public int add(String capability) {
        if (getNodesForCapability(capability).contains(wearable.getLocalNodeId())) {
            return WearableStatusCodes.DUPLICATE_CAPABILITY;
        }
        DataItemInternal dataItem = new DataItemInternal(buildCapabilityUri(capability, true));
        DataItemRecord record = wearable.putDataItem(packageName, PackageUtils.firstSignatureDigest(context, packageName), wearable.getLocalNodeId(), dataItem);
        wearable.syncRecordToAll(record);
        return CommonStatusCodes.SUCCESS;
    }

    public int remove(String capability) {
        if (getNodesForCapability(capability).isEmpty()) {
            return WearableStatusCodes.UNKNOWN_CAPABILITY;
        }
        wearable.deleteDataItems(buildCapabilityUri(capability, true), packageName);
        return CommonStatusCodes.SUCCESS;
    }
}
