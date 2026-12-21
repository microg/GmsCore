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
import android.util.Log;

import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.WearableStatusCodes;
import com.google.android.gms.wearable.internal.CapabilityInfoParcelable;
import com.google.android.gms.wearable.internal.NodeParcelable;

import org.microg.gms.common.PackageUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class CapabilityManager {
    private static final Uri ROOT = Uri.parse("wear:/capabilities/");
    private final Context context;
    private final WearableImpl wearable;
    private final String packageName;

    private final Set<String> capabilities = Collections.synchronizedSet(new HashSet<String>());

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
        if (capability == null) return new HashSet<>();
        String expectedPath = buildCapabilityUri(capability, false).getPath();
        DataHolder dataHolder = wearable.getCapabilityDataItemAsHolder(packageName, expectedPath);
        if (dataHolder == null) return new HashSet<>();
        try {
            Set<String> nodes = new HashSet<>();
            for (int i = 0; i < dataHolder.getCount(); i++) {
                if (!expectedPath.equals(dataHolder.getString("path", i, 0))) continue;
                nodes.add(dataHolder.getString("host", i, 0));
            }
            return nodes;
        } finally {
            dataHolder.close();
        }
    }

    public int add(String capability) {
        if (this.capabilities.contains(capability)) {
            return WearableStatusCodes.DUPLICATE_CAPABILITY;
        }
        DataItemInternal dataItem = new DataItemInternal(buildCapabilityUri(capability, true));
        DataItemRecord record = wearable.putDataItem(packageName, PackageUtils.firstSignatureDigest(context, packageName), wearable.getLocalNodeId(), dataItem);
        this.capabilities.add(capability);
        wearable.syncRecordToAll(record);
        notifyChanged(capability);
        return CommonStatusCodes.SUCCESS;
    }

    public int remove(String capability) {
        if (!this.capabilities.contains(capability)) {
            return WearableStatusCodes.UNKNOWN_CAPABILITY;
        }
        wearable.deleteDataItems(buildCapabilityUri(capability, true), packageName);
        capabilities.remove(capability);
        notifyChanged(capability);
        return CommonStatusCodes.SUCCESS;
    }

    private void notifyChanged(String capability) {
        try {
            List<NodeParcelable> nodes = new ArrayList<>();
            for (String host : getNodesForCapability(capability)) {
                nodes.add(new NodeParcelable(host, host));
            }
            wearable.onCapabilityChanged(new CapabilityInfoParcelable(capability, nodes));
        } catch (Exception e) {
            Log.w("GmsWearCap", e);
        }
    }

    public Set<String> list() {
        synchronized (capabilities) {
            return new HashSet<>(capabilities);
        }
    }

    public Set<String> listAll() {
        Map<String, Set<String>> grouped = getNodesByCapability();
        if (grouped == null) return list();
        return new HashSet<>(grouped.keySet());
    }

    public Map<String, Set<String>> getNodesByCapability() {
        Map<String, Set<String>> result = new HashMap<>();
        synchronized (capabilities) {
            for (String name : capabilities) {
                result.put(name, new HashSet<String>());
            }
        }
        DataHolder holder = null;
        try {
            String sig = PackageUtils.firstSignatureDigest(context, packageName);
            String prefix = "/capabilities/" + packageName + "/" + sig + "/";
            holder = wearable.getCapabilityDataItemsAsHolder(packageName, prefix);
            if (holder == null) return null;
            for (int i = 0; i < holder.getCount(); i++) {
                String path = holder.getString("path", i, 0);
                if (path != null && path.startsWith(prefix) && path.length() > prefix.length()) {
                    String name = Uri.decode(path.substring(prefix.length()));
                    Set<String> hosts = result.get(name);
                    if (hosts == null) {
                        hosts = new HashSet<String>();
                        result.put(name, hosts);
                    }
                    hosts.add(holder.getString("host", i, 0));
                }
            }
        } catch (Exception e) {
            Log.w("GmsWearCap", e);
            return null;
        } finally {
            if (holder != null) holder.close();
        }
        return result;
    }
}
