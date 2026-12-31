/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.content.IntentFilter;
import android.os.Looper;

import com.google.android.gms.common.api.GoogleApiClient;
import com.google.android.gms.common.api.PendingResult;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.wearable.Channel;
import com.google.android.gms.wearable.ChannelApi;
import com.google.android.gms.wearable.Wearable;
import com.google.android.gms.wearable.WearableStatusCodes;
import com.google.android.gms.wearable.internal.AddListenerRequest;
import com.google.android.gms.wearable.internal.IWearableListener;
import com.google.android.gms.wearable.internal.OpenChannelResponse;
import com.google.android.gms.wearable.internal.RemoveListenerRequest;

import org.microg.gms.common.GmsConnector;

public class ChannelApiImpl implements ChannelApi {
    @Override
    public PendingResult<Status> addListener(GoogleApiClient client, final ChannelListener listener) {
        if (listener == null) throw new IllegalArgumentException("listener must not be null");
        final Looper looper = client != null ? client.getLooper() : Looper.getMainLooper();
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, Status>) (wearClient, resultProvider) -> {
            IWearableListener stub = WearableListenerPool.INSTANCE.getOrCreateChannelStub(listener, listener, looper);
            IntentFilter[] filters = new IntentFilter[]{WearableListenerPool.createFilter(ACTION_CHANNEL_EVENT)};
            wearClient.getServiceInterface().addListener(new BaseWearableCallbacks() {
                @Override
                public void onStatus(Status status) {
                    resultProvider.onResultAvailable(status);
                }
            }, new AddListenerRequest(stub, filters, null, null));
        });
    }

    @Override
    public PendingResult<OpenChannelResult> openChannel(GoogleApiClient client, final String nodeId, final String path) {
        if (nodeId == null || path == null) throw new IllegalArgumentException("nodeId and path must not be null");
        return GmsConnector.call(client, Wearable.API, (GmsConnector.Callback<WearableClientImpl, OpenChannelResult>) (wearClient, resultProvider) ->
                wearClient.getServiceInterface().openChannel(new BaseWearableCallbacks() {
                    @Override
                    public void onOpenChannelResponse(OpenChannelResponse response) {
                        Channel channel = response.channel != null ? new ChannelImpl(response.channel) : null;
                        resultProvider.onResultAvailable(new OpenChannelResultImpl(new Status(response.statusCode), channel));
                    }
                }, nodeId, path));
    }

    @Override
    public PendingResult<Status> removeListener(GoogleApiClient client, final ChannelListener listener) {
        if (listener == null) throw new IllegalArgumentException("listener must not be null");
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

    public static class OpenChannelResultImpl implements OpenChannelResult {
        private final Status status;
        private final Channel channel;

        public OpenChannelResultImpl(Status status, Channel channel) {
            this.status = status;
            this.channel = channel;
        }

        @Override
        public Channel getChannel() {
            return channel;
        }

        @Override
        public Status getStatus() {
            return status;
        }
    }
}
