/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.util.Log;

import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.wearable.WearableStatusCodes;
import com.google.android.gms.wearable.internal.IRpcResponseCallback;
import com.google.android.gms.wearable.internal.IWearableCallbacks;
import com.google.android.gms.wearable.internal.MessageEventParcelable;
import com.google.android.gms.wearable.internal.RpcResponse;

import org.microg.gms.common.PackageUtils;
import org.microg.wearable.WearableConnection;
import org.microg.wearable.proto.Request;
import org.microg.wearable.proto.RootMessage;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import okio.ByteString;

public class RpcManager {
    private static final String TAG = "GmsWearRpc";
    public static final long RPC_TIMEOUT_MS = 30_000L;

    private final WearableImpl wearable;
    private final Handler timeoutHandler;
    private final AtomicInteger nextRpcRequestId = new AtomicInteger(1);
    private final Object lock = new Object();
    private final Map<Integer, PendingRpc> pendingRpcs = new HashMap<>();

    public RpcManager(WearableImpl wearable) {
        this.wearable = wearable;
        this.timeoutHandler = new Handler(Looper.getMainLooper());
    }

    public void sendRpcRequest(
            String packageName,
            String targetNodeId,
            String path,
            byte[] data,
            IWearableCallbacks callbacks
    ) {
        if (targetNodeId == null || targetNodeId.isEmpty() || path == null || path.isEmpty()) {
            deliverRpcResponse(callbacks, CommonStatusCodes.DEVELOPER_ERROR, -1, null);
            return;
        }
        WearableConnection connection = wearable.getActiveConnection(targetNodeId);
        if (connection == null) {
            deliverRpcResponse(callbacks, WearableStatusCodes.TARGET_NODE_NOT_CONNECTED, -1, null);
            return;
        }

        int requestId = nextRpcRequestId.getAndIncrement();
        if (requestId <= 0) {
            nextRpcRequestId.set(1);
            requestId = 1;
        }

        final int finalRequestId = requestId;
        Runnable timeoutRunnable = () -> {
            PendingRpc timedOut;
            synchronized (lock) {
                timedOut = pendingRpcs.remove(finalRequestId);
            }
            if (timedOut != null) {
                deliverRpcResponse(timedOut.callbacks, CommonStatusCodes.TIMEOUT, finalRequestId, null);
            }
        };

        PendingRpc entry = new PendingRpc(finalRequestId, targetNodeId, packageName, callbacks, timeoutRunnable);
        synchronized (lock) {
            pendingRpcs.put(finalRequestId, entry);
        }
        timeoutHandler.postDelayed(timeoutRunnable, RPC_TIMEOUT_MS);

        String sigDigest;
        try {
            sigDigest = PackageUtils.firstSignatureDigest(wearable.getContext(), packageName);
        } catch (Exception e) {
            sigDigest = "";
        }

        Request proto = new Request.Builder()
                .requestId(finalRequestId)
                .packageName(packageName)
                .signatureDigest(sigDigest)
                .targetNodeId(targetNodeId)
                .sourceNodeId(wearable.getLocalNodeId())
                .path(path)
                .rawData(data != null ? ByteString.of(data) : ByteString.EMPTY)
                .generation(1)
                .requiresResponse(true)
                .build();

        try {
            connection.writeMessage(new RootMessage.Builder().rpcServiceRequest(proto).build());
        } catch (IOException e) {
            Log.w(TAG, "Failed writing RPC request " + finalRequestId + " to " + targetNodeId, e);
            synchronized (lock) {
                pendingRpcs.remove(finalRequestId);
            }
            timeoutHandler.removeCallbacks(timeoutRunnable);
            deliverRpcResponse(callbacks, WearableStatusCodes.TARGET_NODE_NOT_CONNECTED, finalRequestId, null);
        }
    }

