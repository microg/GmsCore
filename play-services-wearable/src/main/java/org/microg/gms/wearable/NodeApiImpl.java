/*
 * Copyright (C) 2013-2017 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.content.IntentFilter;
import android.os.Looper;

import com.google.android.gms.common.api.GoogleApiClient;
import com.google.android.gms.common.api.PendingResult;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.NodeApi;
import com.google.android.gms.wearable.Wearable;
import com.google.android.gms.wearable.WearableStatusCodes;
import com.google.android.gms.wearable.internal.AddListenerRequest;
import com.google.android.gms.wearable.internal.GetConnectedNodesResponse;
import com.google.android.gms.wearable.internal.GetLocalNodeResponse;
import com.google.android.gms.wearable.internal.IWearableListener;
import com.google.android.gms.wearable.internal.RemoveListenerRequest;

import org.microg.gms.common.GmsConnector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class NodeApiImpl implements NodeApi {
    private static final String ACTION_NODE_CHANGED = "com.google.android.gms.wearable.NODE_CHANGED";

    @Override
    public PendingResult<Status> addListener(GoogleApiClient client, final NodeListener listener) {
        final Looper looper = client != null ? client.getLooper() : Looper.getMainLooper();
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, Status>) (wearClient, resultProvider) -> {
            IWearableListener stub = WearableListenerPool.INSTANCE.getOrCreateNodeStub(listener, looper);
            wearClient.getServiceInterface().addListener(new BaseWearableCallbacks() {
                @Override
                public void onStatus(Status status) {
                    resultProvider.onResultAvailable(status);
                }
            }, new AddListenerRequest(stub, new IntentFilter[]{new IntentFilter(ACTION_NODE_CHANGED)}, null, null));
        });
    }

    @Override
    public PendingResult<GetConnectedNodesResult> getConnectedNodes(GoogleApiClient client) {
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, GetConnectedNodesResult>) (wearClient, resultProvider) ->
                wearClient.getServiceInterface().getConnectedNodes(new BaseWearableCallbacks() {
                    @Override
                    public void onGetConnectedNodesResponse(GetConnectedNodesResponse response) {
                        List<Node> nodes = response.nodes != null ? new ArrayList<Node>(response.nodes) : Collections.<Node>emptyList();
                        resultProvider.onResultAvailable(new GetConnectedNodesResultImpl(new Status(response.statusCode), nodes));
                    }
                }));
    }

    @Override
    public PendingResult<GetLocalNodeResult> getLocalNode(GoogleApiClient client) {
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, GetLocalNodeResult>) (wearClient, resultProvider) ->
                wearClient.getServiceInterface().getLocalNode(new BaseWearableCallbacks() {
                    @Override
                    public void onGetLocalNodeResponse(GetLocalNodeResponse response) {
                        resultProvider.onResultAvailable(new GetLocalNodeResultImpl(new Status(response.statusCode), response.node));
                    }
                }));
    }

    @Override
    public PendingResult<Status> removeListener(GoogleApiClient client, final NodeListener listener) {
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

    public static class GetConnectedNodesResultImpl implements GetConnectedNodesResult {
        private final Status status;
        private final List<Node> nodes;

        public GetConnectedNodesResultImpl(Status status, List<Node> nodes) {
            this.status = status;
            this.nodes = nodes;
        }

        @Override
        public List<Node> getNodes() {
            return nodes;
        }

        @Override
        public Status getStatus() {
            return status;
        }
    }

    public static class GetLocalNodeResultImpl implements GetLocalNodeResult {
        private final Status status;
        private final Node node;

        public GetLocalNodeResultImpl(Status status, Node node) {
            this.status = status;
            this.node = node;
        }

        @Override
        public Node getNode() {
            return node;
        }

        @Override
        public Status getStatus() {
            return status;
        }
    }
}
