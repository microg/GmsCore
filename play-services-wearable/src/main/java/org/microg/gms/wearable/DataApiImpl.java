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

package org.microg.gms.wearable;

import android.content.IntentFilter;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;

import com.google.android.gms.common.api.GoogleApiClient;
import com.google.android.gms.common.api.PendingResult;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.DataApi;
import com.google.android.gms.wearable.DataEventBuffer;
import com.google.android.gms.wearable.DataItem;
import com.google.android.gms.wearable.DataItemAsset;
import com.google.android.gms.wearable.DataItemBuffer;
import com.google.android.gms.wearable.Wearable;
import com.google.android.gms.wearable.internal.AddListenerRequest;
import com.google.android.gms.wearable.internal.AmsEntityUpdateParcelable;
import com.google.android.gms.wearable.internal.AncsNotificationParcelable;
import com.google.android.gms.wearable.internal.CapabilityInfoParcelable;
import com.google.android.gms.wearable.internal.ChannelEventParcelable;
import com.google.android.gms.wearable.internal.ConsentResponse;
import com.google.android.gms.wearable.internal.DeleteDataItemsResponse;
import com.google.android.gms.wearable.internal.GetDataItemResponse;
import com.google.android.gms.wearable.internal.GetFdForAssetResponse;
import com.google.android.gms.wearable.internal.IRpcResponseCallback;
import com.google.android.gms.wearable.internal.IWearableListener;
import com.google.android.gms.wearable.internal.MessageEventParcelable;
import com.google.android.gms.wearable.internal.NodeParcelable;
import com.google.android.gms.wearable.internal.PutDataRequest;
import com.google.android.gms.wearable.internal.PutDataResponse;
import com.google.android.gms.wearable.internal.RemoveListenerRequest;

import org.microg.gms.common.GmsConnector;

