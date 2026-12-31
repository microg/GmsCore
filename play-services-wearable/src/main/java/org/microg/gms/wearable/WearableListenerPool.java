/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.content.IntentFilter;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PatternMatcher;
import android.os.RemoteException;
import android.util.Log;

import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.wearable.CapabilityApi;
import com.google.android.gms.wearable.ChannelApi;
import com.google.android.gms.wearable.ChannelClient;
import com.google.android.gms.wearable.DataApi;
import com.google.android.gms.wearable.DataEventBuffer;
import com.google.android.gms.wearable.MessageApi;
import com.google.android.gms.wearable.MessageClient;
import com.google.android.gms.wearable.NodeApi;
import com.google.android.gms.wearable.internal.AmsEntityUpdateParcelable;
import com.google.android.gms.wearable.internal.AncsNotificationParcelable;
import com.google.android.gms.wearable.internal.CapabilityInfoParcelable;
import com.google.android.gms.wearable.internal.ChannelEventParcelable;
import com.google.android.gms.wearable.internal.IRpcResponseCallback;
import com.google.android.gms.wearable.internal.IWearableListener;
import com.google.android.gms.wearable.internal.MessageEventParcelable;
import com.google.android.gms.wearable.internal.NodeParcelable;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class WearableListenerPool {
    private static final String TAG = "GmsWearListenerPool";
    private final Map<Object, IWearableListener> stubs = new ConcurrentHashMap<Object, IWearableListener>();

    public static final WearableListenerPool INSTANCE = new WearableListenerPool();

    private WearableListenerPool() {
    }

    public static IntentFilter createFilter(String action) {
        IntentFilter filter = new IntentFilter(action);
        filter.addDataScheme("wear");
        return filter;
    }

    public static IntentFilter createFilter(String action, Uri uri, int filterType) {
        IntentFilter filter = new IntentFilter(action);
        if (uri.getScheme() != null) {
            filter.addDataScheme(uri.getScheme());
        } else {
            filter.addDataScheme("wear");
        }
        if (uri.getHost() != null) {
            filter.addDataAuthority(uri.getHost(), uri.getPort() >= 0 ? Integer.toString(uri.getPort()) : null);
        }
        if (uri.getPath() != null && !uri.getPath().isEmpty()) {
            filter.addDataPath(uri.getPath(), filterType == 1 ? PatternMatcher.PATTERN_PREFIX : PatternMatcher.PATTERN_LITERAL);
        }
        return filter;
    }

    public static IntentFilter createCapabilityFilter(String capability) {
        String path = capability.startsWith("/") ? capability : "/" + capability;
        IntentFilter filter = new IntentFilter(CapabilityApi.ACTION_CAPABILITY_CHANGED);
        filter.addDataScheme("wear");
        filter.addDataAuthority("*", null);
        filter.addDataPath(path, PatternMatcher.PATTERN_LITERAL);
        return filter;
    }

    private static Handler handlerFor(Looper looper) {
        return new Handler(looper != null ? looper : Looper.getMainLooper());
    }

    public IWearableListener getOrCreateDataStub(final DataApi.DataListener listener, Looper looper) {
        IWearableListener existing = stubs.get(listener);
        if (existing != null) return existing;
        final Handler handler = handlerFor(looper);
        IWearableListener stub = new BaseListenerStub() {
            @Override
            public void onDataChanged(final DataHolder data) {
                handler.post(() -> {
                    DataEventBuffer buffer = new DataEventBuffer(data);
                    try {
                        listener.onDataChanged(buffer);
                    } finally {
                        buffer.release();
                    }
                });
            }
        };
        stubs.put(listener, stub);
        return stub;
    }

    public IWearableListener getOrCreateMessageStub(final MessageApi.MessageListener listener, Looper looper) {
        IWearableListener existing = stubs.get(listener);
        if (existing != null) return existing;
        final Handler handler = handlerFor(looper);
        IWearableListener stub = new BaseListenerStub() {
            @Override
            public void onMessageReceived(final MessageEventParcelable messageEvent) {
                handler.post(() -> listener.onMessageReceived(messageEvent));
            }
        };
        stubs.put(listener, stub);
        return stub;
    }

    public IWearableListener getOrCreateRpcStub(final MessageClient.RpcService service, Looper looper) {
        IWearableListener existing = stubs.get(service);
        if (existing != null) return existing;
        final Handler handler = handlerFor(looper);
        IWearableListener stub = new BaseListenerStub() {
            @Override
            public void onRequestReceived(final MessageEventParcelable requestEvent, final IRpcResponseCallback responseCallback) {
                handler.post(() -> {
                    Task<byte[]> task;
                    try {
                        task = service.onRequest(requestEvent.getSourceNodeId(), requestEvent.getPath(), requestEvent.getData());
                    } catch (RuntimeException e) {
                        Log.w(TAG, "RpcService threw synchronously", e);
                        sendRpcReply(responseCallback, false, null);
                        return;
                    }
                    if (task == null) {
                        sendRpcReply(responseCallback, false, null);
                        return;
                    }
                    task.addOnCompleteListener(completed -> {
                        if (completed.isSuccessful()) {
                            sendRpcReply(responseCallback, true, completed.getResult());
                        } else {
                            sendRpcReply(responseCallback, false, null);
                        }
                    });
                });
            }
        };
        stubs.put(service, stub);
        return stub;
    }

    private static void sendRpcReply(IRpcResponseCallback callback, boolean success, byte[] payload) {
        if (callback == null) return;
        try {
            callback.onResponse(success, payload);
        } catch (RemoteException e) {
            Log.w(TAG, "Failed to deliver RPC response", e);
        }
    }

    public IWearableListener getOrCreateNodeStub(final NodeApi.NodeListener listener, Looper looper) {
        IWearableListener existing = stubs.get(listener);
        if (existing != null) return existing;
        final Handler handler = handlerFor(looper);
        IWearableListener stub = new BaseListenerStub() {
            @Override
            public void onPeerConnected(final NodeParcelable node) {
                handler.post(() -> listener.onPeerConnected(node));
            }

            @Override
            public void onPeerDisconnected(final NodeParcelable node) {
                handler.post(() -> listener.onPeerDisconnected(node));
            }
        };
        stubs.put(listener, stub);
        return stub;
    }

    public IWearableListener getOrCreateCapabilityStub(Object key, final CapabilityApi.CapabilityListener listener, Looper looper) {
        IWearableListener existing = stubs.get(key);
        if (existing != null) return existing;
        final Handler handler = handlerFor(looper);
        IWearableListener stub = new BaseListenerStub() {
            @Override
            public void onConnectedCapabilityChanged(final CapabilityInfoParcelable capabilityInfo) {
                handler.post(() -> listener.onCapabilityChanged(capabilityInfo));
            }
        };
        stubs.put(key, stub);
        return stub;
    }

    public IWearableListener getOrCreateChannelStub(Object key, final ChannelApi.ChannelListener listener, Looper looper) {
        IWearableListener existing = stubs.get(key);
        if (existing != null) return existing;
        final Handler handler = handlerFor(looper);
        IWearableListener stub = new BaseListenerStub() {
            @Override
            public void onChannelEvent(final ChannelEventParcelable event) {
                handler.post(() -> dispatchChannelEvent(event, listener));
            }
        };
        stubs.put(key, stub);
        return stub;
    }

    public IWearableListener getOrCreateChannelCallbackStub(Object key, final ChannelClient.ChannelCallback callback, Looper looper) {
        IWearableListener existing = stubs.get(key);
        if (existing != null) return existing;
        final Handler handler = handlerFor(looper);
        IWearableListener stub = new BaseListenerStub() {
            @Override
            public void onChannelEvent(final ChannelEventParcelable event) {
                handler.post(() -> {
                    ChannelImpl ch = new ChannelImpl(event.channel);
                    switch (event.eventType) {
                        case ChannelEventParcelable.CHANNEL_OPENED:
                            callback.onChannelOpened(ch);
                            break;
                        case ChannelEventParcelable.CHANNEL_CLOSED:
                            callback.onChannelClosed(ch, event.closeReason, event.appSpecificErrorCode);
                            break;
                        case ChannelEventParcelable.INPUT_CLOSED:
                            callback.onInputClosed(ch, event.closeReason, event.appSpecificErrorCode);
                            break;
                        case ChannelEventParcelable.OUTPUT_CLOSED:
                            callback.onOutputClosed(ch, event.closeReason, event.appSpecificErrorCode);
                            break;
                    }
                });
            }
        };
        stubs.put(key, stub);
        return stub;
    }

    private static void dispatchChannelEvent(ChannelEventParcelable event, ChannelApi.ChannelListener listener) {
        ChannelImpl ch = new ChannelImpl(event.channel);
        switch (event.eventType) {
            case ChannelEventParcelable.CHANNEL_OPENED:
                listener.onChannelOpened(ch);
                break;
            case ChannelEventParcelable.CHANNEL_CLOSED:
                listener.onChannelClosed(ch, event.closeReason, event.appSpecificErrorCode);
                break;
            case ChannelEventParcelable.INPUT_CLOSED:
                listener.onInputClosed(ch, event.closeReason, event.appSpecificErrorCode);
                break;
            case ChannelEventParcelable.OUTPUT_CLOSED:
                listener.onOutputClosed(ch, event.closeReason, event.appSpecificErrorCode);
                break;
        }
    }

    public IWearableListener removeStub(Object key) {
        return stubs.remove(key);
    }

    private abstract static class BaseListenerStub extends IWearableListener.Stub {
        @Override
        public void onDataChanged(DataHolder data) {
            if (data != null) data.close();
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
        public void onRequestReceived(MessageEventParcelable requestEvent, IRpcResponseCallback responseCallback) {
            sendRpcReply(responseCallback, false, null);
        }
    }
}
