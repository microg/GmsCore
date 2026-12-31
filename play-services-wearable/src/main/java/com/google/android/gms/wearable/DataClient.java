/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import com.google.android.gms.common.api.GoogleApi;
import com.google.android.gms.common.api.Releasable;
import com.google.android.gms.tasks.Task;

import org.microg.gms.common.PublicApi;

import java.io.InputStream;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@PublicApi
public abstract class DataClient extends GoogleApi<Wearable.WearableOptions> {
    public static final String ACTION_DATA_CHANGED = "com.google.android.gms.wearable.DATA_CHANGED";
    public static final int FILTER_LITERAL = 0;
    public static final int FILTER_PREFIX = 1;

    public DataClient(Context context, Settings settings) {
        super(context, Wearable.API, Wearable.WearableOptions.DEFAULT, settings);
    }

    public DataClient(Activity activity, Settings settings) {
        super(activity, Wearable.API, Wearable.WearableOptions.DEFAULT, settings);
    }

    protected DataClient(Context context, Wearable.WearableOptions options, Settings settings) {
        super(context, Wearable.API, options != null ? options : Wearable.WearableOptions.DEFAULT, settings);
    }

    protected DataClient(Activity activity, Wearable.WearableOptions options, Settings settings) {
        super(activity, Wearable.API, options != null ? options : Wearable.WearableOptions.DEFAULT, settings);
    }

    public abstract Task<Void> addListener(OnDataChangedListener listener);

    public abstract Task<Void> addListener(OnDataChangedListener listener, Uri uri, @FilterType int filterType);

    public abstract Task<Integer> deleteDataItems(Uri uri);

    public abstract Task<Integer> deleteDataItems(Uri uri, @FilterType int filterType);

    public abstract Task<DataItem> getDataItem(Uri uri);

    public abstract Task<DataItemBuffer> getDataItems();

    public abstract Task<DataItemBuffer> getDataItems(Uri uri);

    public abstract Task<DataItemBuffer> getDataItems(Uri uri, @FilterType int filterType);

    public abstract Task<GetFdForAssetResponse> getFdForAsset(Asset asset);

    public abstract Task<GetFdForAssetResponse> getFdForAsset(DataItemAsset asset);

    public abstract Task<DataItem> putDataItem(PutDataRequest request);

    public abstract Task<Boolean> removeListener(OnDataChangedListener listener);

    @Retention(RetentionPolicy.SOURCE)
    public @interface FilterType {
    }

    public interface OnDataChangedListener extends DataApi.DataListener {
        @Override
        void onDataChanged(DataEventBuffer dataEvents);
    }

    public abstract static class GetFdForAssetResponse implements Releasable {
        public abstract ParcelFileDescriptor getFdForAsset();

        public abstract InputStream getInputStream();
    }
}