import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class DataApiImpl implements DataApi {
    private final Map<DataListener, IWearableListener> listenerMap = new HashMap<>();

    @Override
    public PendingResult<Status> addListener(GoogleApiClient client, final DataListener listener) {
        final IWearableListener binder;
        synchronized (listenerMap) {
            IWearableListener existing = listenerMap.get(listener);
            if (existing == null) {
                existing = new DataListenerAdapter(listener);
                listenerMap.put(listener, existing);
            }
            binder = existing;
        }
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, Status>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<Status> resultProvider) throws RemoteException {
                client.getServiceInterface().addListener(new BaseWearableCallbacks() {
                    @Override
                    public void onStatus(Status status) {
                        resultProvider.onResultAvailable(status);
                    }
                }, new AddListenerRequest(binder, new IntentFilter[0], null));
            }
        });
    }

    @Override
    public PendingResult<DeleteDataItemsResult> deleteDataItems(GoogleApiClient client, final Uri uri) {
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, DeleteDataItemsResult>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<DeleteDataItemsResult> resultProvider) throws RemoteException {
                client.getServiceInterface().deleteDataItems(new BaseWearableCallbacks() {
                    @Override
                    public void onDeleteDataItemsResponse(final DeleteDataItemsResponse response) {
                        resultProvider.onResultAvailable(new DeleteDataItemsResult() {
                            @Override
                            public int getNumDeleted() {
                                return response.count;
                            }

                            @Override
                            public Status getStatus() {
                                return new Status(response.status);
                            }
                        });
                    }
                }, uri);
            }
        });
    }

    @Override
    public PendingResult<DataItemResult> getDataItem(GoogleApiClient client, final Uri uri) {
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, DataItemResult>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<DataItemResult> resultProvider) throws RemoteException {
                client.getServiceInterface().getDataItem(new BaseWearableCallbacks() {
                    @Override
                    public void onGetDataItemResponse(final GetDataItemResponse response) {
                        resultProvider.onResultAvailable(new DataItemResult() {
                            @Override
                            public DataItem getDataItem() {
                                return response.dataItem;
                            }

                            @Override
                            public Status getStatus() {
                                return new Status(response.statusCode);
                            }
                        });
                    }
                }, uri);
            }
        });
    }

    @Override
    public PendingResult<DataItemBuffer> getDataItems(GoogleApiClient client) {
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, DataItemBuffer>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<DataItemBuffer> resultProvider) throws RemoteException {
                client.getServiceInterface().getDataItems(new BaseWearableCallbacks() {
                    @Override
                    public void onDataItemChanged(DataHolder dataHolder) {
                        resultProvider.onResultAvailable(new DataItemBuffer(dataHolder));
                    }
                });
            }
        });
    }

    @Override
    public PendingResult<DataItemBuffer> getDataItems(GoogleApiClient client, final Uri uri) {
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, DataItemBuffer>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<DataItemBuffer> resultProvider) throws RemoteException {
                client.getServiceInterface().getDataItemsByUri(new BaseWearableCallbacks() {
                    @Override
                    public void onDataItemChanged(DataHolder dataHolder) {
                        resultProvider.onResultAvailable(new DataItemBuffer(dataHolder));
                    }
                }, uri);
            }
        });
    }

    @Override
    public PendingResult<GetFdForAssetResult> getFdForAsset(GoogleApiClient client, DataItemAsset asset) {
        return getFdForAsset(client, Asset.createFromRef(asset.getId()));
    }

    @Override
    public PendingResult<GetFdForAssetResult> getFdForAsset(GoogleApiClient client, final Asset asset) {
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, GetFdForAssetResult>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<GetFdForAssetResult> resultProvider) throws RemoteException {
                client.getServiceInterface().getFdForAsset(new BaseWearableCallbacks() {
                    @Override
                    public void onGetFdForAssetResponse(final GetFdForAssetResponse response) {
                        resultProvider.onResultAvailable(new GetFdForAssetResult() {
                            @Override
                            public ParcelFileDescriptor getFd() {
                                return response.pfd;
                            }

                            @Override
                            public InputStream getInputStream() {
                                return response.pfd != null ? new ParcelFileDescriptor.AutoCloseInputStream(response.pfd) : null;
                            }

                            @Override
                            public Status getStatus() {
                                return new Status(response.statusCode);
                            }
                        });
                    }
                }, asset);
            }
        });
    }

    @Override
    public PendingResult<DataItemResult> putDataItem(GoogleApiClient client, final PutDataRequest request) {
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, DataItemResult>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<DataItemResult> resultProvider) throws RemoteException {
                client.getServiceInterface().putData(new BaseWearableCallbacks() {
                    @Override
                    public void onPutDataResponse(final PutDataResponse response) {
                        resultProvider.onResultAvailable(new DataItemResult() {
                            @Override
                            public DataItem getDataItem() {
                                return response.dataItem;
                            }

                            @Override
                            public Status getStatus() {
                                return new Status(response.statusCode);
                            }
                        });
                    }
                }, request);
            }
        });
    }

    @Override
    public PendingResult<Status> removeListener(GoogleApiClient client, final DataListener listener) {
        final IWearableListener binder;
        synchronized (listenerMap) {
            binder = listenerMap.remove(listener);
        }
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, Status>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<Status> resultProvider) throws RemoteException {
                if (binder == null) {
                    resultProvider.onResultAvailable(Status.SUCCESS);
                    return;
                }
                client.getServiceInterface().removeListener(new BaseWearableCallbacks() {
                    @Override
                    public void onStatus(Status status) {
                        resultProvider.onResultAvailable(status);
                    }
                }, new RemoveListenerRequest(binder));
            }
        });
    }

    private static final class DataListenerAdapter extends IWearableListener.Stub {
        private final DataListener delegate;

        private DataListenerAdapter(DataListener delegate) {
            this.delegate = delegate;
        }

        @Override
        public void onDataChanged(DataHolder data) {
            DataEventBuffer buffer = new DataEventBuffer(data);
            try {
                delegate.onDataChanged(buffer);
            } finally {
                buffer.release();
            }
        }

        @Override
        public void onMessageReceived(MessageEventParcelable messageEvent) {
        }

        @Override
        public void onPeerConnected(NodeParcelable node) {
        }

        @Override
        public void onPeerDisconnected(NodeParcelable node) {
        }

        @Override
        public void onConnectedNodes(List<NodeParcelable> nodes) {
        }

        @Override
        public void onNotificationReceived(AncsNotificationParcelable notification) {
        }

        @Override
        public void onChannelEvent(ChannelEventParcelable channelEvent) {
        }

        @Override
        public void onConnectedCapabilityChanged(CapabilityInfoParcelable capabilityInfo) {
        }

        @Override
        public void onEntityUpdate(AmsEntityUpdateParcelable update) {
        }

        @Override
        public void onRequestReceived(MessageEventParcelable messageEvent, IRpcResponseCallback callback) {
        }

        @Override
        public void onConsentChanged(ConsentResponse consent) {
        }
    }
}
