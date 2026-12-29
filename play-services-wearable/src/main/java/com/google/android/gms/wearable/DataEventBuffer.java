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
 * Buffer of {@link DataEvent}s delivered to {@link DataApi.DataListener}s and
 * {@link WearableListenerService}s. The service delivers events as a {@link DataHolder} with the
 * columns {@code event_type, path, data, tags, asset_key, asset_id}: one row per changed
 * item/asset pair, or a single row for a deletion. Consecutive rows with the same event type and
 * path are grouped into one {@link DataEvent}.
 */
@PublicApi
public class DataEventBuffer extends AbstractDataBuffer<DataEvent> implements Result {
    private final Status status;
    private final List<DataEvent> events = new ArrayList<DataEvent>();

    @PublicApi(exclude = true)
    public DataEventBuffer(DataHolder dataHolder) {
        super(dataHolder);
        status = dataHolder != null ? new Status(dataHolder.getStatusCode()) : new Status(0);
        if (dataHolder != null) {
            int currentType = 0;
            String currentPath = null;
            byte[] currentData = null;
            Map<String, DataItemAssetParcelable> currentAssets = null;
            for (int row = 0; row <= dataHolder.getCount(); row++) {
                int eventType = 0;
                String path = null;
                boolean eof = row == dataHolder.getCount();
                if (!eof) {
                    int windowIndex = dataHolder.getWindowIndex(row);
                    eventType = dataHolder.getInteger("event_type", row, windowIndex);
                    path = dataHolder.getString("path", row, windowIndex);
                }
                if (!eof && eventType == currentType && path != null && path.equals(currentPath)) {
                    // Continuation row of the current event: fold in the asset.
                    int windowIndex = dataHolder.getWindowIndex(row);
                    byte[] data = dataHolder.getByteArray("data", row, windowIndex);
                    if (data != null) currentData = data;
                    String assetKey = dataHolder.getString("asset_key", row, windowIndex);
                    String assetId = dataHolder.getString("asset_id", row, windowIndex);
                    if (assetKey != null && assetId != null && currentAssets != null) {
                        currentAssets.put(assetKey, new DataItemAssetParcelable(assetId, assetKey));
                    }
                    continue;
                }
                // Flush the previous event.
                if (currentPath != null) {
                    events.add(buildEvent(currentType, currentPath, currentData, currentAssets));
                }
                currentType = eventType;
                currentPath = path;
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

    private static DataEvent buildEvent(int type, String path, byte[] data, Map<String, DataItemAssetParcelable> assets) {
        DataItemParcelable item = new DataItemParcelable(Uri.parse(path), assets != null ? assets : new HashMap<String, DataItemAssetParcelable>());
        if (type == DataEvent.TYPE_CHANGED && data != null) item.setData(data);
        return new DataEventImpl(type, item);
    }

    @Override
    public DataEvent get(int position) {
        return events.get(position);
    }

    @Override
    public int getCount() {
        return events.size();
    }

    @Override
    public Status getStatus() {
        return status;
    }

    public static class DataEventImpl implements DataEvent {
        private final int type;
        private final DataItem dataItem;

        public DataEventImpl(int type, DataItem dataItem) {
            this.type = type;
            this.dataItem = dataItem;
        }

        @Override
        public DataItem getDataItem() {
            return dataItem;
        }

        @Override
        public int getType() {
            return type;
        }

        @Override
        public DataEvent freeze() {
            return this;
        }

        @Override
        public boolean isDataValid() {
            return true;
        }
    }
}
