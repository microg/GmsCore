/*
 * Copyright (C) 2013-2017 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.content.IntentFilter;
import android.net.Uri;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;

import com.google.android.gms.common.api.GoogleApiClient;
import com.google.android.gms.common.api.PendingResult;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.DataApi;
import com.google.android.gms.wearable.DataItem;
import com.google.android.gms.wearable.DataItemAsset;
import com.google.android.gms.wearable.DataItemBuffer;
import com.google.android.gms.wearable.PutDataRequest;
import com.google.android.gms.wearable.Wearable;
import com.google.android.gms.wearable.WearableStatusCodes;
import com.google.android.gms.wearable.internal.AddListenerRequest;
import com.google.android.gms.wearable.internal.DeleteDataItemsResponse;
import com.google.android.gms.wearable.internal.GetDataItemResponse;
import com.google.android.gms.wearable.internal.GetFdForAssetResponse;
import com.google.android.gms.wearable.internal.IWearableListener;
import com.google.android.gms.wearable.internal.PutDataResponse;
import com.google.android.gms.wearable.internal.RemoveListenerRequest;

import org.microg.gms.common.GmsConnector;

import java.io.IOException;
import java.io.InputStream;

public class DataApiImpl implements DataApi {
    @Override
    public PendingResult<Status> addListener(GoogleApiClient client, final DataListener listener) {
        return addListenerWithFilters(client, listener, new IntentFilter[]{WearableListenerPool.createFilter(ACTION_DATA_CHANGED)});
    }

    @Override
    public PendingResult<Status> addListener(GoogleApiClient client, final DataListener listener, Uri uri, int filterType) {
        if (uri == null) throw new IllegalArgumentException("uri must not be null");
        return addListenerWithFilters(client, listener, new IntentFilter[]{WearableListenerPool.createFilter(ACTION_DATA_CHANGED, uri, filterType)});
    }

    private PendingResult<Status> addListenerWithFilters(GoogleApiClient client, final DataListener listener, final IntentFilter[] filters) {
        final Looper looper = client != null ? client.getLooper() : Looper.getMainLooper();
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, Status>) (wearClient, resultProvider) -> {
            IWearableListener stub = WearableListenerPool.INSTANCE.getOrCreateDataStub(listener, looper);
            wearClient.getServiceInterface().addListener(new BaseWearableCallbacks() {
                @Override
                public void onStatus(Status status) {
                    resultProvider.onResultAvailable(status);
                }
            }, new AddListenerRequest(stub, filters, null, null));
        });
    }

    @Override
    public PendingResult<DeleteDataItemsResult> deleteDataItems(GoogleApiClient client, final Uri uri) {
        return deleteDataItems(client, uri, FILTER_LITERAL);
    }

    @Override
    public PendingResult<DeleteDataItemsResult> deleteDataItems(GoogleApiClient client, final Uri uri, final int filterType) {
        if (uri == null) throw new IllegalArgumentException("uri must not be null");
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, DeleteDataItemsResult>) (wearClient, resultProvider) ->
                wearClient.getServiceInterface().deleteDataItemsWithFilter(new BaseWearableCallbacks() {
                    @Override
                    public void onDeleteDataItemsResponse(DeleteDataItemsResponse response) {
                        resultProvider.onResultAvailable(new DeleteDataItemsResultImpl(new Status(response.statusCode), response.count));
                    }
                }, uri, filterType));
    }

    @Override
    public PendingResult<DataItemResult> getDataItem(GoogleApiClient client, final Uri uri) {
        if (uri == null) throw new IllegalArgumentException("uri must not be null");
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, DataItemResult>) (wearClient, resultProvider) ->
                wearClient.getServiceInterface().getDataItem(new BaseWearableCallbacks() {
                    @Override
                    public void onGetDataItemResponse(GetDataItemResponse response) {
                        resultProvider.onResultAvailable(new DataItemResultImpl(new Status(response.statusCode), response.dataItem));
                    }
                }, uri));
    }

    @Override
    public PendingResult<DataItemBuffer> getDataItems(GoogleApiClient client) {
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, DataItemBuffer>) (wearClient, resultProvider) ->
                wearClient.getServiceInterface().getDataItems(new BaseWearableCallbacks() {
                    @Override
                    public void onDataItemChanged(DataHolder dataHolder) {
                        resultProvider.onResultAvailable(new DataItemBuffer(dataHolder));
                    }
                }));
    }

    @Override
    public PendingResult<DataItemBuffer> getDataItems(GoogleApiClient client, Uri uri) {
        return getDataItems(client, uri, FILTER_LITERAL);
    }

    @Override
    public PendingResult<DataItemBuffer> getDataItems(GoogleApiClient client, final Uri uri, final int filterType) {
        if (uri == null) throw new IllegalArgumentException("uri must not be null");
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, DataItemBuffer>) (wearClient, resultProvider) ->
                wearClient.getServiceInterface().getDataItemsByUriWithFilter(new BaseWearableCallbacks() {
                    @Override
                    public void onDataItemChanged(DataHolder dataHolder) {
                        resultProvider.onResultAvailable(new DataItemBuffer(dataHolder));
                    }
                }, uri, filterType));
    }

    @Override
    public PendingResult<GetFdForAssetResult> getFdForAsset(GoogleApiClient client, DataItemAsset asset) {
        if (asset == null || asset.getId() == null) {
            throw new IllegalArgumentException("asset and asset id must not be null");
        }
        return getFdForAsset(client, Asset.createFromRef(asset.getId()));
    }

    @Override
    public PendingResult<GetFdForAssetResult> getFdForAsset(GoogleApiClient client, final Asset asset) {
        if (asset == null) throw new IllegalArgumentException("asset must not be null");
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, GetFdForAssetResult>) (wearClient, resultProvider) ->
                wearClient.getServiceInterface().getFdForAsset(new BaseWearableCallbacks() {
                    @Override
                    public void onGetFdForAssetResponse(GetFdForAssetResponse response) {
                        resultProvider.onResultAvailable(new GetFdForAssetResultImpl(new Status(response.statusCode), response.pfd));
                    }
                }, asset));
    }

    @Override
    public PendingResult<DataItemResult> putDataItem(GoogleApiClient client, final PutDataRequest request) {
        if (request == null) throw new IllegalArgumentException("request must not be null");
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, DataItemResult>) (wearClient, resultProvider) ->
                wearClient.getServiceInterface().putData(new BaseWearableCallbacks() {
                    @Override
                    public void onPutDataResponse(PutDataResponse response) {
                        resultProvider.onResultAvailable(new DataItemResultImpl(new Status(response.statusCode), response.dataItem));
                    }
                }, request));
    }

    @Override
    public PendingResult<Status> removeListener(GoogleApiClient client, final DataListener listener) {
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, Status>) (wearClient, resultProvider) -> {
            IWearableListener stub = WearableListenerPool.INSTANCE.removeStub(listener);
            if (stub == null) {
                resultProvider.onResultAvailable(new Status(WearableStatusCodes.UNKNOWN_LISTENER));
                return;
            }
            wearClient.getServiceInterface().removeListener(new BaseWearableCallbacks() {
                @Override
                public void onStatus(Status status) {
                    resultProvider.onResultAvailable(status);
                }
            }, new RemoveListenerRequest(stub));
        });
    }

    public static class DataItemResultImpl implements DataItemResult {
        private final Status status;
        private final DataItem dataItem;

        public DataItemResultImpl(Status status, DataItem dataItem) {
            this.status = status;
            this.dataItem = dataItem;
        }

        @Override
        public DataItem getDataItem() {
            return dataItem;
        }

        @Override
        public Status getStatus() {
            return status;
        }
    }

    public static class DeleteDataItemsResultImpl implements DeleteDataItemsResult {
        private final Status status;
        private final int numDeleted;

        public DeleteDataItemsResultImpl(Status status, int numDeleted) {
            this.status = status;
            this.numDeleted = numDeleted;
        }

        @Override
        public int getNumDeleted() {
            return numDeleted;
        }

        @Override
        public Status getStatus() {
            return status;
        }
    }

    public static class GetFdForAssetResultImpl implements GetFdForAssetResult {
        private final Status status;
        private volatile ParcelFileDescriptor pfd;
        private volatile InputStream inputStream;
        private volatile boolean closed;

        public GetFdForAssetResultImpl(Status status, ParcelFileDescriptor pfd) {
            this.status = status;
            this.pfd = pfd;
        }

        @Override
        public ParcelFileDescriptor getFd() {
            if (closed) throw new IllegalStateException("Cannot access the file descriptor after release().");
            return pfd;
        }

        @Override
        public InputStream getInputStream() {
            if (closed) throw new IllegalStateException("Cannot access the input stream after release().");
            if (pfd == null) return null;
            if (inputStream == null) {
                inputStream = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
            }
            return inputStream;
        }

        @Override
        public void release() {
            if (pfd == null) return;
            if (closed) throw new IllegalStateException("releasing an already released result.");
            try {
                if (inputStream != null) {
                    inputStream.close();
                } else {
                    pfd.close();
                }
                closed = true;
                pfd = null;
                inputStream = null;
            } catch (IOException ignored) {
            }
        }

        @Override
        public Status getStatus() {
            return status;
        }
    }
}
