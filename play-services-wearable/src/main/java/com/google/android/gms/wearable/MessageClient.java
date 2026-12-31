/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;

import com.google.android.gms.common.api.GoogleApi;
import com.google.android.gms.tasks.Task;

import org.microg.gms.common.PublicApi;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@PublicApi
public abstract class MessageClient extends GoogleApi<Wearable.WearableOptions> {
    public static final String ACTION_MESSAGE_RECEIVED = "com.google.android.gms.wearable.MESSAGE_RECEIVED";
    public static final String ACTION_REQUEST_RECEIVED = "com.google.android.gms.wearable.REQUEST_RECEIVED";
    public static final int FILTER_LITERAL = 0;
    public static final int FILTER_PREFIX = 1;

    public MessageClient(Context context, Settings settings) {
        super(context, Wearable.API, Wearable.WearableOptions.DEFAULT, settings);
    }

    public MessageClient(Activity activity, Settings settings) {
        super(activity, Wearable.API, Wearable.WearableOptions.DEFAULT, settings);
    }

    protected MessageClient(Context context, Wearable.WearableOptions options, Settings settings) {
        super(context, Wearable.API, options != null ? options : Wearable.WearableOptions.DEFAULT, settings);
    }

    protected MessageClient(Activity activity, Wearable.WearableOptions options, Settings settings) {
        super(activity, Wearable.API, options != null ? options : Wearable.WearableOptions.DEFAULT, settings);
    }

    public abstract Task<Void> addListener(OnMessageReceivedListener listener);

    public abstract Task<Void> addListener(OnMessageReceivedListener listener, Uri uri, @FilterType int filterType);

    public abstract Task<Void> addRpcService(RpcService rpcService, String pathPrefix);

    public abstract Task<Void> addRpcService(RpcService rpcService, String pathPrefix, String nodeId);

    public abstract Task<Boolean> removeListener(OnMessageReceivedListener listener);

    public abstract Task<Boolean> removeRpcService(RpcService rpcService);

    public abstract Task<Integer> sendMessage(String nodeId, String path, byte[] data);

    public abstract Task<Integer> sendMessage(String nodeId, String path, byte[] data, MessageOptions options);

    public abstract Task<byte[]> sendRequest(String nodeId, String path, byte[] request);

    @Retention(RetentionPolicy.SOURCE)
    public @interface FilterType {
    }

    public interface OnMessageReceivedListener extends MessageApi.MessageListener {
        @Override
        void onMessageReceived(MessageEvent messageEvent);
    }

    public interface RpcService {
        Task<byte[]> onRequest(String nodeId, String path, byte[] request);
    }
}
