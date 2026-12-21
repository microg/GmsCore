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

import java.util.HashMap;
import java.util.Map;

@PublicApi
public class DataItemBuffer extends AbstractDataBuffer<DataItem> implements Result {
    private final Status status;

    @PublicApi(exclude = true)
    public DataItemBuffer(DataHolder dataHolder) {
        super(dataHolder);
        this.status = new Status(dataHolder != null ? dataHolder.getStatusCode() : 8);
    }

    @Override
    public DataItem get(int position) {
        if (dataHolder == null || position < 0 || position >= dataHolder.getCount()) {
            return null;
        }
        int windowIndex = dataHolder.getWindowIndex(position);
        String rawPath = dataHolder.getString("path", position, windowIndex);
        Uri uri;
        if (rawPath != null && rawPath.startsWith("wear:")) {
            uri = Uri.parse(rawPath);
        } else {
            String host = null;
            try {
                host = dataHolder.getString("host", position, windowIndex);
            } catch (Exception ignored) {
            }
            Uri.Builder builder = new Uri.Builder().scheme("wear");
            if (host != null && !host.isEmpty()) {
                builder.authority(host);
            }
            if (rawPath != null) {
                builder.path(rawPath);
            }
            uri = builder.build();
        }
        Map<String, DataItemAssetParcelable> assets = new HashMap<>();
        try {
            if (!dataHolder.hasNull("asset_key", position, windowIndex) && !dataHolder.hasNull("asset_id", position, windowIndex)) {
                String key = dataHolder.getString("asset_key", position, windowIndex);
                String id = dataHolder.getString("asset_id", position, windowIndex);
                if (key != null && id != null) {
                    assets.put(key, new DataItemAssetParcelable(id, key));
                }
            }
        } catch (Exception ignored) {
        }
        DataItemParcelable parcelable = new DataItemParcelable(uri, assets);
        try {
            if (!dataHolder.hasNull("data", position, windowIndex)) {
                parcelable.data = dataHolder.getByteArray("data", position, windowIndex);
            }
        } catch (Exception ignored) {
        }
        return parcelable;
    }

    @Override
    public Status getStatus() {
        return status;
    }
}
