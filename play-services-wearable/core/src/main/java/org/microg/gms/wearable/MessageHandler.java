/*
 * Copyright (C) 2013-2017 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.RemoteException;
import android.text.TextUtils;
import android.util.Log;

import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.ConnectionConfiguration;
import com.google.android.gms.wearable.internal.IRpcResponseCallback;
import com.google.android.gms.wearable.internal.MessageEventParcelable;

import org.microg.gms.profile.Build;
import org.microg.gms.settings.SettingsContract;
import org.microg.wearable.ServerMessageListener;
import org.microg.wearable.WearableConnection;
import org.microg.wearable.proto.AckAsset;
import org.microg.wearable.proto.AppKey;
import org.microg.wearable.proto.Connect;
import org.microg.wearable.proto.FetchAsset;
import org.microg.wearable.proto.FilePiece;
import org.microg.wearable.proto.Heartbeat;
import org.microg.wearable.proto.Request;
import org.microg.wearable.proto.RootMessage;
import org.microg.wearable.proto.SetAsset;
import org.microg.wearable.proto.SetDataItem;
import org.microg.wearable.proto.SyncStart;
import org.microg.wearable.proto.SyncTableEntry;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import okio.ByteString;

public class MessageHandler extends ServerMessageListener {
    private static final String TAG = "GmsWearMsgHandler";
    private final WearableImpl wearable;
    private final String oldConfigNodeId;
    private volatile String peerNodeId;

    public MessageHandler(Context context, WearableImpl wearable, ConnectionConfiguration config) {
        this(
                wearable,
                config,
                !TextUtils.isEmpty(Build.MODEL) ? Build.MODEL : android.os.Build.MODEL,
                config != null ? config.nodeId : null,
                resolveAndroidId(context),
                !isWatchDevice(context)
        );
    }

    public MessageHandler(WearableImpl wearable, ConnectionConfiguration config, String name, String networkId, long androidId, boolean isPhone) {
        super(new Connect.Builder()
                .name(!TextUtils.isEmpty(name) ? name : "Android")
                .id(wearable.getLocalNodeId())
                .networkId(networkId != null ? networkId : wearable.getLocalNodeId())
                .peerAndroidId(androidId)
                .unknown4(3)
                .peerVersion(2)
                .peerMinimumVersion(1)
                .apiLevel(android.os.Build.VERSION.SDK_INT)
                .isPhone(isPhone)
                .build());
        this.wearable = wearable;
        this.oldConfigNodeId = config != null ? config.nodeId : null;
    }

    private static long resolveAndroidId(Context context) {
        if (context == null) return 0L;
        try {
            return SettingsContract.getSettings(
                    context,
                    SettingsContract.CheckIn.INSTANCE.getContentUri(context),
                    new String[]{SettingsContract.CheckIn.ANDROID_ID},
                    cursor -> cursor.getLong(0)
            );
        } catch (Exception e) {
            return 0L;
        }
    }

    private static boolean isWatchDevice(Context context) {
        return context != null
                && android.os.Build.VERSION.SDK_INT >= 20
                && context.getPackageManager() != null
                && context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_WATCH);
    }

    @Override
    public void onConnect(Connect connect) {
        super.onConnect(connect);
        peerNodeId = connect.id;
        wearable.onConnectReceived(getConnection(), oldConfigNodeId, connect);
        try {
            WearableConnection conn = getConnection();
            if (conn != null) {
                conn.writeMessage(new RootMessage.Builder().syncStart(new SyncStart.Builder()
                        .receivedSeqId(-1L)
                        .version(2)
                        .syncTable(Arrays.asList(
                                new SyncTableEntry.Builder().key("cloud").value(1L).build(),
                                new SyncTableEntry.Builder().key(wearable.getLocalNodeId()).value(wearable.getCurrentSeqId(wearable.getLocalNodeId())).build(),
                                new SyncTableEntry.Builder().key(peerNodeId).value(wearable.getCurrentSeqId(peerNodeId)).build()
                        )).build()).build());
            }
        } catch (IOException e) {
            Log.w(TAG, "Failed sending initial SyncStart", e);
        }
    }

    @Override
    public void onDisconnected() {
        Connect connect = getRemoteConnect();
        if (connect == null) {
            connect = new Connect.Builder()
                    .id(peerNodeId != null ? peerNodeId : oldConfigNodeId)
                    .name("Wear device")
                    .build();
        }
        wearable.onDisconnectReceived(getConnection(), connect);
    }

    @Override
    public void onSetAsset(SetAsset setAsset) {
        if (setAsset == null) return;
        Asset asset;
        if (setAsset.data != null) {
            asset = Asset.createFromBytes(setAsset.data.toByteArray());
        } else if (!TextUtils.isEmpty(setAsset.digest)) {
            asset = Asset.createFromRef(setAsset.digest);
        } else {
            return;
        }
        List<AppKey> appKeys = (setAsset.appkeys != null && setAsset.appkeys.appKeys != null)
                ? setAsset.appkeys.appKeys
                : Collections.<AppKey>emptyList();
        wearable.addAssetToDatabase(asset, appKeys);
    }

    @Override
    public void onAckAsset(AckAsset ackAsset) {
        if (ackAsset != null) {
            Log.d(TAG, "onAckAsset: " + ackAsset.digest);
        }
    }

    @Override
    public void onFetchAsset(FetchAsset fetchAsset) {
        if (fetchAsset == null || TextUtils.isEmpty(fetchAsset.assetName)) return;
        wearable.handleFetchAsset(getConnection(), fetchAsset);
    }

    @Override
    public void onSyncStart(SyncStart syncStart) {
        if (syncStart == null) return;
        if (syncStart.version != null && syncStart.version < 2) {
            Log.d(TAG, "Peer requested legacy sync version " + syncStart.version);
        }
        boolean hasLocalNode = false;
        if (syncStart.syncTable != null) {
            for (SyncTableEntry entry : syncStart.syncTable) {
                if (entry == null || entry.key == null) continue;
                long seq = entry.value != null ? entry.value : 0L;
                wearable.syncToPeer(peerNodeId, entry.key, seq);
                if (wearable.getLocalNodeId().equals(entry.key)) {
                    hasLocalNode = true;
                }
            }
        }
        if (!hasLocalNode) {
            wearable.syncToPeer(peerNodeId, wearable.getLocalNodeId(), 0L);
        }
    }

    @Override
    public void onSetDataItem(SetDataItem setDataItem) {
        if (setDataItem == null) return;
        wearable.putDataItem(DataItemRecord.fromSetDataItem(setDataItem));
    }

    @Override
    public void onRpcRequest(final Request rpcRequest) {
        if (rpcRequest == null) return;
        if (TextUtils.isEmpty(rpcRequest.targetNodeId) || rpcRequest.targetNodeId.equals(wearable.getLocalNodeId())) {
            final String sourceNode = TextUtils.isEmpty(rpcRequest.sourceNodeId) ? peerNodeId : rpcRequest.sourceNodeId;
            final byte[] payload = rpcRequest.rawData != null ? rpcRequest.rawData.toByteArray() : new byte[0];
            final String path = rpcRequest.path != null ? rpcRequest.path : "";
            final int reqId = rpcRequest.requestId != null ? rpcRequest.requestId : 0;
            final int generation = rpcRequest.generation != null ? rpcRequest.generation : 0;
            final int correlationId = (rpcRequest.senderRequestId != null && rpcRequest.senderRequestId != 0)
                    ? rpcRequest.senderRequestId
                    : (reqId + 31 * (generation + 527));

            if (wearable.handleInternalBridgeRpc(rpcRequest.packageName, path, payload)) {
                if (Boolean.TRUE.equals(rpcRequest.expectsResponse)) {
                    sendRpcResponseFrame(rpcRequest, sourceNode, reqId, generation, correlationId, new byte[]{1});
                }
            } else {
                MessageEventParcelable messageEvent = new MessageEventParcelable();
                messageEvent.data = payload;
                messageEvent.path = path;
                messageEvent.requestId = correlationId;
                messageEvent.sourceNodeId = sourceNode;

                if (Boolean.TRUE.equals(rpcRequest.expectsResponse)) {
                    IRpcResponseCallback callback = new IRpcResponseCallback.Stub() {
                        @Override
                        public void onResponse(boolean success, byte[] responseBytes) throws RemoteException {
                            sendRpcResponseFrame(
                                    rpcRequest,
                                    sourceNode,
                                    reqId,
                                    generation,
                                    correlationId,
                                    success ? (responseBytes != null ? responseBytes : new byte[0]) : null
                            );
                        }
                    };
                    wearable.sendRequestReceived(rpcRequest.packageName, messageEvent, callback);
                } else {
                    wearable.sendMessageReceived(rpcRequest.packageName, messageEvent);
                }
            }
        } else if (!rpcRequest.targetNodeId.equals(peerNodeId)) {
            wearable.forwardRpcRequest(rpcRequest);
        }

        try {
            WearableConnection conn = getConnection();
            if (conn != null) {
                conn.writeMessage(new RootMessage.Builder().heartbeat(new Heartbeat()).build());
            }
        } catch (IOException e) {
            onDisconnected();
        }
    }

    private void sendRpcResponseFrame(
            Request originalRequest,
            String targetNode,
            int requestId,
            int generation,
            int correlationId,
            byte[] responseBytes) {
        WearableConnection conn = getConnection();
        if (conn == null) return;
        Request.Builder resp = new Request.Builder()
                .requestId(requestId)
                .generation(generation)
                .senderRequestId(correlationId)
                .packageName(originalRequest.packageName)
                .signatureDigest(originalRequest.signatureDigest)
                .targetNodeId(targetNode)
                .sourceNodeId(wearable.getLocalNodeId())
                .path(originalRequest.path != null ? originalRequest.path : "")
                .unknown5(responseBytes != null ? 0 : -1);
        if (responseBytes != null) {
            resp.rawData(ByteString.of(responseBytes));
        }
        try {
            conn.writeMessage(new RootMessage.Builder().rpcResponse(resp.build()).build());
        } catch (IOException e) {
            Log.w(TAG, "Failed writing rpcResponse frame", e);
        }
    }

    @Override
    public void onRpcResponse(Request rpcResponse) {
        if (rpcResponse == null) return;
        wearable.handleRpcResponse(rpcResponse);
    }

    @Override
    public void onHeartbeat(Heartbeat heartbeat) {
        Log.d(TAG, "onHeartbeat");
    }

    @Override
    public void onFilePiece(FilePiece filePiece) {
        if (filePiece == null || TextUtils.isEmpty(filePiece.fileName)) return;
        byte[] bytes = filePiece.piece != null ? filePiece.piece.toByteArray() : new byte[0];
        boolean isFinal = Boolean.TRUE.equals(filePiece.finalPiece);
        wearable.handleFilePiece(getConnection(), filePiece.fileName, bytes, isFinal ? filePiece.digest : null);
    }

    @Override
    public void onChannelRequest(Request channelRequest) {
        if (channelRequest == null) return;
        try {
            wearable.getChannelManager().onChannelRequest(getConnection(), peerNodeId, channelRequest);
        } catch (IOException e) {
            Log.w(TAG, "Failed handling channelRequest", e);
        }
    }
}
