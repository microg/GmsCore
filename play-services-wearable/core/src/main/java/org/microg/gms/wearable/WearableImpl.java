/*
 * Copyright (C) 2013-2019 microG Project Team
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

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.text.TextUtils;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.Nullable;

import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.CapabilityApi;
import com.google.android.gms.wearable.ConnectionConfiguration;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.internal.CapabilityInfoParcelable;
import com.google.android.gms.wearable.internal.ChannelEventParcelable;
import com.google.android.gms.wearable.internal.IRpcResponseCallback;
import com.google.android.gms.wearable.internal.IWearableListener;
import com.google.android.gms.wearable.internal.MessageEventParcelable;
import com.google.android.gms.wearable.internal.NodeParcelable;
import com.google.android.gms.wearable.internal.PutDataRequest;

import org.microg.gms.common.PackageUtils;
import org.microg.gms.common.RemoteListenerProxy;
import org.microg.gms.common.Utils;
import org.microg.wearable.BluetoothConnectionThread;
import org.microg.wearable.SocketConnectionThread;
import org.microg.wearable.WearableConnection;
import org.microg.wearable.proto.AckAsset;
import org.microg.wearable.proto.AppKey;
import org.microg.wearable.proto.AppKeys;
import org.microg.wearable.proto.Connect;
import org.microg.wearable.proto.FetchAsset;
import org.microg.wearable.proto.FilePiece;
import org.microg.wearable.proto.Request;
import org.microg.wearable.proto.RootMessage;
import org.microg.wearable.proto.SetAsset;
import org.microg.wearable.proto.SetDataItem;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

import okio.ByteString;

public class WearableImpl {

    private static final String TAG = "GmsWear";

    private static final int WEAR_TCP_PORT = 5601;
    private static final int CONNECTION_TYPE_TCP = 0;
    private static final int CONNECTION_TYPE_BLUETOOTH = 1;
    private static final int CONNECTION_ROLE_SERVER = 2;

    private final Context context;
    private final NodeDatabaseHelper nodeDatabase;
    private final ConfigurationDatabaseHelper configDatabase;
    private final Map<String, List<ListenerInfo>> listeners = new HashMap<>();
    private final Set<NodeParcelable> connectedNodes = new HashSet<>();
    private final Map<String, WearableConnection> activeConnections = new HashMap<>();
    private final Map<String, ManagedTransport> managedTransports = new HashMap<>();
    private final RpcHelper rpcHelper;
    private final ChannelManager channelManager;
    private final RpcManager rpcManager;
    private final ClockworkNodePreferences clockworkNodePreferences;
    private final CountDownLatch networkHandlerLock = new CountDownLatch(1);
    private final Object stateLock = new Object();

    private ConnectionConfiguration[] configurations;
    private boolean configurationsUpdated = false;
    public volatile Handler networkHandler;

    public WearableImpl(Context context, NodeDatabaseHelper nodeDatabase, ConfigurationDatabaseHelper configDatabase) {
        this.context = context;
        this.nodeDatabase = nodeDatabase;
        this.configDatabase = configDatabase;
        this.clockworkNodePreferences = new ClockworkNodePreferences(context);
        this.rpcHelper = new RpcHelper(context);
        this.channelManager = new ChannelManager(this);
        this.rpcManager = new RpcManager(this);
        new Thread(() -> {
            Looper.prepare();
            networkHandler = new Handler(Looper.myLooper());
            networkHandlerLock.countDown();
            Looper.loop();
        }, "WearableNetwork").start();
    }

    public void startSavedConnections() {
        ConnectionConfiguration[] saved = getConfigurations();
        if (saved == null) return;
        for (ConnectionConfiguration config : saved) {
            if (config != null && config.enabled && config.name != null) {
                startTransportForConfig(config);
            }
        }
    }

    public ChannelManager getChannelManager() {
        return channelManager;
    }

    public RpcManager getRpcManager() {
        return rpcManager;
    }

    public WearableConnection getActiveConnection(String nodeId) {
        if (nodeId == null) return null;
        synchronized (stateLock) {
            return activeConnections.get(nodeId);
        }
    }

    public boolean isNetworkHandlerReady() {
        return networkHandler != null;
    }

    public String getLocalNodeId() {
        return clockworkNodePreferences.getLocalNodeId();
    }

    public DataItemRecord putDataItem(String packageName, String signatureDigest, String source, DataItemInternal dataItem) {
        DataItemRecord record = new DataItemRecord();
        record.packageName = packageName;
        record.signatureDigest = signatureDigest;
        record.deleted = false;
        record.source = source;
        record.dataItem = dataItem;
        record.lastModified = System.currentTimeMillis();
        record.v1SeqId = clockworkNodePreferences.getNextSeqId();
        if (record.source.equals(getLocalNodeId())) record.seqId = record.v1SeqId;
        nodeDatabase.putRecord(record);
        return record;
    }

    public DataItemRecord putDataItem(DataItemRecord record) {
        nodeDatabase.putRecord(record);
        if (!record.assetsAreReady) {
            for (Asset asset : record.dataItem.getAssets().values()) {
                if (!nodeDatabase.hasAsset(asset)) {
                    Log.d(TAG, "Asset is missing: " + asset);
                }
            }
        }
        Intent intent = new Intent("com.google.android.gms.wearable.DATA_CHANGED");
        intent.setPackage(record.packageName);
        intent.setData(record.dataItem.uri);
        invokeListeners(record.packageName, intent, null, listener -> listener.onDataChanged(record.toEventDataHolder()));

        // If this DataItem advertises or removes a capability, fan out capability changed notification
        maybeNotifyCapabilityDataItemChange(record);
        return record;
    }

    private void maybeNotifyCapabilityDataItemChange(DataItemRecord record) {
        if (record == null || record.dataItem == null || record.dataItem.path == null || record.packageName == null) {
            return;
        }
        String prefix = "/capabilities/" + record.packageName + "/" + record.signatureDigest + "/";
        String capName = CapabilityManager.extractCapabilityNameFromPath(record.dataItem.path, prefix);
        if (!TextUtils.isEmpty(capName)) {
            CapabilityManager mgr = new CapabilityManager(context, this, record.packageName);
            notifyCapabilityChanged(record.packageName, mgr.getCapabilityInfo(capName, CapabilityApi.FILTER_REACHABLE));
        }
    }

    private Asset prepareAsset(String packageName, Asset asset) {
        if (asset.getFd() != null && asset.data == null) {
            try (FileInputStream fis = new FileInputStream(asset.getFd().getFileDescriptor())) {
                asset.data = Utils.readStreamToEnd(fis);
            } catch (IOException e) {
                Log.w(TAG, e);
            }
        }
        if (asset.data != null) {
            String digest = calculateDigest(asset.data);
            File assetFile = createAssetFile(digest);
            boolean success = assetFile.exists();
            if (!success) {
                File tmpFile = new File(assetFile.getParent(), assetFile.getName() + ".tmp");
                try (FileOutputStream stream = new FileOutputStream(tmpFile)) {
                    stream.write(asset.data);
                    success = tmpFile.renameTo(assetFile);
                } catch (IOException e) {
                    Log.w(TAG, e);
                }
            }
            if (success) {
                Log.d(TAG, "Successfully created asset file " + assetFile);
                return Asset.createFromRef(digest);
            } else {
                Log.w(TAG, "Failed creating asset file " + assetFile);
            }
        }
        return null;
    }

    public File createAssetFile(String digest) {
        String subDir = digest.length() >= 2 ? digest.substring(digest.length() - 2) : "00";
        File dir = new File(new File(context.getFilesDir(), "assets"), subDir);
        dir.mkdirs();
        return new File(dir, digest + ".asset");
    }

    private File createAssetReceiveTempFile(String name) {
        File dir = new File(context.getFilesDir(), "piece");
        dir.mkdirs();
        return new File(dir, name);
    }

    private String calculateDigest(byte[] data) {
        try {
            return Base64.encodeToString(MessageDigest.getInstance("SHA1").digest(data), Base64.NO_WRAP | Base64.NO_PADDING | Base64.URL_SAFE);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException(e);
        }
    }

    public synchronized ConnectionConfiguration[] getConfigurations() {
        if (configurations == null) {
            configurations = configDatabase.getAllConfigurations();
        }
        if (configurationsUpdated) {
            configurationsUpdated = false;
            ConnectionConfiguration[] newConfigurations = configDatabase.getAllConfigurations();
            if (configurations != null) {
                for (ConnectionConfiguration configuration : configurations) {
                    for (ConnectionConfiguration newConfiguration : newConfigurations) {
                        if (Objects.equals(newConfiguration.name, configuration.name)) {
                            newConfiguration.connected = configuration.connected;
                            newConfiguration.peerNodeId = configuration.peerNodeId;
                            if (newConfiguration.nodeId == null) {
                                newConfiguration.nodeId = configuration.nodeId;
                            }
                            break;
                        }
                    }
                }
            }
            configurations = newConfigurations;
        }
        Log.d(TAG, "Configurations reported: " + Arrays.toString(configurations));
        return configurations;
    }

    public String getCompanionPackageForNode(String nodeId) {
        if (TextUtils.isEmpty(nodeId)) return null;
        for (ConnectionConfiguration config : getConfigurations()) {
            if (nodeId.equals(config.peerNodeId) || nodeId.equals(config.nodeId)) {
                if (!TextUtils.isEmpty(config.packageName)) {
                    return config.packageName;
                }
            }
        }
        ConnectionConfiguration stored = configDatabase.getConfigurationByNodeId(nodeId);
        return stored != null ? stored.packageName : null;
    }

    public String getNodeIdForBluetoothAddress(String bluetoothAddress) {
        if (TextUtils.isEmpty(bluetoothAddress)) return null;
        for (ConnectionConfiguration config : getConfigurations()) {
            if (config.address != null && config.address.equalsIgnoreCase(bluetoothAddress)) {
                if (!TextUtils.isEmpty(config.peerNodeId)) return config.peerNodeId;
                if (!TextUtils.isEmpty(config.nodeId)) return config.nodeId;
            }
        }
        ConnectionConfiguration stored = configDatabase.getConfigurationByAddress(bluetoothAddress);
        return stored != null ? stored.nodeId : null;
    }

    private void addConnectedNode(NodeParcelable node) {
        synchronized (stateLock) {
            connectedNodes.remove(node);
            connectedNodes.add(node);
        }
        onConnectedNodes(getConnectedNodesParcelableList());
    }

    private void removeConnectedNode(String nodeId) {
        synchronized (stateLock) {
            for (NodeParcelable connectedNode : new ArrayList<>(connectedNodes)) {
                if (Objects.equals(connectedNode.getId(), nodeId)) {
                    connectedNodes.remove(connectedNode);
                }
            }
        }
        onConnectedNodes(getConnectedNodesParcelableList());
    }

    public Context getContext() {
        return context;
    }

    public void syncToPeer(String peerNodeId, String nodeId, long seqId) {
        Log.d(TAG, "-- Start syncing over to " + peerNodeId + ", nodeId " + nodeId + " starting with seqId " + seqId);
        Cursor cursor = nodeDatabase.getModifiedDataItems(nodeId, seqId, true);
        if (cursor != null) {
            try {
                while (cursor.moveToNext()) {
                    if (!syncRecordToPeer(peerNodeId, DataItemRecord.fromCursor(cursor))) break;
                }
            } finally {
                cursor.close();
            }
        }
        Log.d(TAG, "-- Done syncing over to " + peerNodeId + ", nodeId " + nodeId + " starting with seqId " + seqId);
    }

    public void syncRecordToAll(DataItemRecord record) {
        List<String> peers;
        synchronized (stateLock) {
            peers = new ArrayList<>(activeConnections.keySet());
        }
        for (String nodeId : peers) {
            syncRecordToPeer(nodeId, record);
        }
    }

    private boolean syncRecordToPeer(String nodeId, DataItemRecord record) {
        WearableConnection connection = getActiveConnection(nodeId);
        if (connection == null) return false;
        for (Asset asset : record.dataItem.getAssets().values()) {
            try {
                syncAssetToPeer(connection, record.packageName, record.signatureDigest, asset.getDigest());
            } catch (Exception e) {
                Log.w(TAG, "Could not sync asset " + asset + " for " + nodeId, e);
                closeConnection(nodeId);
                return false;
            }
        }

        try {
            SetDataItem item = record.toSetDataItem();
            connection.writeMessage(new RootMessage.Builder().setDataItem(item).build());
        } catch (Exception e) {
            Log.w(TAG, e);
            closeConnection(nodeId);
            return false;
        }
        return true;
    }

    public void sendAssetToPeer(WearableConnection connection, String packageName, String signatureDigest, String digest) {
        if (connection == null || TextUtils.isEmpty(digest)) return;
        Handler h = networkHandler;
        Runnable task = () -> {
            try {
                syncAssetToPeer(connection, packageName, signatureDigest, digest);
            } catch (Exception e) {
                Log.w(TAG, "Failed sending fetched asset " + digest, e);
            }
        };
        if (h != null) {
            h.post(task);
        } else {
            task.run();
        }
    }

    private void syncAssetToPeer(WearableConnection connection, String packageName, String signatureDigest, String digest) throws IOException {
        File assetFile = createAssetFile(digest);
        if (!assetFile.exists()) {
            Log.w(TAG, "Requested asset file missing locally: " + digest);
            return;
        }
        RootMessage announceMessage = new RootMessage.Builder().setAsset(new SetAsset.Builder()
                .digest(digest)
                .appkeys(new AppKeys(Collections.singletonList(new AppKey(packageName, signatureDigest))))
                .build()).hasAsset(true).build();
        connection.writeMessage(announceMessage);
        String fileName = calculateDigest(RootMessage.ADAPTER.encode(announceMessage));
        try (FileInputStream fis = new FileInputStream(assetFile)) {
            byte[] arr = new byte[12215];
            ByteString lastPiece = null;
            int c;
            while ((c = fis.read(arr)) > 0) {
                if (lastPiece != null) {
                    connection.writeMessage(new RootMessage.Builder()
                            .filePiece(new FilePiece(fileName, false, lastPiece, null))
                            .build());
                }
                lastPiece = ByteString.of(arr, 0, c);
            }
            connection.writeMessage(new RootMessage.Builder()
                    .filePiece(new FilePiece(fileName, true, lastPiece != null ? lastPiece : ByteString.EMPTY, digest))
                    .build());
        }
    }

    public void addAssetToDatabase(Asset asset, List<AppKey> appKeys) {
        nodeDatabase.putAsset(asset, false);
        if (appKeys != null) {
            for (AppKey appKey : appKeys) {
                nodeDatabase.allowAssetAccess(asset.getDigest(), appKey.packageName, appKey.signatureDigest);
            }
        }
    }

    public long getCurrentSeqId(String nodeId) {
        return nodeDatabase.getCurrentSeqId(nodeId);
    }

    public void handleFilePiece(WearableConnection connection, String fileName, byte[] bytes, String finalPieceDigest) {
        File file = createAssetReceiveTempFile(fileName);
        try (FileOutputStream fos = new FileOutputStream(file, true)) {
            fos.write(bytes);
        } catch (IOException e) {
            Log.w(TAG, e);
        }
        if (finalPieceDigest != null) {
            try (FileInputStream fis = new FileInputStream(file)) {
                String digest = calculateDigest(Utils.readStreamToEnd(fis));
                if (digest.equals(finalPieceDigest)) {
                    if (file.renameTo(createAssetFile(digest))) {
                        nodeDatabase.markAssetAsPresent(digest);
                        if (connection != null) {
                            Handler h = networkHandler;
                            Runnable ackTask = () -> {
                                try {
                                    connection.writeMessage(new RootMessage.Builder().ackAsset(new AckAsset(digest)).build());
                                } catch (IOException e) {
                                    Log.w(TAG, "Failed writing AckAsset for " + digest, e);
                                }
                            };
                            if (h != null) h.post(ackTask);
                            else ackTask.run();
                        }
                    } else {
                        Log.w(TAG, "Could not rename to target file name. delete=" + file.delete());
                    }
                } else {
                    Log.w(TAG, "Received digest does not match. delete=" + file.delete());
                }
            } catch (IOException e) {
                Log.w(TAG, "Failed working with temp file. delete=" + file.delete(), e);
            }
        }
    }

    public void onConnectReceived(WearableConnection connection, String configName, String oldNodeId, Connect connect) {
        if (connect == null || TextUtils.isEmpty(connect.id)) {
            Log.w(TAG, "Ignoring Connect handshake without valid peer node id");
            return;
        }
        for (ConnectionConfiguration config : getConfigurations()) {
            if ((configName != null && configName.equals(config.name))
                    || (oldNodeId != null && oldNodeId.equals(config.nodeId))) {
                if (!connect.id.equals(config.nodeId)) {
                    String prevNodeId = config.nodeId;
                    config.nodeId = connect.id;
                    configDatabase.putConfiguration(config, prevNodeId);
                }
                config.peerNodeId = connect.id;
                config.connected = true;
            }
        }
        Log.d(TAG, "Peer connected via " + configName + ": id=" + connect.id + ", name=" + connect.name);
        synchronized (stateLock) {
            activeConnections.put(connect.id, connection);
        }
        String displayName = !TextUtils.isEmpty(connect.name) ? connect.name : connect.id;
        onPeerConnected(new NodeParcelable(connect.id, displayName, 1, true));

        // Fetch missing assets off-lock on network thread
        Handler h = networkHandler;
        Runnable fetchTask = () -> fetchMissingAssets(connection, connect.id);
        if (h != null) {
            h.post(fetchTask);
        } else {
            fetchTask.run();
        }
    }

    private void fetchMissingAssets(WearableConnection connection, String peerId) {
        Cursor cursor = nodeDatabase.listMissingAssets();
        if (cursor == null) return;
        try {
            while (cursor.moveToNext()) {
                try {
                    String assetDigest = cursor.getString(12);
                    String pkg = cursor.getString(1);
                    String sig = cursor.getString(2);
                    Log.d(TAG, "Fetch missing asset " + assetDigest);
                    connection.writeMessage(new RootMessage.Builder()
                            .fetchAsset(new FetchAsset.Builder()
                                    .assetName(assetDigest)
                                    .packageName(pkg)
                                    .signatureDigest(sig)
                                    .permission(false)
                                    .build()).build());
                } catch (IOException e) {
                    Log.w(TAG, "Error requesting missing asset from " + peerId, e);
                    closeConnection(peerId);
                    break;
                }
            }
        } finally {
            cursor.close();
        }
    }

    public void onDisconnectReceived(WearableConnection connection, Connect connect) {
        if (connect == null || TextUtils.isEmpty(connect.id)) return;
        for (ConnectionConfiguration config : getConfigurations()) {
            if (connect.id.equals(config.nodeId) || connect.id.equals(config.peerNodeId)) {
                config.connected = false;
            }
        }
        boolean removed;
        synchronized (stateLock) {
            WearableConnection current = activeConnections.get(connect.id);
            if (current == connection || connection == null) {
                activeConnections.remove(connect.id);
                removed = true;
            } else {
                removed = false;
            }
        }
        if (removed) {
            Log.d(TAG, "Peer disconnected: " + connect.id);
            channelManager.onPeerDisconnected(connect.id);
            rpcManager.onPeerDisconnected(connect.id);
            String displayName = !TextUtils.isEmpty(connect.name) ? connect.name : connect.id;
            onPeerDisconnected(new NodeParcelable(connect.id, displayName, 1, false));
        }
    }

    public List<NodeParcelable> getConnectedNodesParcelableList() {
        synchronized (stateLock) {
            List<NodeParcelable> nodes = new ArrayList<>(connectedNodes.size());
            for (NodeParcelable connectedNode : connectedNodes) {
                nodes.add(new NodeParcelable(connectedNode.getId(), connectedNode.getDisplayName(), 1, connectedNode.isNearby()));
            }
            return nodes;
        }
    }

    interface ListenerInvoker {
        void invoke(IWearableListener listener) throws RemoteException;
    }

    private void invokeListeners(
            @Nullable String targetPackage,
            @Nullable Intent intent,
            @Nullable String channelToken,
            ListenerInvoker invoker
    ) {
        List<String> packagesToNotify;
        synchronized (listeners) {
            if (targetPackage != null) {
                packagesToNotify = listeners.containsKey(targetPackage)
                        ? Collections.singletonList(targetPackage)
                        : Collections.emptyList();
            } else {
                packagesToNotify = new ArrayList<>(listeners.keySet());
            }
        }
        for (String packageName : packagesToNotify) {
            List<ListenerInfo> snapshot;
            synchronized (listeners) {
                List<ListenerInfo> list = listeners.get(packageName);
                snapshot = list != null ? new ArrayList<>(list) : Collections.emptyList();
            }
            List<ListenerInfo> dead = null;
            for (ListenerInfo info : snapshot) {
                if (channelToken != null && info.channelToken != null && !channelToken.equals(info.channelToken)) {
                    continue;
                }
                boolean filterMatched = false;
                if (intent != null && info.filters != null && info.filters.length > 0) {
                    for (IntentFilter filter : info.filters) {
                        if (filter != null && filter.match(context.getContentResolver(), intent, false, TAG) > 0) {
                            filterMatched = true;
                            break;
                        }
                    }
                }
                if (filterMatched || info.filters == null || info.filters.length == 0) {
                    try {
                        invoker.invoke(info.listener);
                    } catch (RemoteException e) {
                        Log.w(TAG, "Registered listener at package " + packageName + " failed, removing.");
                        if (dead == null) dead = new ArrayList<>();
                        dead.add(info);
                    }
                }
            }
            if (dead != null) {
                synchronized (listeners) {
                    List<ListenerInfo> list = listeners.get(packageName);
                    if (list != null) {
                        list.removeAll(dead);
                        if (list.isEmpty()) listeners.remove(packageName);
                    }
                }
            }
        }
        if (intent != null) {
            try {
                invoker.invoke(RemoteListenerProxy.get(context, intent, IWearableListener.class, "com.google.android.gms.wearable.BIND_LISTENER"));
            } catch (RemoteException e) {
                Log.w(TAG, "Failed to deliver event to " + intent, e);
            }
        }
    }

    public void onPeerConnected(NodeParcelable node) {
        Log.d(TAG, "onPeerConnected: " + node);
        addConnectedNode(node);
        invokeListeners(null, null, null, listener -> listener.onPeerConnected(node));
    }

    public void onPeerDisconnected(NodeParcelable node) {
        Log.d(TAG, "onPeerDisconnected: " + node);
        removeConnectedNode(node.getId());
        invokeListeners(null, null, null, listener -> listener.onPeerDisconnected(node));
    }

    public void onConnectedNodes(List<NodeParcelable> nodes) {
        Log.d(TAG, "onConnectedNodes: " + nodes);
        invokeListeners(null, null, null, listener -> listener.onConnectedNodes(nodes));
    }

    public void notifyCapabilityChanged(String packageName, CapabilityInfoParcelable capabilityInfo) {
        if (packageName == null || capabilityInfo == null) return;
        Intent intent = new Intent("com.google.android.gms.wearable.CAPABILITY_CHANGED");
        intent.setPackage(packageName);
        intent.setData(Uri.parse("wear://*/" + Uri.encode(capabilityInfo.getName())));
        invokeListeners(packageName, intent, null, listener -> listener.onConnectedCapabilityChanged(capabilityInfo));
    }

    public void sendChannelEvent(String packageName, String channelToken, String path, ChannelEventParcelable event) {
        if (packageName == null || event == null) return;
        Intent intent = new Intent("com.google.android.gms.wearable.CHANNEL_EVENT");
        intent.setPackage(packageName);
        intent.setData(Uri.parse("wear://" + getLocalNodeId() + (path != null && path.startsWith("/") ? path : "/" + path)));
        invokeListeners(packageName, intent, channelToken, listener -> listener.onChannelEvent(event));
    }

    public DataItemRecord putData(PutDataRequest request, String packageName) {
        DataItemInternal dataItem = new DataItemInternal(fixHost(request.getUri().getHost(), true), request.getUri().getPath());
        for (Map.Entry<String, Asset> assetEntry : request.getAssets().entrySet()) {
            Asset asset = prepareAsset(packageName, assetEntry.getValue());
            if (asset != null) {
                nodeDatabase.putAsset(asset, true);
                dataItem.addAsset(assetEntry.getKey(), asset);
            }
        }
        dataItem.data = request.getData();
        DataItemRecord record = putDataItem(packageName, PackageUtils.firstSignatureDigest(context, packageName), getLocalNodeId(), dataItem);
        syncRecordToAll(record);
        return record;
    }

    public DataHolder getDataItemsAsHolder(String packageName) {
        Cursor dataHolderItems = nodeDatabase.getDataItemsForDataHolder(packageName, PackageUtils.firstSignatureDigest(context, packageName));
        return new DataHolder(dataHolderItems, 0, null);
    }

    public Cursor getCapabilityItemsCursor(String packageName, String signatureDigest, String pathPrefix) {
        return nodeDatabase.getCapabilityItemsByPathPrefix(packageName, signatureDigest, pathPrefix);
    }

    private String fixHost(String host, boolean nothingToLocal) {
        if (TextUtils.isEmpty(host) && nothingToLocal) return getLocalNodeId();
        if (TextUtils.isEmpty(host)) return null;
        if (host.equals("local")) return getLocalNodeId();
        return host;
    }

    public DataHolder getDataItemsByUriAsHolder(Uri uri, String packageName) {
        return getDataItemsByUriAsHolder(uri, packageName, NodeDatabaseHelper.FILTER_LITERAL);
    }

    public DataHolder getDataItemsByUriAsHolder(Uri uri, String packageName, int typeFilter) {
        String firstSignature;
        try {
            firstSignature = PackageUtils.firstSignatureDigest(context, packageName);
        } catch (Exception e) {
            return DataHolder.empty(8);
        }
        Cursor dataHolderItems = nodeDatabase.getDataItemsForDataHolderByHostAndPath(
                packageName, firstSignature, fixHost(uri.getHost(), false), uri.getPath(), typeFilter
        );
        DataHolder dataHolder = new DataHolder(dataHolderItems, 0, null);
        Log.d(TAG, "Returning data holder of size " + dataHolder.getCount() + " for query " + uri + " (filter=" + typeFilter + ")");
        return dataHolder;
    }

    public void addListener(String packageName, IWearableListener listener, IntentFilter[] filters) {
        addListener(packageName, listener, filters, null);
    }

    public void addListener(String packageName, IWearableListener listener, IntentFilter[] filters, @Nullable String channelToken) {
        synchronized (listeners) {
            List<ListenerInfo> list = listeners.get(packageName);
            if (list == null) {
                list = new ArrayList<>();
                listeners.put(packageName, list);
            }
            list.add(new ListenerInfo(listener, filters, channelToken));
        }
    }

    public void removeListener(IWearableListener listener) {
        if (listener == null) return;
        synchronized (listeners) {
            for (List<ListenerInfo> list : listeners.values()) {
                for (int i = 0; i < list.size(); i++) {
                    if (list.get(i).listener.asBinder().equals(listener.asBinder())) {
                        list.remove(i);
                        i--;
                    }
                }
            }
        }
    }

    public void enableConnection(String name) {
        if (name == null) return;
        configDatabase.setEnabledState(name, true);
        configurationsUpdated = true;
        ConnectionConfiguration config = configDatabase.getConfiguration(name);
        if (config != null) {
            startTransportForConfig(config);
        }
    }

    public void disableConnection(String name) {
        if (name == null) return;
        configDatabase.setEnabledState(name, false);
        configurationsUpdated = true;
        stopTransportForName(name);
    }

    public void deleteConnection(String name) {
        if (name == null) return;
        stopTransportForName(name);
        configDatabase.deleteConfiguration(name);
        configurationsUpdated = true;
    }

    public void createConnection(ConnectionConfiguration config, @Nullable String callingPackage) {
        if (config == null) return;
        if (config.nodeId == null) config.nodeId = getLocalNodeId();
        if (TextUtils.isEmpty(config.packageName) && !TextUtils.isEmpty(callingPackage)) {
            config.packageName = callingPackage;
        }
        Log.d(TAG, "putConfig: " + config);
        configDatabase.putConfiguration(config);
        configurationsUpdated = true;
        if (config.enabled) {
            String effectiveName = config.name != null ? config.name : (config.role == CONNECTION_ROLE_SERVER ? "server" : null);
            if (effectiveName != null) {
                ConnectionConfiguration stored = configDatabase.getConfiguration(effectiveName);
                if (stored != null) {
                    startTransportForConfig(stored);
                }
            }
        }
    }

    public void createConnection(ConnectionConfiguration config) {
        createConnection(config, null);
    }

    private void startTransportForConfig(ConnectionConfiguration config) {
        if (config == null || config.name == null) return;
        synchronized (stateLock) {
            if (managedTransports.containsKey(config.name)) {
                return;
            }
            MessageHandler handler = new MessageHandler(context, this, config);
            if (config.type == CONNECTION_TYPE_TCP || ("server".equals(config.name) && TextUtils.isEmpty(config.address))) {
                Log.d(TAG, "Starting loopback TCP transport for " + config.name + " on :" + WEAR_TCP_PORT);
                SocketConnectionThread thread = (config.role == CONNECTION_ROLE_SERVER || "server".equals(config.name))
                        ? SocketConnectionThread.serverListen(WEAR_TCP_PORT, handler)
                        : SocketConnectionThread.clientConnect(WEAR_TCP_PORT, handler);
                managedTransports.put(config.name, new ManagedTransport(config.name, config.address, thread, null));
                thread.start();
            } else if (config.type == CONNECTION_TYPE_BLUETOOTH || !TextUtils.isEmpty(config.address)) {
                Log.d(TAG, "Starting Bluetooth RFCOMM transport for " + config.name
                        + " (" + ConnectionConfiguration.redactAddress(config.address) + ")");
                BluetoothConnectionThread btThread = (config.role == CONNECTION_ROLE_SERVER && TextUtils.isEmpty(config.address))
                        ? BluetoothConnectionThread.serverListen(context, handler)
                        : BluetoothConnectionThread.clientConnect(context, config.address, config.skipConnectingIfDeviceNotBonded, handler);
                managedTransports.put(config.name, new ManagedTransport(config.name, config.address, null, btThread));
                btThread.start();
            }
        }
    }

    private void stopTransportForName(String name) {
        ManagedTransport transport;
        synchronized (stateLock) {
            transport = managedTransports.remove(name);
        }
        if (transport != null) {
            transport.close();
        }
    }

    public void onBluetoothStateChanged(boolean enabled) {
        if (!enabled) return;
        List<ManagedTransport> transports;
        synchronized (stateLock) {
            transports = new ArrayList<>(managedTransports.values());
        }
        for (ManagedTransport transport : transports) {
            if (transport.btThread != null) {
                transport.btThread.notifyRetry();
            }
        }
        startSavedConnections();
    }

    public void onDeviceBondStateChanged(String bluetoothAddress, int bondState) {
        if (TextUtils.isEmpty(bluetoothAddress)) return;
        if (bondState == BluetoothDevice.BOND_NONE) {
            for (ConnectionConfiguration config : getConfigurations()) {
                if (config.address != null && config.address.equalsIgnoreCase(bluetoothAddress)) {
                    if (config.removeConnectionWhenBondRemovedByUser) {
                        deleteConnection(config.name);
                    } else {
                        stopTransportForName(config.name);
                    }
                }
            }
        } else if (bondState == BluetoothDevice.BOND_BONDED) {
            synchronized (stateLock) {
                for (ManagedTransport transport : managedTransports.values()) {
                    if (transport.btThread != null && bluetoothAddress.equalsIgnoreCase(transport.address)) {
                        transport.btThread.notifyRetry();
                    }
                }
            }
        }
    }

    public int deleteDataItems(Uri uri, String packageName) {
        return deleteDataItems(uri, packageName, NodeDatabaseHelper.FILTER_LITERAL);
    }

    public int deleteDataItems(Uri uri, String packageName, int typeFilter) {
        List<DataItemRecord> records = nodeDatabase.deleteDataItems(
                packageName,
                PackageUtils.firstSignatureDigest(context, packageName),
                fixHost(uri.getHost(), false),
                uri.getPath(),
                typeFilter
        );
        for (DataItemRecord record : records) {
            syncRecordToAll(record);
            maybeNotifyCapabilityDataItemChange(record);
        }
        return records.size();
    }

    public void sendMessageReceived(String packageName, MessageEventParcelable messageEvent) {
        Log.d(TAG, "onMessageReceived: " + messageEvent);
        Intent intent = new Intent("com.google.android.gms.wearable.MESSAGE_RECEIVED");
        intent.setPackage(packageName);
        String path = messageEvent.getPath();
        String normalizedPath = (path != null && path.startsWith("/")) ? path : "/" + path;
        intent.setData(Uri.parse("wear://" + getLocalNodeId() + normalizedPath));
        invokeListeners(packageName, intent, null, listener -> listener.onMessageReceived(messageEvent));
    }

    public void sendRequestReceived(String packageName, MessageEventParcelable messageEvent, IRpcResponseCallback callback) {
        Log.d(TAG, "onRequestReceived: " + messageEvent);
        Intent intent = new Intent("com.google.android.gms.wearable.REQUEST_RECEIVED");
        intent.setPackage(packageName);
        String path = messageEvent.getPath();
        String normalizedPath = (path != null && path.startsWith("/")) ? path : "/" + path;
        intent.setData(Uri.parse("wear://" + getLocalNodeId() + normalizedPath));
        invokeListeners(packageName, intent, null, listener -> listener.onRequestReceived(messageEvent, callback));
    }

    public DataItemRecord getDataItemByUri(Uri uri, String packageName) {
        Cursor cursor = nodeDatabase.getDataItemsByHostAndPath(packageName, PackageUtils.firstSignatureDigest(context, packageName), fixHost(uri.getHost(), true), uri.getPath());
        DataItemRecord record = null;
        if (cursor != null) {
            try {
                if (cursor.moveToNext()) {
                    record = DataItemRecord.fromCursor(cursor);
                }
            } finally {
                cursor.close();
            }
        }
        Log.d(TAG, "getDataItem: " + record);
        return record;
    }

    private void closeConnection(String nodeId) {
        WearableConnection connection;
        synchronized (stateLock) {
            connection = activeConnections.remove(nodeId);
        }
        if (connection != null) {
            try {
                connection.close();
            } catch (IOException e1) {
                Log.w(TAG, e1);
            }
        }
        for (ConnectionConfiguration config : getConfigurations()) {
            if (nodeId.equals(config.nodeId) || nodeId.equals(config.peerNodeId)) {
                config.connected = false;
            }
        }
        channelManager.onPeerDisconnected(nodeId);
        rpcManager.onPeerDisconnected(nodeId);
        onPeerDisconnected(new NodeParcelable(nodeId, "Wear device", 1, false));
        Log.d(TAG, "Closed connection to " + nodeId + " on error");
    }

    public int sendMessage(String packageName, String targetNodeId, String path, byte[] data) {
        WearableConnection connection = getActiveConnection(targetNodeId);
        if (connection != null) {
            RpcHelper.RpcConnectionState state = rpcHelper.useConnectionState(packageName, targetNodeId, path);
            try {
                connection.writeMessage(new RootMessage.Builder().rpcRequest(new Request.Builder()
                        .targetNodeId(targetNodeId)
                        .path(path)
                        .rawData(data != null ? ByteString.of(data) : ByteString.EMPTY)
                        .packageName(packageName)
                        .signatureDigest(PackageUtils.firstSignatureDigest(context, packageName))
                        .sourceNodeId(getLocalNodeId())
                        .generation(state.generation)
                        .requestId(state.lastRequestId)
                        .build()).build());
            } catch (IOException e) {
                Log.w(TAG, "Error while writing, closing link", e);
                closeConnection(targetNodeId);
                return -1;
            }
            return (state.generation + 527) * 31 + state.lastRequestId;
        }
        Log.d(TAG, targetNodeId + " seems not reachable");
        return -1;
    }

    public long calculateTotalStorageBytes() {
        long total = nodeDatabase.estimateDataBytes();
        File assetsDir = new File(context.getFilesDir(), "assets");
        total += directorySizeBytes(assetsDir);
        return total;
    }

    private static long directorySizeBytes(File dir) {
        if (dir == null || !dir.exists()) return 0L;
        File[] files = dir.listFiles();
        if (files == null) return 0L;
        long size = 0L;
        for (File f : files) {
            if (f.isDirectory()) {
                size += directorySizeBytes(f);
            } else {
                size += f.length();
            }
        }
        return size;
    }

    public void clearStorage() {
        nodeDatabase.clearAllData();
        deleteRecursively(new File(context.getFilesDir(), "assets"));
        deleteRecursively(new File(context.getFilesDir(), "piece"));
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        file.delete();
    }

    public void stop() {
        List<ManagedTransport> transports;
        synchronized (stateLock) {
            transports = new ArrayList<>(managedTransports.values());
            managedTransports.clear();
            activeConnections.clear();
            connectedNodes.clear();
        }
        for (ManagedTransport transport : transports) {
            transport.close();
        }
        channelManager.shutdown();
        rpcManager.shutdown();
        try {
            this.networkHandlerLock.await();
            Handler h = this.networkHandler;
            if (h != null) {
                h.getLooper().quit();
            }
        } catch (InterruptedException e) {
            Log.w(TAG, e);
        }
    }

    private static final class ManagedTransport {
        final String name;
        final String address;
        final SocketConnectionThread tcpThread;
        final BluetoothConnectionThread btThread;

        ManagedTransport(String name, String address, SocketConnectionThread tcpThread, BluetoothConnectionThread btThread) {
            this.name = name;
            this.address = address;
            this.tcpThread = tcpThread;
            this.btThread = btThread;
        }

        void close() {
            if (tcpThread != null) tcpThread.close();
            if (btThread != null) btThread.close();
        }
    }

    private static final class ListenerInfo {
        final IWearableListener listener;
        final IntentFilter[] filters;
        final String channelToken;

        ListenerInfo(IWearableListener listener, IntentFilter[] filters, String channelToken) {
            this.listener = listener;
            this.filters = filters;
            this.channelToken = channelToken;
        }
    }
}
