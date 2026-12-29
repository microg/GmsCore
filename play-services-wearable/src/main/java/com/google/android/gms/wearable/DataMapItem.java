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
 * A {@link DataMap} wrapped around a {@link DataItem}, as delivered to
 * {@code WearableListenerService}s and returned by {@code DataApi#getDataItem}.
 */
@PublicApi
public class DataMapItem {
    private DataMap dataMap;
    private Uri uri;

    /**
     * Provides a {@link DataMapItem} wrapping a dataItem.
     *
     * @param dataItem the base for the wrapped {@link DataMapItem}. {@code dataItem} should not
     *                 be modified after wrapping it.
     */
    public static DataMapItem fromDataItem(DataItem dataItem) {
        DataMapItem dataMapItem = new DataMapItem();
        dataMapItem.uri = dataItem.getUri();
        dataMapItem.dataMap = dataItem.getData() != null
                ? DataBundleUtil.readDataMap(dataItem.getData(), assetsInIndexOrder(dataItem))
                : new DataMap();
        return dataMapItem;
    }

    /**
     * Assets of a data item are stored under their index within the serialized {@link DataMap}
     * (see {@link PutDataMapRequest#asPutDataRequest()}). Restores them in index order so that
     * the index references inside the bundle resolve when reading back.
     */
    private static List<Asset> assetsInIndexOrder(DataItem dataItem) {
        Map<String, DataItemAsset> assets = dataItem.getAssets();
        List<Asset> result = new ArrayList<Asset>(assets.size());
        for (int i = 0; i < assets.size(); i++) {
            DataItemAsset asset = assets.get(String.valueOf(i));
            result.add(asset != null ? Asset.createFromRef(asset.getId()) : null);
        }
        return result;
    }

    public DataMap getDataMap() {
        return dataMap;
    }

    public Uri getUri() {
        return uri;
    }
}
