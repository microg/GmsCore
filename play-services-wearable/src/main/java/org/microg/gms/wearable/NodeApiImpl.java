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
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.NodeApi;
import com.google.android.gms.wearable.Wearable;
import com.google.android.gms.wearable.internal.AddListenerRequest;
import com.google.android.gms.wearable.internal.GetConnectedNodesResponse;
import com.google.android.gms.wearable.internal.GetLocalNodeResponse;
import com.google.android.gms.wearable.internal.IWearableListener;
import com.google.android.gms.wearable.internal.NodeParcelable;
import com.google.android.gms.wearable.internal.RemoveListenerRequest;

import org.microg.gms.common.GmsConnector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public class NodeApiImpl implements NodeApi {
    /**
     * Maps a registered {@link NodeListener} to the {@link IWearableListener} bridge that was
     * handed to the service, so {@link #removeListener} can unregister the same bridge.
     */
    private static final Map<Object, IWearableListener> LISTENER_BRIDGES =
            Collections.synchronizedMap(new WeakHashMap<Object, IWearableListener>());

    @Override
    public PendingResult<Status> addListener(GoogleApiClient client, final NodeListener listener) {
        BaseWearableListener bridge = new BaseWearableListener() {
            @Override
            public void onPeerConnected(NodeParcelable node) {
                listener.onPeerConnected(node);
            }

            @Override
            public void onPeerDisconnected(NodeParcelable node) {
                listener.onPeerDisconnected(node);
            }
        };
        LISTENER_BRIDGES.put(listener, bridge);
        return addListenerImpl(client, bridge);
    }

    @Override
    public PendingResult<GetConnectedNodesResult> getConnectedNodes(GoogleApiClient client) {
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, GetConnectedNodesResult>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<GetConnectedNodesResult> resultProvider) throws RemoteException {
                client.getServiceInterface().getConnectedNodes(new BaseWearableCallbacks() {
                    @Override
                    public void onGetConnectedNodesResponse(GetConnectedNodesResponse response) throws RemoteException {
                        resultProvider.onResultAvailable(new GetConnectedNodesResultImpl(response));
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
                    public void onGetLocalNodeResponse(GetLocalNodeResponse response) throws RemoteException {
                        resultProvider.onResultAvailable(new GetLocalNodeResultImpl(response));
                    }
                });
            }
        });
    }

    @Override
    public PendingResult<Status> removeListener(GoogleApiClient client, NodeListener listener) {
        IWearableListener bridge = LISTENER_BRIDGES.remove(listener);
        return removeListenerImpl(client, bridge != null ? bridge : new BaseWearableListener() {
        });
    }

    private PendingResult<Status> addListenerImpl(GoogleApiClient client, final IWearableListener bridge) {
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, Status>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<Status> resultProvider) throws RemoteException {
                client.getServiceInterface().addListener(new BaseWearableCallbacks() {
                    @Override
                    public void onStatus(Status status) throws RemoteException {
                        resultProvider.onResultAvailable(status);
                    }
                }, new AddListenerRequest(bridge, new IntentFilter[0], null));
            }
        });
    }

    private PendingResult<Status> removeListenerImpl(GoogleApiClient client, final IWearableListener bridge) {
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, Status>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<Status> resultProvider) throws RemoteException {
                client.getServiceInterface().removeListener(new BaseWearableCallbacks() {
                    @Override
                    public void onStatus(Status status) throws RemoteException {
                        resultProvider.onResultAvailable(status);
                    }
                }, new RemoveListenerRequest(bridge));
            }
        });
    }

    public static class GetConnectedNodesResultImpl implements GetConnectedNodesResult {
        private final GetConnectedNodesResponse response;

        public GetConnectedNodesResultImpl(GetConnectedNodesResponse response) {
            this.response = response;
        }

        @Override
        public List<Node> getNodes() {
            List<Node> nodes = new ArrayList<Node>();
            if (response.nodes != null) {
                nodes.addAll(response.nodes);
            }
            return nodes;
        }

        @Override
        public Status getStatus() {
            return new Status(response.statusCode);
        }
    }

    public static class GetLocalNodeResultImpl implements GetLocalNodeResult {
        private final GetLocalNodeResponse response;

        public GetLocalNodeResultImpl(GetLocalNodeResponse response) {
            this.response = response;
        }

        @Override
        public Node getNode() {
            return response.node;
        }

        @Override
        public Status getStatus() {
            return new Status(response.statusCode);
        }
    }
}
