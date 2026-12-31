/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import android.net.Uri;

import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.DataItem;
import com.google.android.gms.wearable.DataItemAsset;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public class DataItemRef implements DataItem {
    private final DataHolder dataHolder;
    private final int startRow;
    private final int rowCount;

    public DataItemRef(DataHolder dataHolder, int startRow, int rowCount) {
        this.dataHolder = dataHolder;
        this.startRow = startRow;
        this.rowCount = rowCount;
    }

    @Override
    public Uri getUri() {
        int win = dataHolder.getWindowIndex(startRow);
        String rawPath = dataHolder.getString("path", startRow, win);
        if (rawPath == null) return null;
        if (rawPath.startsWith("wear:")) {
            return Uri.parse(rawPath);
        }
        String host = dataHolder.hasColumn("host") ? dataHolder.getString("host", startRow, win) : null;
        if (host != null && !host.isEmpty()) {
            return Uri.parse("wear://" + host + (rawPath.startsWith("/") ? rawPath : "/" + rawPath));
        }
        return Uri.parse("wear:" + (rawPath.startsWith("/") ? rawPath : "/" + rawPath));
    }

    @Override
    public byte[] getData() {
        int win = dataHolder.getWindowIndex(startRow);
        return dataHolder.hasNull("data", startRow, win) ? null : dataHolder.getByteArray("data", startRow, win);
    }

    @Override
    public Map<String, DataItemAsset> getAssets() {
        Map<String, DataItemAsset> map = new HashMap<String, DataItemAsset>();
        for (int i = 0; i < rowCount; i++) {
            int row = startRow + i;
            int win = dataHolder.getWindowIndex(row);
            String key = dataHolder.hasColumn("asset_key") ? dataHolder.getString("asset_key", row, win) : null;
            String id = dataHolder.hasColumn("asset_id") ? dataHolder.getString("asset_id", row, win) : null;
            if (key != null && id != null) {
                map.put(key, new DataItemAssetParcelable(id, key));
            }
        }
        return Collections.unmodifiableMap(map);
    }

    @Override
    public DataItem setData(byte[] data) {
        throw new UnsupportedOperationException();
    }

    @Override
    public DataItem freeze() {
        Map<String, DataItemAssetParcelable> frozenAssets = new HashMap<String, DataItemAssetParcelable>();
        for (Map.Entry<String, DataItemAsset> entry : getAssets().entrySet()) {
            DataItemAsset asset = entry.getValue();
            frozenAssets.put(entry.getKey(), new DataItemAssetParcelable(asset.getId(), asset.getDataItemKey()));
        }
        DataItemParcelable parcelable = new DataItemParcelable(getUri(), frozenAssets);
        byte[] raw = getData();
        parcelable.data = raw != null ? raw.clone() : null;
        return parcelable;
    }

    @Override
    public boolean isDataValid() {
        return dataHolder != null && !dataHolder.isClosed();
    }

    @Override
    public String toString() {
        byte[] d = getData();
        return "DataItemRef{uri=" + getUri() + ", dataSz=" + (d == null ? "null" : d.length) + ", numAssets=" + getAssets().size() + "}";
    }
}
