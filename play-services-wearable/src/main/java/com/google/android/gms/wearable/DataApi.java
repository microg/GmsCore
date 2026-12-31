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
import android.os.ParcelFileDescriptor;

import com.google.android.gms.common.api.GoogleApiClient;
import com.google.android.gms.common.api.PendingResult;
import com.google.android.gms.common.api.Releasable;
import com.google.android.gms.common.api.Result;
import com.google.android.gms.common.api.Status;

import org.microg.gms.common.PublicApi;

import java.io.InputStream;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@PublicApi
public interface DataApi {
    String ACTION_DATA_CHANGED = "com.google.android.gms.wearable.DATA_CHANGED";
    int FILTER_LITERAL = 0;
    int FILTER_PREFIX = 1;

    PendingResult<Status> addListener(GoogleApiClient client, DataListener listener);

    PendingResult<Status> addListener(GoogleApiClient client, DataListener listener, Uri uri, @FilterType int filterType);

    PendingResult<DeleteDataItemsResult> deleteDataItems(GoogleApiClient client, Uri uri);

    PendingResult<DeleteDataItemsResult> deleteDataItems(GoogleApiClient client, Uri uri, @FilterType int filterType);

    PendingResult<DataItemResult> getDataItem(GoogleApiClient client, Uri uri);

    PendingResult<DataItemBuffer> getDataItems(GoogleApiClient client);

    PendingResult<DataItemBuffer> getDataItems(GoogleApiClient client, Uri uri);

    PendingResult<DataItemBuffer> getDataItems(GoogleApiClient client, Uri uri, @FilterType int filterType);

    PendingResult<GetFdForAssetResult> getFdForAsset(GoogleApiClient client, DataItemAsset asset);

    PendingResult<GetFdForAssetResult> getFdForAsset(GoogleApiClient client, Asset asset);

    PendingResult<DataItemResult> putDataItem(GoogleApiClient client, PutDataRequest request);

    PendingResult<Status> removeListener(GoogleApiClient client, DataListener listener);

    @Retention(RetentionPolicy.SOURCE)
    @interface FilterType {
    }

    interface DataItemResult extends Result {
        DataItem getDataItem();
    }

    interface DataListener {
        void onDataChanged(DataEventBuffer dataEvents);
    }

    interface DeleteDataItemsResult extends Result {
        int getNumDeleted();
    }

    interface GetFdForAssetResult extends Releasable, Result {
        ParcelFileDescriptor getFd();

        InputStream getInputStream();
    }
}
