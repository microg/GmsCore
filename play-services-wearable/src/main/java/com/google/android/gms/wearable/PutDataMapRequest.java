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

import java.util.List;

/**
 * PutDataMapRequest is a DataMap-aware version of {@link PutDataRequest}.
 */
@PublicApi
public class PutDataMapRequest {
    private final PutDataRequest putDataRequest;
    private final DataMap dataMap;

    private PutDataMapRequest(PutDataRequest putDataRequest, DataMap sourceMap) {
        this.putDataRequest = putDataRequest;
        this.dataMap = new DataMap();
        if (sourceMap != null) {
            this.dataMap.putAll(sourceMap);
        }
    }

    public PutDataRequest asPutDataRequest() {
        DataBundleUtil.AssetAnnotatedDataBundle bundle = DataBundleUtil.createDataBundle(dataMap);
        putDataRequest.setData(bundle.getData());
        List<Asset> assets = bundle.getAssets();
        for (int i = 0; i < assets.size(); i++) {
            Asset asset = assets.get(i);
            if (asset == null) {
                throw new IllegalStateException("asset cannot be null: key index=" + i);
            }
            putDataRequest.putAsset(Integer.toString(i), asset);
        }
        return putDataRequest;
    }

    public static PutDataMapRequest create(String path) {
        return new PutDataMapRequest(PutDataRequest.create(path), null);
    }

    public static PutDataMapRequest createFromDataMapItem(DataMapItem source) {
        if (source == null) {
            throw new IllegalArgumentException("source must not be null");
        }
        return new PutDataMapRequest(PutDataRequest.create(source.getUri()), source.getDataMap());
    }

    public static PutDataMapRequest createWithAutoAppendedId(String pathPrefix) {
        return new PutDataMapRequest(PutDataRequest.createWithAutoAppendedId(pathPrefix), null);
    }

    public DataMap getDataMap() {
        return dataMap;
    }

    public Uri getUri() {
        return putDataRequest.getUri();
    }

    public boolean isUrgent() {
        return putDataRequest.isUrgent();
    }

    public PutDataMapRequest setUrgent() {
        putDataRequest.setUrgent();
        return this;
    }
}
