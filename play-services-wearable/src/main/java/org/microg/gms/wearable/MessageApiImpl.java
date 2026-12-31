/*
 * Copyright (C) 2013-2017 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.content.IntentFilter;
import android.net.Uri;
import android.os.Looper;
import android.os.RemoteException;

import com.google.android.gms.common.api.GoogleApiClient;
import com.google.android.gms.common.api.PendingResult;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.wearable.MessageApi;
import com.google.android.gms.wearable.Wearable;
import com.google.android.gms.wearable.WearableStatusCodes;
import com.google.android.gms.wearable.internal.AddListenerRequest;
import com.google.android.gms.wearable.internal.IWearableListener;
import com.google.android.gms.wearable.internal.RemoveListenerRequest;
import com.google.android.gms.wearable.internal.SendMessageResponse;

import org.microg.gms.common.GmsConnector;

public class MessageApiImpl implements MessageApi {
    @Override
    public PendingResult<Status> addListener(GoogleApiClient client, MessageListener listener) {
        return addListenerWithFilters(client, listener, new IntentFilter[]{WearableListenerPool.createFilter(ACTION_MESSAGE_RECEIVED)});
    }

    @Override
    public PendingResult<Status> addListener(GoogleApiClient client, MessageListener listener, Uri uri, int filterType) {
        if (uri == null) throw new IllegalArgumentException("uri must not be null");
        return addListenerWithFilters(client, listener, new IntentFilter[]{WearableListenerPool.createFilter(ACTION_MESSAGE_RECEIVED, uri, filterType)});
    }

    private PendingResult<Status> addListenerWithFilters(GoogleApiClient client, final MessageListener listener, final IntentFilter[] filters) {
        final Looper looper = client != null ? client.getLooper() : Looper.getMainLooper();
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, Status>) (wearClient, resultProvider) -> {
            IWearableListener stub = WearableListenerPool.INSTANCE.getOrCreateMessageStub(listener, looper);
            wearClient.getServiceInterface().addListener(new BaseWearableCallbacks() {
                @Override
                public void onStatus(Status status) {
                    resultProvider.onResultAvailable(status);
                }
            }, new AddListenerRequest(stub, filters, null, null));
        });
    }

    @Override
    public PendingResult<Status> removeListener(GoogleApiClient client, final MessageListener listener) {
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

    @Override
    public PendingResult<SendMessageResult> sendMessage(GoogleApiClient client, final String nodeId, final String path, final byte[] data) {
        return GmsConnector.call(client, Wearable.API, new GmsConnector.Callback<WearableClientImpl, SendMessageResult>() {
            @Override
            public void onClientAvailable(WearableClientImpl client, final ResultProvider<SendMessageResult> resultProvider) throws RemoteException {
                client.getServiceInterface().sendMessage(new BaseWearableCallbacks() {
                    @Override
                    public void onSendMessageResponse(SendMessageResponse response) throws RemoteException {
                        resultProvider.onResultAvailable(new SendMessageResultImpl(response));
                    }
                }, nodeId, path, data);
            }
        });
    }

    public static class SendMessageResultImpl implements SendMessageResult {
        private final SendMessageResponse response;

        public SendMessageResultImpl(SendMessageResponse response) {
            this.response = response;
        }

        @Override
        public int getRequestId() {
            return response.requestId;
        }

        @Override
        public Status getStatus() {
            return new Status(response.statusCode);
        }
    }
}