    /**
     * Handles an inbound Wear RPC service message. If {@code requiresResponse} is true, routes it
     * to the local package's listener with a response callback; otherwise correlates it as a response
     * to a pending outbound RPC request.
     */
    public boolean handleInboundRpcMessage(String peerNodeId, Request request) {
        if (request == null) return false;
        boolean expectsResponse = request.requiresResponse != null && request.requiresResponse;
        if (!expectsResponse && request.senderRequestId != null) {
            return completePendingRpc(request.senderRequestId, request.rawData != null ? request.rawData.toByteArray() : new byte[0]);
        }
        if (expectsResponse) {
            final int remoteRequestId = request.requestId != null ? request.requestId : 0;
            final String replyTarget = (request.sourceNodeId != null && !request.sourceNodeId.isEmpty())
                    ? request.sourceNodeId : peerNodeId;
            final String pkg = request.packageName;
            final String sig = request.signatureDigest;
            final String path = request.path;

            MessageEventParcelable event = new MessageEventParcelable();
            event.requestId = remoteRequestId;
            event.path = path;
            event.data = request.rawData != null ? request.rawData.toByteArray() : new byte[0];
            event.sourceNodeId = replyTarget;

            final AtomicBoolean responded = new AtomicBoolean(false);
            IRpcResponseCallback responseCallback = new IRpcResponseCallback.Stub() {
                @Override
                public void onResponse(boolean success, byte[] responseData) {
                    if (!responded.compareAndSet(false, true)) return;
                    sendRpcReply(replyTarget, pkg, sig, path, remoteRequestId, success, responseData);
                }
            };

            wearable.sendRequestReceived(pkg, event, responseCallback);
            return true;
        }
        return false;
    }

    public boolean completePendingRpc(int senderRequestId, byte[] responseData) {
        PendingRpc entry;
        synchronized (lock) {
            entry = pendingRpcs.remove(senderRequestId);
        }
        if (entry == null) return false;
        timeoutHandler.removeCallbacks(entry.timeoutRunnable);
        deliverRpcResponse(entry.callbacks, CommonStatusCodes.SUCCESS, entry.requestId, responseData);
        return true;
    }

    public void onPeerDisconnected(String peerNodeId) {
        if (peerNodeId == null) return;
        List<PendingRpc> failed = new ArrayList<>();
        synchronized (lock) {
            List<Integer> ids = new ArrayList<>();
            for (PendingRpc entry : pendingRpcs.values()) {
                if (peerNodeId.equals(entry.targetNodeId)) {
                    ids.add(entry.requestId);
                    failed.add(entry);
                }
            }
            for (Integer id : ids) {
                pendingRpcs.remove(id);
            }
        }
        for (PendingRpc entry : failed) {
            timeoutHandler.removeCallbacks(entry.timeoutRunnable);
            deliverRpcResponse(entry.callbacks, WearableStatusCodes.TARGET_NODE_NOT_CONNECTED, entry.requestId, null);
        }
    }

    public void shutdown() {
        List<PendingRpc> all;
        synchronized (lock) {
            all = new ArrayList<>(pendingRpcs.values());
            pendingRpcs.clear();
        }
        for (PendingRpc entry : all) {
            timeoutHandler.removeCallbacks(entry.timeoutRunnable);
            deliverRpcResponse(entry.callbacks, CommonStatusCodes.CANCELED, entry.requestId, null);
        }
    }

    public int getPendingCount() {
        synchronized (lock) {
            return pendingRpcs.size();
        }
    }

    private void sendRpcReply(
            String targetNodeId,
            String packageName,
            String signatureDigest,
            String path,
            int originalRequestId,
            boolean success,
            byte[] responseData
    ) {
        WearableConnection connection = wearable.getActiveConnection(targetNodeId);
        if (connection == null) return;
        Request reply = new Request.Builder()
                .requestId(nextRpcRequestId.getAndIncrement())
                .senderRequestId(originalRequestId)
                .packageName(packageName)
                .signatureDigest(signatureDigest)
                .targetNodeId(targetNodeId)
                .sourceNodeId(wearable.getLocalNodeId())
                .path(path)
                .rawData(success && responseData != null ? ByteString.of(responseData) : ByteString.EMPTY)
                .generation(1)
                .requiresResponse(false)
                .build();
        try {
            connection.writeMessage(new RootMessage.Builder().rpcServiceRequest(reply).build());
        } catch (IOException e) {
            Log.w(TAG, "Failed sending RPC reply for request " + originalRequestId, e);
        }
    }

    private void deliverRpcResponse(IWearableCallbacks callbacks, int statusCode, int requestId, byte[] data) {
        if (callbacks == null) return;
        try {
            callbacks.onRpcResponse(new RpcResponse(statusCode, requestId, data));
        } catch (RemoteException ignored) {
        }
    }

    private static final class PendingRpc {
        final int requestId;
        final String targetNodeId;
        final String packageName;
        final IWearableCallbacks callbacks;
        final Runnable timeoutRunnable;

        PendingRpc(int requestId, String targetNodeId, String packageName,
                   IWearableCallbacks callbacks, Runnable timeoutRunnable) {
            this.requestId = requestId;
            this.targetNodeId = targetNodeId;
            this.packageName = packageName;
            this.callbacks = callbacks;
            this.timeoutRunnable = timeoutRunnable;
        }
    }
}
