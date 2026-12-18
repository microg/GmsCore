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

import android.content.Context;
import android.text.TextUtils;
import android.util.Log;

import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.ConnectionConfiguration;
import com.google.android.gms.wearable.internal.MessageEventParcelable;

import org.microg.gms.profile.Build;
import org.microg.gms.settings.SettingsContract;
import org.microg.wearable.ServerMessageListener;
import org.microg.wearable.proto.AckAsset;
import org.microg.wearable.proto.Connect;
import org.microg.wearable.proto.ControlMessage;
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

public class MessageHandler extends ServerMessageListener {
    private static final String TAG = "GmsWearMsgHandler";
    private final WearableImpl wearable;
    private final String configName;
    private final String oldConfigNodeId;
    private volatile String peerNodeId;

    public MessageHandler(Context context, WearableImpl wearable, ConnectionConfiguration config) {
        this(wearable, config, Build.MODEL, config.nodeId, readAndroidIdSafe(context));
    }

    private static long readAndroidIdSafe(Context context) {
        try {
            return SettingsContract.getSettings(
                    context,
                    SettingsContract.CheckIn.INSTANCE.getContentUri(context),
                    new String[]{SettingsContract.CheckIn.ANDROID_ID},
                    cursor -> cursor.getLong(0)
            );
        } catch (Exception e) {
            Log.w(TAG, "Unable to read Android ID from CheckIn settings", e);
            return 0L;
        }
    }

    private MessageHandler(WearableImpl wearable, ConnectionConfiguration config, String name, String networkId, long androidId) {
        super(new Connect.Builder()
                .name(!TextUtils.isEmpty(name) ? name : "Android")
                .id(wearable.getLocalNodeId())
                .networkId(networkId)
                .peerAndroidId(androidId)
                .unknown4(3)
                .peerVersion(2)
                .peerMinimumVersion(1)
                .androidSdkVersion(android.os.Build.VERSION.SDK_INT)
                .build());
        this.wearable = wearable;
        this.configName = config != null ? config.name : null;
        this.oldConfigNodeId = config != null ? config.nodeId : null;
    }

    @Override
    public void onConnect(Connect connect) {
        super.onConnect(connect);
        if (connect == null || TextUtils.isEmpty(connect.id)) {
            Log.w(TAG, "Received invalid Connect message without node id");
            return;
        }
        peerNodeId = connect.id;
        wearable.onConnectReceived(getConnection(), configName, oldConfigNodeId, connect);
        try {
            getConnection().writeMessage(new RootMessage.Builder().syncStart(new SyncStart.Builder()
                    .receivedSeqId(-1L)
                    .version(2)
                    .syncTable(Arrays.asList(
                            new SyncTableEntry.Builder().key("cloud").value(1L).build(),
                            new SyncTableEntry.Builder().key(wearable.getLocalNodeId()).value(wearable.getCurrentSeqId(wearable.getLocalNodeId())).build(),
                            new SyncTableEntry.Builder().key(peerNodeId).value(wearable.getCurrentSeqId(peerNodeId)).build()
                    )).build()).build());
        } catch (IOException e) {
            Log.w(TAG, e);
        }
    }

    @Override
    public void onDisconnected() {
        Connect connect = getRemoteConnect();
        if (connect == null && !TextUtils.isEmpty(peerNodeId)) {
            connect = new Connect.Builder().id(peerNodeId).name("Wear device").build();
        }
        if (connect != null) {
            wearable.onDisconnectReceived(getConnection(), connect);
        }
        peerNodeId = null;
        super.onDisconnected();
    }

    @Override
    public void onSetAsset(SetAsset setAsset) {
        Log.d(TAG, "onSetAsset: digest=" + (setAsset != null ? setAsset.digest : null));
        if (setAsset == null) return;
        Asset asset;
        if (setAsset.data != null) {
            asset = Asset.createFromBytes(setAsset.data.toByteArray());
        } else {
            asset = Asset.createFromRef(setAsset.digest);
        }
        wearable.addAssetToDatabase(asset, setAsset.appkeys != null ? setAsset.appkeys.appKeys : null);
    }

    @Override
    public void onAckAsset(AckAsset ackAsset) {
        Log.d(TAG, "onAckAsset: " + (ackAsset != null ? ackAsset.digest : null));
    }

    @Override
    public void onFetchAsset(FetchAsset fetchAsset) {
        if (fetchAsset == null || TextUtils.isEmpty(fetchAsset.assetName)) return;
        Log.d(TAG, "onFetchAsset: " + fetchAsset.assetName);
        wearable.sendAssetToPeer(getConnection(), fetchAsset.packageName, fetchAsset.signatureDigest, fetchAsset.assetName);
    }

