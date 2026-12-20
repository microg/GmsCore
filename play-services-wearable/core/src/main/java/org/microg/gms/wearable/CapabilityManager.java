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

import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.wearable.WearableStatusCodes;
import com.google.android.gms.wearable.internal.CapabilityInfoParcelable;
import com.google.android.gms.wearable.internal.NodeParcelable;

import org.microg.gms.common.Constants;
import org.microg.gms.common.PackageUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Capabilities are data items at /capabilities/&lt;package&gt;/&lt;signature&gt;/&lt;capability&gt; on the announcing node.
 * Peers store and sync them as owned by GmsCore itself, not by the declaring app.
 */
public class CapabilityManager {
    static final int FILTER_ALL = 0;
    static final int FILTER_REACHABLE = 1;
    private static final String OWNER_PACKAGE = Constants.GMS_PACKAGE_NAME;
    private static final String OWNER_SIGNATURE = Constants.GMS_PACKAGE_SIGNATURE_SHA1;

    private final Context context;
    private final WearableImpl wearable;
    private final String packageName;

    private Set<String> capabilities = new HashSet<String>();

    public CapabilityManager(Context context, WearableImpl wearable, String packageName) {
        this.context = context;
        this.wearable = wearable;
        this.packageName = packageName;
    }

    private String pathPrefix() {
        return "/capabilities/" + packageName + "/" + PackageUtils.firstSignatureDigest(context, packageName) + "/";
    }

    public CapabilityInfoParcelable getCapability(String capability, int nodeFilter) {
        Map<String, CapabilityInfoParcelable> found = query(pathPrefix() + Uri.encode(capability), nodeFilter);
        CapabilityInfoParcelable info = found.get(capability);
        return info != null ? info : new CapabilityInfoParcelable(capability, new ArrayList<>());
    }

    public List<CapabilityInfoParcelable> getAllCapabilities(int nodeFilter) {
        return new ArrayList<>(query(pathPrefix(), nodeFilter).values());
    }

    private Map<String, CapabilityInfoParcelable> query(String path, int nodeFilter) {
        Map<String, NodeParcelable> connected = new LinkedHashMap<>();
        for (NodeParcelable node : wearable.getConnectedNodesParcelableList()) connected.put(node.getId(), node);
        Map<String, List<NodeParcelable>> nodesByCapability = new LinkedHashMap<>();
        String localNodeId = wearable.getLocalNodeId();
        try (Cursor cursor = wearable.getCapabilityItems(OWNER_PACKAGE, OWNER_SIGNATURE, path)) {
            int hostColumn = cursor.getColumnIndexOrThrow("host");
            int pathColumn = cursor.getColumnIndexOrThrow("path");
            while (cursor.moveToNext()) {
                String host = cursor.getString(hostColumn);
                // Capability queries never report the local node, whatever the filter.
                if (localNodeId.equals(host)) continue;
                NodeParcelable node = connected.get(host);
                if (node == null) {
                    if (nodeFilter == FILTER_REACHABLE) continue;
                    node = new NodeParcelable(host, host);
                }
                // The cursor re-encodes the stored path into wear://host/path, so the segment comes back as the stored
                // Uri.encode()d capability and needs one more decode.
                String capability = Uri.decode(Uri.parse(cursor.getString(pathColumn)).getLastPathSegment());
                List<NodeParcelable> nodes = nodesByCapability.get(capability);
                if (nodes == null) nodesByCapability.put(capability, nodes = new ArrayList<>());
                if (!nodes.contains(node)) nodes.add(node);
            }
        }
        Map<String, CapabilityInfoParcelable> result = new LinkedHashMap<>();
        for (Map.Entry<String, List<NodeParcelable>> entry : nodesByCapability.entrySet()) {
            result.put(entry.getKey(), new CapabilityInfoParcelable(entry.getKey(), entry.getValue()));
        }
        return result;
    }

    public int add(String capability) {
        if (this.capabilities.contains(capability)) {
            return WearableStatusCodes.DUPLICATE_CAPABILITY;
        }
        DataItemInternal dataItem = new DataItemInternal(wearable.getLocalNodeId(), pathPrefix() + Uri.encode(capability));
        DataItemRecord record = wearable.putDataItem(OWNER_PACKAGE, OWNER_SIGNATURE, wearable.getLocalNodeId(), dataItem);
        this.capabilities.add(capability);
        wearable.syncRecordToAll(record);
        return CommonStatusCodes.SUCCESS;
    }

    public int remove(String capability) {
        if (!this.capabilities.contains(capability)) {
            return WearableStatusCodes.UNKNOWN_CAPABILITY;
        }
        wearable.deleteDataItems(OWNER_PACKAGE, OWNER_SIGNATURE, wearable.getLocalNodeId(), pathPrefix() + Uri.encode(capability));
        capabilities.remove(capability);
        return CommonStatusCodes.SUCCESS;
    }
}
