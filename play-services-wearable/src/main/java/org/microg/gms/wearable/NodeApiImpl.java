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
import android.os.RemoteException;

import com.google.android.gms.common.api.GoogleApiClient;
import com.google.android.gms.common.api.PendingResult;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.NodeApi;
import com.google.android.gms.wearable.Wearable;
import com.google.android.gms.wearable.internal.AddListenerRequest;
import com.google.android.gms.wearable.internal.AmsEntityUpdateParcelable;
import com.google.android.gms.wearable.internal.AncsNotificationParcelable;
import com.google.android.gms.wearable.internal.CapabilityInfoParcelable;
import com.google.android.gms.wearable.internal.ChannelEventParcelable;
import com.google.android.gms.wearable.internal.ConsentResponse;
import com.google.android.gms.wearable.internal.GetConnectedNodesResponse;
import com.google.android.gms.wearable.internal.GetLocalNodeResponse;
import com.google.android.gms.wearable.internal.IRpcResponseCallback;
import com.google.android.gms.wearable.internal.IWearableListener;
import com.google.android.gms.wearable.internal.MessageEventParcelable;
import com.google.android.gms.wearable.internal.NodeParcelable;
import com.google.android.gms.wearable.internal.RemoveListenerRequest;

import org.microg.gms.common.GmsConnector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class NodeApiImpl implements NodeApi {
    private final Map<NodeListener, IWearableListener> listenerMap = new HashMap<>();

    @Override
    public PendingResult<Status> addListener(GoogleApiClient client, final NodeListener listener) {
        final IWearableListener binder;
        synchronized (listenerMap) {
            IWearableListener existing = listenerMap.get(listener);
            if (existing == null) {
                existing = new NodeListenerAdapter(listener);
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
    public PendingResult<GetConnectedNodesResult> getConnectedNodes(GoogleApiClient client) {
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, GetConnectedNodesResult>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<GetConnectedNodesResult> resultProvider) throws RemoteException {
                client.getServiceInterface().getConnectedNodes(new BaseWearableCallbacks() {
                    @Override
                    public void onGetConnectedNodesResponse(final GetConnectedNodesResponse response) {
                        resultProvider.onResultAvailable(new GetConnectedNodesResult() {
                            @Override
                            public List<Node> getNodes() {
                                if (response.nodes == null) return Collections.emptyList();
                                return new ArrayList<Node>(response.nodes);
                            }

                            @Override
                            public Status getStatus() {
                                return new Status(response.statusCode);
                            }
                        });
                    }
                });
            }
        });
    }

    @Override
    public PendingResult<GetLocalNodeResult> getLocalNode(GoogleApiClient client) {
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, GetLocalNodeResult>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<GetLocalNodeResult> resultProvider) throws RemoteException {
                client.getServiceInterface().getLocalNode(new BaseWearableCallbacks() {
                    @Override
                    public void onGetLocalNodeResponse(final GetLocalNodeResponse response) {
                        resultProvider.onResultAvailable(new GetLocalNodeResult() {
                            @Override
                            public Node getNode() {
                                return response.node;
                            }

                            @Override
                            public Status getStatus() {
                                return new Status(response.statusCode);
                            }
                        });
                    }
                });
            }
        });
    }

    @Override
    public PendingResult<Status> removeListener(GoogleApiClient client, final NodeListener listener) {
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

    private static final class NodeListenerAdapter extends IWearableListener.Stub {
        private final NodeListener delegate;

        private NodeListenerAdapter(NodeListener delegate) {
            this.delegate = delegate;
        }

        @Override
        public void onDataChanged(DataHolder data) {
            if (data != null) data.close();
        }

        @Override
        public void onMessageReceived(MessageEventParcelable messageEvent) {
        }

        @Override
        public void onPeerConnected(NodeParcelable node) {
            delegate.onPeerConnected(node);
        }

        @Override
        public void onPeerDisconnected(NodeParcelable node) {
            delegate.onPeerDisconnected(node);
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
