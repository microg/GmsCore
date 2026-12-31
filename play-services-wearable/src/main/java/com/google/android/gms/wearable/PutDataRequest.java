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
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Base64;

import com.google.android.gms.wearable.internal.DataItemAssetParcelable;

import org.microg.gms.common.PublicApi;
import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;

import java.security.SecureRandom;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.TimeUnit;

/**
 * {@link PutDataRequest} is used to create new data items in the Android Wear network.
 */
@PublicApi
public class PutDataRequest extends AutoSafeParcelable {
    public static final String WEAR_URI_SCHEME = "wear";
    private static final long DEFAULT_SYNC_DEADLINE = TimeUnit.MINUTES.toMillis(30);
    private static final Random AUTO_ID_RANDOM = new SecureRandom();

    @SafeParceled(1)
    private int versionCode = 1;
    @SafeParceled(2)
    private final Uri uri;
    @SafeParceled(4)
    private final Bundle assets;
    @SafeParceled(5)
    private byte[] data;
    @SafeParceled(6)
    private long syncDeadline = DEFAULT_SYNC_DEADLINE;

    private PutDataRequest() {
        this.uri = null;
        this.assets = new Bundle();
    }

    private PutDataRequest(Uri uri) {
        if (uri == null) {
            throw new IllegalArgumentException("uri must not be null");
        }
        this.uri = uri;
        this.assets = new Bundle();
    }

    public static PutDataRequest create(Uri uri) {
        return new PutDataRequest(uri);
    }

    public static PutDataRequest create(String path) {
        if (path == null || path.isEmpty()) {
            throw new IllegalArgumentException("An empty path was supplied.");
        } else if (!path.startsWith("/") || path.startsWith("//")) {
            throw new IllegalArgumentException("A path must start with a single / .");
        } else {
            return create(new Uri.Builder().scheme(WEAR_URI_SCHEME).path(path).build());
        }
    }

    public static PutDataRequest createFromDataItem(DataItem source) {
        if (source == null) {
            throw new IllegalArgumentException("source must not be null");
        }
        PutDataRequest dataRequest = new PutDataRequest(source.getUri());
        dataRequest.data = source.getData();
        Map<String, DataItemAsset> sourceAssets = source.getAssets();
        if (sourceAssets != null) {
            for (Map.Entry<String, DataItemAsset> entry : sourceAssets.entrySet()) {
                DataItemAsset itemAsset = entry.getValue();
                if (entry.getKey() == null || itemAsset == null || itemAsset.getId() == null) {
                    throw new IllegalStateException("Cannot create an asset for a put request without a digest: " + entry.getKey());
                }
                dataRequest.putAsset(entry.getKey(), Asset.createFromRef(itemAsset.getId()));
            }
        }
        return dataRequest;
    }

    public static PutDataRequest createWithAutoAppendedId(String pathPrefix) {
        if (pathPrefix == null || pathPrefix.isEmpty()) {
            throw new IllegalArgumentException("An empty path was supplied.");
        }
        if (!pathPrefix.startsWith("/") || pathPrefix.startsWith("//")) {
            throw new IllegalArgumentException("A path must start with a single / .");
        }
        StringBuilder sb = new StringBuilder(pathPrefix);
        if (!pathPrefix.endsWith("/")) {
            sb.append('/');
        }
        sb.append("android").append(AUTO_ID_RANDOM.nextLong());
        return new PutDataRequest(new Uri.Builder().scheme(WEAR_URI_SCHEME).path(sb.toString()).build());
    }

    public Asset getAsset(String key) {
        if (key == null) {
            throw new IllegalArgumentException("key must not be null");
        }
        assets.setClassLoader(Asset.class.getClassLoader());
        return assets.getParcelable(key);
    }

    public Map<String, Asset> getAssets() {
        Map<String, Asset> map = new HashMap<String, Asset>();
        assets.setClassLoader(DataItemAssetParcelable.class.getClassLoader());
        for (String key : assets.keySet()) {
            Asset asset = assets.getParcelable(key);
            if (asset != null) {
                map.put(key, asset);
            }
        }
        return Collections.unmodifiableMap(map);
    }

    public byte[] getData() {
        return data;
    }

    public Uri getUri() {
        return uri;
    }

    public boolean hasAsset(String key) {
        if (key == null) {
            throw new IllegalArgumentException("key must not be null");
        }
        return assets.containsKey(key);
    }

    public boolean isUrgent() {
        return syncDeadline == 0L;
    }

    public PutDataRequest setUrgent() {
        this.syncDeadline = 0L;
        return this;
    }

    public long getSyncDeadline() {
        return syncDeadline;
    }

    public PutDataRequest putAsset(String key, Asset value) {
        if (key == null || value == null) {
            throw new IllegalArgumentException("key and asset must not be null");
        }
        assets.putParcelable(key, value);
        return this;
    }

    public PutDataRequest removeAsset(String key) {
        if (key == null) {
            throw new IllegalArgumentException("key must not be null");
        }
        assets.remove(key);
        return this;
    }

    public PutDataRequest setData(byte[] data) {
        this.data = data;
        return this;
    }

    @Override
    public String toString() {
        return toString(false);
    }

    public String toString(boolean verbose) {
        StringBuilder sb = new StringBuilder();
        sb.append("PutDataRequest[uri=").append(uri)
                .append(", dataSz=").append(data == null ? "null" : data.length)
                .append(", numAssets=").append(assets.size())
                .append(", syncDeadline=").append(syncDeadline);
        if (verbose && !assets.isEmpty()) {
            sb.append(", assets=[");
            for (Map.Entry<String, Asset> entry : getAssets().entrySet()) {
                sb.append(entry.getKey()).append('=').append(entry.getValue()).append(", ");
            }
            if (sb.charAt(sb.length() - 1) == ' ') {
                sb.delete(sb.length() - 2, sb.length());
            }
            sb.append(']');
        }
        sb.append("]");
        return sb.toString();
    }

    public static final Creator<PutDataRequest> CREATOR = new AutoCreator<PutDataRequest>(PutDataRequest.class);
}
