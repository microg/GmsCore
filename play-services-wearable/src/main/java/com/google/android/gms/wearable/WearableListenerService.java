/*
 * Copyright (C) 2013-2017 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.util.Log;

import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.wearable.internal.AmsEntityUpdateParcelable;
import com.google.android.gms.wearable.internal.AncsNotificationParcelable;
import com.google.android.gms.wearable.internal.CapabilityInfoParcelable;
import com.google.android.gms.wearable.internal.ChannelEventParcelable;
import com.google.android.gms.wearable.internal.IRpcResponseCallback;
import com.google.android.gms.wearable.internal.IWearableListener;
import com.google.android.gms.wearable.internal.MessageEventParcelable;
import com.google.android.gms.wearable.internal.NodeParcelable;

import org.microg.gms.common.PublicApi;
import org.microg.gms.wearable.ChannelImpl;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.microg.gms.common.Constants.GMS_PACKAGE_NAME;

@PublicApi
public abstract class WearableListenerService extends Service implements
        CapabilityApi.CapabilityListener,
        ChannelApi.ChannelListener,
        DataApi.DataListener,
        MessageApi.MessageListener,
        NodeApi.NodeListener,
        NodeClient.OnNodeMigratedListener,
        MessageClient.RpcService {
    public static final String BIND_LISTENER_INTENT_ACTION = "com.google.android.gms.wearable.BIND_LISTENER";
    private static final String TAG = "GmsWearListenerSvc";

    private HandlerThread handlerThread;
    private IWearableListener listener;
    private ServiceHandler serviceHandler;
    private final Object lock = new Object();
    private boolean disconnected = false;

    @Override
    public final IBinder onBind(Intent intent) {
        if (intent != null && BIND_LISTENER_INTENT_ACTION.equals(intent.getAction())) {
            return listener.asBinder();
        }
        return null;
    }

    public Looper getLooper() {
        return handlerThread != null ? handlerThread.getLooper() : Looper.getMainLooper();
    }

    @Override
    public void onCapabilityChanged(CapabilityInfo capabilityInfo) {
    }

    public void onConnectedNodes(List<Node> connectedNodes) {
    }

    @Override
    public void onChannelClosed(Channel channel, int closeReason, int appSpecificErrorCode) {
    }

    public void onChannelClosed(ChannelClient.Channel channel, int closeReason, int appSpecificErrorCode) {
    }

    @Override
    public void onChannelOpened(Channel channel) {
    }

    public void onChannelOpened(ChannelClient.Channel channel) {
    }

    @Override
    public void onCreate() {
        super.onCreate();
        handlerThread = new HandlerThread("WearableListenerService");
        handlerThread.start();
        serviceHandler = new ServiceHandler(handlerThread.getLooper());
        listener = new Listener();
    }

    @Override
    public void onDataChanged(DataEventBuffer dataEvents) {
    }

    @Override
    public void onDestroy() {
        synchronized (lock) {
            disconnected = true;
            if (serviceHandler == null) {
                throw new IllegalStateException("serviceHandler not set, did you override onCreate() but forget to call super.onCreate()?");
            }
            serviceHandler.getLooper().quit();
        }
        super.onDestroy();
    }

    @PublicApi(exclude = true)
    public void onEntityUpdate(AmsEntityUpdate entityUpdate) {
    }

    @Override
    public void onInputClosed(Channel channel, @ChannelApi.CloseReason int closeReason, int appSpecificErrorCode) {
    }

    public void onInputClosed(ChannelClient.Channel channel, int closeReason, int appSpecificErrorCode) {
    }

    @Override
    public void onMessageReceived(MessageEvent messageEvent) {
    }

    @Override
    public void onNodeMigrated(String nodeId, DataItemBuffer archive) {
        if (archive != null) archive.release();
    }

    @PublicApi(exclude = true)
    public void onNotificationReceived(AncsNotification notification) {
    }

    @Override
    public void onOutputClosed(Channel channel, @ChannelApi.CloseReason int closeReason, int appSpecificErrorCode) {
    }

    public void onOutputClosed(ChannelClient.Channel channel, int closeReason, int appSpecificErrorCode) {
    }

    @Override
    public void onPeerConnected(Node peer) {
    }

    @Override
    public void onPeerDisconnected(Node peer) {
    }

    @Override
    public Task<byte[]> onRequest(String nodeId, String path, byte[] request) {
        return null;
    }

    private class Listener extends IWearableListener.Stub {
        private volatile int knownGoodUid = -1;

        private boolean post(Runnable runnable) {
            int callingUid = Binder.getCallingUid();
            if (callingUid != knownGoodUid) {
                if (callingUid == android.os.Process.myUid()) {
                    knownGoodUid = callingUid;
                } else {
                    String[] packagesForUid = getPackageManager().getPackagesForUid(callingUid);
                    if (packagesForUid != null && Arrays.asList(packagesForUid).contains(GMS_PACKAGE_NAME)) {
                        knownGoodUid = callingUid;
                    } else {
                        Log.e(TAG, "Caller is not Google Play services: uid=" + callingUid);
                        return false;
                    }
                }
            }
            synchronized (lock) {
                if (disconnected) {
                    return false;
                }
                serviceHandler.post(runnable);
                return true;
            }
        }

        @Override
        public void onDataChanged(final DataHolder data) {
            boolean posted = post(() -> {
                DataEventBuffer buffer = new DataEventBuffer(data);
                try {
                    WearableListenerService.this.onDataChanged(buffer);
                } finally {
                    buffer.release();
                }
            });
            if (!posted && data != null) {
                data.close();
            }
        }

        @Override
        public void onMessageReceived(final MessageEventParcelable messageEvent) {
            post(() -> WearableListenerService.this.onMessageReceived(messageEvent));
        }

        @Override
        public void onPeerConnected(final NodeParcelable node) {
            post(() -> WearableListenerService.this.onPeerConnected(node));
        }

        @Override
        public void onPeerDisconnected(final NodeParcelable node) {
            post(() -> WearableListenerService.this.onPeerDisconnected(node));
        }

        @Override
        public void onConnectedNodes(final List<NodeParcelable> nodes) {
            post(() -> WearableListenerService.this.onConnectedNodes(nodes != null ? new ArrayList<Node>(nodes) : new ArrayList<Node>()));
        }

        @Override
        public void onConnectedCapabilityChanged(final CapabilityInfoParcelable capabilityInfo) {
            post(() -> WearableListenerService.this.onCapabilityChanged(capabilityInfo));
        }

        @Override
        public void onNotificationReceived(final AncsNotificationParcelable notification) {
            post(() -> WearableListenerService.this.onNotificationReceived(notification));
        }

        @Override
        public void onEntityUpdate(final AmsEntityUpdateParcelable update) {
            post(() -> WearableListenerService.this.onEntityUpdate(update));
        }

        @Override
        public void onChannelEvent(final ChannelEventParcelable channelEvent) {
            post(() -> {
                ChannelImpl ch = new ChannelImpl(channelEvent.channel);
                switch (channelEvent.eventType) {
                    case ChannelEventParcelable.CHANNEL_OPENED:
                        WearableListenerService.this.onChannelOpened((Channel) ch);
                        WearableListenerService.this.onChannelOpened((ChannelClient.Channel) ch);
                        break;
                    case ChannelEventParcelable.CHANNEL_CLOSED:
                        WearableListenerService.this.onChannelClosed((Channel) ch, channelEvent.closeReason, channelEvent.appSpecificErrorCode);
                        WearableListenerService.this.onChannelClosed((ChannelClient.Channel) ch, channelEvent.closeReason, channelEvent.appSpecificErrorCode);
                        break;
                    case ChannelEventParcelable.INPUT_CLOSED:
                        WearableListenerService.this.onInputClosed((Channel) ch, channelEvent.closeReason, channelEvent.appSpecificErrorCode);
                        WearableListenerService.this.onInputClosed((ChannelClient.Channel) ch, channelEvent.closeReason, channelEvent.appSpecificErrorCode);
                        break;
                    case ChannelEventParcelable.OUTPUT_CLOSED:
                        WearableListenerService.this.onOutputClosed((Channel) ch, channelEvent.closeReason, channelEvent.appSpecificErrorCode);
                        WearableListenerService.this.onOutputClosed((ChannelClient.Channel) ch, channelEvent.closeReason, channelEvent.appSpecificErrorCode);
                        break;
                    default:
                        Log.w(TAG, "Unknown ChannelEvent.eventType: " + channelEvent.eventType);
                }
            });
        }

        @Override
        public void onRequestReceived(final MessageEventParcelable requestEvent, final IRpcResponseCallback responseCallback) {
            boolean posted = post(() -> {
                Task<byte[]> task;
                try {
                    task = WearableListenerService.this.onRequest(requestEvent.getSourceNodeId(), requestEvent.getPath(), requestEvent.getData());
                } catch (RuntimeException e) {
                    Log.w(TAG, "onRequest threw exception", e);
                    replyRpc(responseCallback, false, null);
                    return;
                }
                if (task == null) {
                    replyRpc(responseCallback, false, null);
                    return;
                }
                task.addOnCompleteListener(completed -> {
                    if (completed.isSuccessful()) {
                        replyRpc(responseCallback, true, completed.getResult());
                    } else {
                        replyRpc(responseCallback, false, null);
                    }
                });
            });
            if (!posted) {
                replyRpc(responseCallback, false, null);
            }
        }

        private void replyRpc(IRpcResponseCallback callback, boolean success, byte[] data) {
            if (callback == null) return;
            try {
                callback.onResponse(success, data);
            } catch (RemoteException e) {
                Log.w(TAG, "Failed to send RPC response", e);
            }
        }
    }

    private static class ServiceHandler extends Handler {
        public ServiceHandler(Looper looper) {
            super(looper);
        }
    }
}
