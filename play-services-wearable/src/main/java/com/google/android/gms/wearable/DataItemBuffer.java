/*
 * Copyright (C) 2013-2017 microG Project Team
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

package com.google.android.gms.wearable;

import android.net.Uri;

import com.google.android.gms.common.api.Result;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.data.AbstractDataBuffer;
import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.internal.DataItemAssetParcelable;
import com.google.android.gms.wearable.internal.DataItemParcelable;

import org.microg.gms.common.PublicApi;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Buffer of {@link DataItem}s returned by {@link DataApi#getDataItems} and friends. The service
 * delivers the items as a {@link DataHolder} with the columns
 * {@code host, path, data, tags, asset_key, asset_id} - one row per data item/asset pair. Rows
 * belonging to the same item (same host + path) are grouped into a single {@link DataItem} with
 * all of its assets attached.
 */
@PublicApi
public class DataItemBuffer extends AbstractDataBuffer<DataItem> implements Result {
    private final Status status;
    private final List<DataItem> items = new ArrayList<DataItem>();

    @PublicApi(exclude = true)
    public DataItemBuffer(DataHolder dataHolder) {
        super(dataHolder);
        status = dataHolder != null ? new Status(dataHolder.getStatusCode()) : new Status(0);
        if (dataHolder != null) {
            String currentUri = null;
            byte[] currentData = null;
            Map<String, DataItemAssetParcelable> currentAssets = null;
            for (int row = 0; row <= dataHolder.getCount(); row++) {
                String host = null;
                String path = null;
                boolean eof = row == dataHolder.getCount();
                if (!eof) {
                    int windowIndex = dataHolder.getWindowIndex(row);
                    host = dataHolder.getString("host", row, windowIndex);
                    path = dataHolder.getString("path", row, windowIndex);
                }
                String uri = eof || host == null || path == null ? null : "wear://" + host + path;
                if (!eof && (uri == null || uri.equals(currentUri))) {
                    // Continuation row of the current item (or an unreadable row): fold in the asset.
                    if (!eof) {
                        int windowIndex = dataHolder.getWindowIndex(row);
                        byte[] data = dataHolder.getByteArray("data", row, windowIndex);
                        if (data != null) currentData = data;
                        String assetKey = dataHolder.getString("asset_key", row, windowIndex);
                        String assetId = dataHolder.getString("asset_id", row, windowIndex);
                        if (assetKey != null && assetId != null && currentAssets != null) {
                            currentAssets.put(assetKey, new DataItemAssetParcelable(assetId, assetKey));
                        }
                    }
                    continue;
                }
                // Flush the previous item.
                if (currentUri != null) {
                    DataItemParcelable item = new DataItemParcelable(Uri.parse(currentUri), currentAssets != null ? currentAssets : new HashMap<String, DataItemAssetParcelable>());
                    if (currentData != null) item.setData(currentData);
                    items.add(item);
                }
                currentUri = uri;
                currentData = null;
                currentAssets = new HashMap<String, DataItemAssetParcelable>();
                if (!eof) {
                    int windowIndex = dataHolder.getWindowIndex(row);
                    currentData = dataHolder.getByteArray("data", row, windowIndex);
                    String assetKey = dataHolder.getString("asset_key", row, windowIndex);
                    String assetId = dataHolder.getString("asset_id", row, windowIndex);
                    if (assetKey != null && assetId != null) {
                        currentAssets.put(assetKey, new DataItemAssetParcelable(assetId, assetKey));
                    }
                }
            }
        }
    }

    @Override
    public DataItem get(int position) {
        return items.get(position);
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public Status getStatus() {
        return status;
    }
}
