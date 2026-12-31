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

import org.microg.gms.common.PublicApi;
import org.microg.gms.wearable.databundle.DataBundleUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Creates a new dataItem-like object containing structured and serializable data.
 */
@PublicApi
public class DataMapItem {
    private final Uri uri;
    private final DataMap dataMap;

    private DataMapItem(DataItem source) {
        this.uri = source.getUri();
        this.dataMap = extractMap(source.freeze());
    }

    @PublicApi(exclude = true)
    DataMapItem(Uri uri, DataMap dataMap) {
        this.uri = uri;
        this.dataMap = dataMap;
    }

    private static DataMap extractMap(DataItem dataItem) {
        byte[] raw = dataItem.getData();
        Map<String, DataItemAsset> itemAssets = dataItem.getAssets();
        if (raw == null && (itemAssets == null || itemAssets.isEmpty())) {
            return new DataMap();
        }
        if (raw == null) {
            throw new IllegalArgumentException("Cannot create DataMapItem from a DataItem that doesn't have data");
        }
        List<Asset> orderedAssets = new ArrayList<Asset>();
        int assetCount = itemAssets != null ? itemAssets.size() : 0;
        for (int i = 0; i < assetCount; i++) {
            DataItemAsset ref = itemAssets.get(Integer.toString(i));
            if (ref == null) {
                throw new IllegalStateException("Cannot find DataItemAsset referenced in data at " + i + " for " + dataItem);
            }
            orderedAssets.add(Asset.createFromRef(ref.getId()));
        }
        return DataBundleUtil.readDataMap(raw, orderedAssets);
    }

    public static DataMapItem fromDataItem(DataItem dataItem) {
        if (dataItem == null) {
            throw new IllegalStateException("provided dataItem is null");
        }
        return new DataMapItem(dataItem);
    }

    public DataMap getDataMap() {
        return dataMap;
    }

    public Uri getUri() {
        return uri;
    }
}