    @Override
    public void onSyncStart(SyncStart syncStart) {
        if (syncStart == null || TextUtils.isEmpty(peerNodeId)) return;
        Log.d(TAG, "onSyncStart: version=" + syncStart.version);
        boolean hasLocalNode = false;
        if (syncStart.syncTable != null) {
            for (SyncTableEntry entry : syncStart.syncTable) {
                if (entry.key == null) continue;
                long seq = entry.value != null ? entry.value : 0L;
                wearable.syncToPeer(peerNodeId, entry.key, seq);
                if (wearable.getLocalNodeId().equals(entry.key)) hasLocalNode = true;
            }
        }
        if (!hasLocalNode) {
            wearable.syncToPeer(peerNodeId, wearable.getLocalNodeId(), 0);
        }
    }

    @Override
    public void onSetDataItem(SetDataItem setDataItem) {
        if (setDataItem == null) return;
        Log.d(TAG, "onSetDataItem: " + setDataItem.uri);
        wearable.putDataItem(DataItemRecord.fromSetDataItem(setDataItem));
    }

    @Override
    public void onRpcServiceRequest(Request rpcServiceRequest) {
        if (rpcServiceRequest == null) return;
        if (TextUtils.isEmpty(rpcServiceRequest.targetNodeId) || rpcServiceRequest.targetNodeId.equals(wearable.getLocalNodeId())) {
            if (!wearable.getRpcManager().handleInboundRpcMessage(peerNodeId, rpcServiceRequest)) {
                dispatchMessageEvent(rpcServiceRequest);
            }
        }
        sendHeartbeatSafe();
    }

    @Override
    public void onRpcRequest(Request rpcRequest) {
        if (rpcRequest == null) return;
        Log.d(TAG, "onRpcRequest: path=" + rpcRequest.path + ", pkg=" + rpcRequest.packageName);
        if (TextUtils.isEmpty(rpcRequest.targetNodeId) || rpcRequest.targetNodeId.equals(wearable.getLocalNodeId())) {
            boolean isRpcExchange = (rpcRequest.requiresResponse != null && rpcRequest.requiresResponse)
                    || rpcRequest.senderRequestId != null;
            if (isRpcExchange) {
                wearable.getRpcManager().handleInboundRpcMessage(peerNodeId, rpcRequest);
            } else {
                dispatchMessageEvent(rpcRequest);
            }
        }
        sendHeartbeatSafe();
    }

    private void dispatchMessageEvent(Request rpcRequest) {
        MessageEventParcelable messageEvent = new MessageEventParcelable();
        messageEvent.data = rpcRequest.rawData != null ? rpcRequest.rawData.toByteArray() : new byte[0];
        messageEvent.path = rpcRequest.path;
        int reqId = rpcRequest.requestId != null ? rpcRequest.requestId : 0;
        int gen = rpcRequest.generation != null ? rpcRequest.generation : 0;
        messageEvent.requestId = reqId + 31 * (gen + 527);
        messageEvent.sourceNodeId = TextUtils.isEmpty(rpcRequest.sourceNodeId) ? peerNodeId : rpcRequest.sourceNodeId;

        if (!WearableMediaBridgeService.handleIncomingWearCommand(wearable.getContext(), rpcRequest.path, messageEvent.data)) {
            wearable.sendMessageReceived(rpcRequest.packageName, messageEvent);
        }
    }

    private void sendHeartbeatSafe() {
        try {
            if (getConnection() != null) {
                getConnection().writeMessage(new RootMessage.Builder().heartbeat(new Heartbeat()).build());
            }
        } catch (IOException e) {
            onDisconnected();
        }
    }

    @Override
    public void onHeartbeat(Heartbeat heartbeat) {
        Log.d(TAG, "onHeartbeat");
    }

    @Override
    public void onFilePiece(FilePiece filePiece) {
        if (filePiece == null || filePiece.piece == null) return;
        boolean isFinal = filePiece.finalPiece != null && filePiece.finalPiece;
        wearable.handleFilePiece(getConnection(), filePiece.fileName, filePiece.piece.toByteArray(), isFinal ? filePiece.digest : null);
    }

    @Override
    public void onChannelRequest(Request channelRequest) {
        if (channelRequest == null) return;
        wearable.getChannelManager().handleChannelRequest(peerNodeId, channelRequest);
    }

    @Override
    public void onControlMessage(ControlMessage controlMessage) {
        if (controlMessage == null || controlMessage.type == null) return;
        Log.d(TAG, "onControlMessage: type=" + controlMessage.type);
    }
}
