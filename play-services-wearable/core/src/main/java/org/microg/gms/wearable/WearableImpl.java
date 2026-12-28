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

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.ParcelFileDescriptor;
import android.os.Looper;
import android.os.RemoteException;
import android.text.TextUtils;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.Nullable;

import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.ConnectionConfiguration;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.internal.IWearableListener;
import com.google.android.gms.wearable.internal.MessageEventParcelable;
import com.google.android.gms.wearable.internal.ChannelEventParcelable;
import com.google.android.gms.wearable.internal.IChannelStreamCallbacks;
import com.google.android.gms.wearable.internal.IWearableCallbacks;
import com.google.android.gms.wearable.internal.IRpcResponseCallback;
import com.google.android.gms.wearable.internal.NodeParcelable;
import com.google.android.gms.wearable.internal.PutDataRequest;

import org.microg.gms.common.PackageUtils;
import org.microg.gms.common.RemoteListenerProxy;
import org.microg.gms.common.Utils;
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
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import okio.ByteString;

public class WearableImpl {

    private static final String TAG = "GmsWear";

    private static final int WEAR_TCP_PORT = 5601;

    private final Context context;
    private final NodeDatabaseHelper nodeDatabase;
    private final ConfigurationDatabaseHelper configDatabase;
    private final Map<String, List<ListenerInfo>> listeners = new HashMap<String, List<ListenerInfo>>();
    private final Set<Node> connectedNodes = new HashSet<Node>();
    private final Map<String, WearableConnection> activeConnections = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Integer, List<PendingRpc>> pendingRpcs = new HashMap<>();
    // Incoming RPC requests whose registered service has not answered yet, keyed by their reply callback.
    private final Map<IRpcResponseCallback, WearableConnection> pendingInboundRpcs = new ConcurrentHashMap<>();
    // Timed-out reply ids the peer may still answer; a connection's ids are released when it is torn down.
    private final Map<WearableConnection, Set<Integer>> expiredRpcIds = new HashMap<>();
    private static final long RPC_TIMEOUT_MILLIS = 60_000;
    private RpcHelper rpcHelper;
    private SocketConnectionThread sct;
    private String tcpConfigName;
    private ChannelManager channels;
    private StaticCapabilityRegistry staticCapabilities;
    private RingPhoneManager ringPhone;
    private BluetoothConnectionManager bluetooth;
    private ConnectionConfiguration[] configurations;
    private boolean configurationsUpdated = false;
    private ClockworkNodePreferences clockworkNodePreferences;
    private final CountDownLatch networkHandlerLock = new CountDownLatch(1);
    private RuntimeException startupFailure;
    public Handler networkHandler;

    public WearableImpl(Context context, NodeDatabaseHelper nodeDatabase, ConfigurationDatabaseHelper configDatabase) {
        this.context = context;
        this.nodeDatabase = nodeDatabase;
        this.configDatabase = configDatabase;
        this.clockworkNodePreferences = new ClockworkNodePreferences(context);
        this.rpcHelper = new RpcHelper(context);
        new Thread(() -> {
            try {
                Looper.prepare();
                networkHandler = new Handler(Looper.myLooper());
                channels = new ChannelManager(this, networkHandler);
                bluetooth = new BluetoothConnectionManager(context, this, networkHandler);
                staticCapabilities = new StaticCapabilityRegistry(context, this, nodeDatabase);
                staticCapabilities.start(networkHandler);
                ringPhone = new RingPhoneManager(context, this, nodeDatabase, rpcHelper);
                ringPhone.announce();
            } catch (RuntimeException error) {
                startupFailure = error;
            } finally {
                networkHandlerLock.countDown();
            }
            if (startupFailure != null) return;
            bluetooth.refresh();
            refreshTcpConnection();
            Looper.loop();
        }).start();
        try {
            networkHandlerLock.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted starting wearable network handler", e);
        }
        if (startupFailure != null) {
            throw new IllegalStateException("Failed starting wearable network handler", startupFailure);
        }
    }

    public String getLocalNodeId() {
        return clockworkNodePreferences.getLocalNodeId();
    }

    int addLocalCapability(String packageName, String capability) {
        return staticCapabilities.addDynamic(packageName, capability);
    }

    int removeLocalCapability(String packageName, String capability) {
        return staticCapabilities.removeDynamic(packageName, capability);
    }

    public DataItemRecord putDataItem(String packageName, String signatureDigest, String source, DataItemInternal dataItem) {
        DataItemRecord record = new DataItemRecord();
        record.packageName = packageName;
        record.signatureDigest = signatureDigest;
        record.deleted = false;
        record.source = source;
        record.dataItem = dataItem;
        record.v1SeqId = clockworkNodePreferences.getNextSeqId();
        if (record.source.equals(getLocalNodeId())) record.seqId = record.v1SeqId;
        nodeDatabase.putRecord(record);
        return record;
    }

    public DataItemRecord putDataItem(DataItemRecord record) {
        nodeDatabase.putRecord(record);
        notifyCapabilityChanged(record);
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
        invokeListeners(intent, listener -> listener.onDataChanged(record.toEventDataHolder()));
        return record;
    }

    private Asset prepareAsset(String packageName, Asset asset) {
        if (asset.getFd() != null && asset.data == null) {
            try {
                asset.data = Utils.readStreamToEnd(new FileInputStream(asset.getFd().getFileDescriptor()));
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

                try {
                    FileOutputStream stream = new FileOutputStream(tmpFile);
                    stream.write(asset.data);
                    stream.close();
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
        File dir = new File(new File(context.getFilesDir(), "assets"), digest.substring(digest.length() - 2));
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
            for (ConnectionConfiguration configuration : configurations) {
                for (ConnectionConfiguration newConfiguration : newConfigurations) {
                    if (newConfiguration.name.equals(configuration.name)) {
                        newConfiguration.connected = configuration.connected;
                        newConfiguration.peerNodeId = configuration.peerNodeId;
                        newConfiguration.nodeId = configuration.nodeId;
                        break;
                    }
                }
            }
            configurations = newConfigurations;
        }
        Log.d(TAG, "Configurations reported: " + Arrays.toString(configurations));
        return configurations;
    }

    private void addConnectedNode(Node node) {
        connectedNodes.add(node);
        onConnectedNodes(getConnectedNodesParcelableList());
    }

    private void removeConnectedNode(String nodeId) {
        for (Node connectedNode : new ArrayList<Node>(connectedNodes)) {
            if (connectedNode.getId().equals(nodeId))
                connectedNodes.remove(connectedNode);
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
            while (cursor.moveToNext()) {
                if (!syncRecordToPeer(peerNodeId, DataItemRecord.fromCursor(cursor))) break;
            }
            cursor.close();
        }
        Log.d(TAG, "-- Done syncing over to " + peerNodeId + ", nodeId " + nodeId + " starting with seqId " + seqId);
    }


    void syncRecordToAll(DataItemRecord record) {
        for (String nodeId : new ArrayList<String>(activeConnections.keySet())) {
            syncRecordToPeer(nodeId, record);
        }
    }

    private boolean syncRecordToPeer(String nodeId, DataItemRecord record) {
        WearableConnection connection = activeConnections.get(nodeId);
        if (connection == null) return false;
        for (Asset asset : record.dataItem.getAssets().values()) {
            try {
                syncAssetToPeer(connection, record, asset);
            } catch (Exception e) {
                Log.w(TAG, "Could not sync asset " + asset + " for " + nodeId + " and " + record, e);
                closeConnection(nodeId, connection);
                return false;
            }
        }

        try {
            SetDataItem item = record.toSetDataItem();
            connection.writeMessage(new RootMessage.Builder().setDataItem(item).build());
        } catch (Exception e) {
            Log.w(TAG, e);
            closeConnection(nodeId, connection);
            return false;
        }
        return true;
    }

    private void syncAssetToPeer(WearableConnection connection, DataItemRecord record, Asset asset) throws IOException {
        RootMessage announceMessage = new RootMessage.Builder().setAsset(new SetAsset.Builder()
                .digest(asset.getDigest())
                .appkeys(new AppKeys(Collections.singletonList(new AppKey(record.packageName, record.signatureDigest))))
                .build()).hasAsset(true).build();
        connection.writeMessage(announceMessage);
        File assetFile = createAssetFile(asset.getDigest());
        String fileName = calculateDigest(announceMessage.encode());
        FileInputStream fis = new FileInputStream(assetFile);
        byte[] arr = new byte[12215];
        ByteString lastPiece = null;
        int c = 0;
        while ((c = fis.read(arr)) > 0) {
            if (lastPiece != null) {
                connection.writeMessage(new RootMessage.Builder().filePiece(new FilePiece(fileName, false, lastPiece, null)).build());
            }
            lastPiece = ByteString.of(arr, 0, c);
        }
        connection.writeMessage(new RootMessage.Builder().filePiece(new FilePiece(fileName, true, lastPiece, asset.getDigest())).build());
    }

    public void addAssetToDatabase(Asset asset, List<AppKey> appKeys) {
        nodeDatabase.putAsset(asset, false);
        for (AppKey appKey : appKeys) {
            nodeDatabase.allowAssetAccess(asset.getDigest(), appKey.packageName, appKey.signatureDigest);
        }
    }

    public long getCurrentSeqId(String nodeId) {
        return nodeDatabase.getCurrentSeqId(nodeId);
    }

    public void handleFilePiece(WearableConnection connection, String fileName, byte[] bytes, String finalPieceDigest) {
        File file = createAssetReceiveTempFile(fileName);
        try {
            FileOutputStream fos = new FileOutputStream(file, true);
            fos.write(bytes);
            fos.close();
        } catch (IOException e) {
            Log.w(TAG, e);
        }
        if (finalPieceDigest != null) {
            // This is a final piece. If digest matches we're so happy!
            try {
                String digest = calculateDigest(Utils.readStreamToEnd(new FileInputStream(file)));
                if (digest.equals(finalPieceDigest)) {
                    if (file.renameTo(createAssetFile(digest))) {
                        nodeDatabase.markAssetAsPresent(digest);
                        connection.writeMessage(new RootMessage.Builder().ackAsset(new AckAsset(digest)).build());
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

    public synchronized void onConnectReceived(WearableConnection connection, String configName, Connect connect) {
        if (connect.id == null || connect.id.isEmpty()) {
            try { connection.close(); } catch (IOException ignored) {}
            return;
        }
        for (ConnectionConfiguration config : getConfigurations()) {
            if (java.util.Objects.equals(config.name, configName)) {
                config.peerNodeId = connect.id;
                config.nodeId = connect.id;
                // Only the learned ID: a concurrent disable or delete must not be undone by this older copy.
                configDatabase.setNodeId(config.name, connect.id);
                config.connected = true;
            }
        }
        Log.d(TAG, "Adding connection to list of open connections: " + connection + " with connect " + connect);
        WearableConnection previous = activeConnections.put(connect.id, connection);
        if (previous != null && previous != connection) networkHandler.post(() -> {
            channels.disconnected(previous);
            failRpcs(previous);
            failInboundRpcs(previous);
        });
        // A peer on a direct link is one hop away and nearby; companion SDKs map isNearby to the Bluetooth state.
        onPeerConnected(new NodeParcelable(connect.id, connect.name, 0, true));
        // Fetch missing assets
        Cursor cursor = nodeDatabase.listMissingAssets();
        if (cursor != null) {
            while (cursor.moveToNext()) {
                try {
                    Log.d(TAG, "Fetch for " + cursor.getString(12));
                    connection.writeMessage(new RootMessage.Builder()
                            .fetchAsset(new FetchAsset.Builder()
                                    .assetName(cursor.getString(12))
                                    .packageName(cursor.getString(1))
                                    .signatureDigest(cursor.getString(2))
                                    .permission(false)
                                    .build()).build());
                } catch (IOException e) {
                    Log.w(TAG, e);
                    closeConnection(connect.id, connection);
                    break;
                }
            }
            cursor.close();
        }
    }

    public synchronized void onDisconnectReceived(WearableConnection connection, Connect connect) {
        if (connect.id == null || !activeConnections.remove(connect.id, connection)) return;
        networkHandler.post(() -> {
            channels.disconnected(connection);
            failRpcs(connection);
            failInboundRpcs(connection);
        });
        for (ConnectionConfiguration config : getConfigurations()) {
            if (connect.id.equals(config.peerNodeId)) config.connected = false;
        }
        Log.d(TAG, "Removing connection from list of open connections: " + connection);
        onPeerDisconnected(new NodeParcelable(connect.id, connect.name));
    }

    public synchronized List<NodeParcelable> getConnectedNodesParcelableList() {
        List<NodeParcelable> nodes = new ArrayList<NodeParcelable>();
        for (Node connectedNode : connectedNodes) {
            nodes.add(new NodeParcelable(connectedNode));
        }
        return nodes;
    }

    interface ListenerInvoker {
        void invoke(IWearableListener listener) throws RemoteException;
    }

    private void invokeListeners(@Nullable Intent intent, ListenerInvoker invoker) {
        invokeListeners(intent, null, invoker);
    }

    private synchronized void invokeListeners(@Nullable Intent intent, @Nullable String channelToken, ListenerInvoker invoker) {
        for (String packageName : new ArrayList<>(listeners.keySet())) {
            if (intent != null && intent.getPackage() != null && !intent.getPackage().equals(packageName)) continue;
            List<ListenerInfo> listeners = this.listeners.get(packageName);
            if (listeners == null) continue;
            for (int i = 0; i < listeners.size(); i++) {
                if (listeners.get(i).channelToken != null && !listeners.get(i).channelToken.equals(channelToken)) continue;
                boolean filterMatched = false;
                if (intent != null) {
                    for (IntentFilter filter : listeners.get(i).filters) {
                        filterMatched |= filter.match(context.getContentResolver(), intent, false, TAG) > 0;
                    }
                }
                if (filterMatched || listeners.get(i).filters.length == 0) {
                    try {
                        invoker.invoke(listeners.get(i).listener);
                    } catch (RemoteException e) {
                        Log.w(TAG, "Registered listener at package " + packageName + " failed, removing.");
                        listeners.remove(i);
                        i--;
                    }
                }
            }
            if (listeners.isEmpty()) {
                this.listeners.remove(packageName);
            }
        }
        // Node events go to every live listener; only events addressed to one package may wake its listener service.
        if (intent != null && intent.getPackage() != null) {
            Intent serviceIntent = intent;
            if ("com.google.android.gms.wearable.MESSAGE_RECEIVED".equals(intent.getAction())) {
                android.content.pm.ResolveInfo service = context.getPackageManager().resolveService(intent, 0);
                if (service == null) {
                    // Legacy listener declarations subscribe to every message without a URI filter.
                    serviceIntent = new Intent("com.google.android.gms.wearable.BIND_LISTENER").setPackage(intent.getPackage());
                    service = context.getPackageManager().resolveService(serviceIntent, 0);
                }
                if (service == null || service.serviceInfo == null || !service.serviceInfo.exported
                        || !intent.getPackage().equals(service.serviceInfo.packageName)) return;
            }
            try {
                invoker.invoke(RemoteListenerProxy.get(context, serviceIntent, IWearableListener.class, "com.google.android.gms.wearable.BIND_LISTENER"));
            } catch (RemoteException e) {
                Log.w(TAG, "Failed to deliver message received to " + intent, e);
            }
        }
    }

    private void notifyCapabilityChanged(DataItemRecord record) {
        if (!org.microg.gms.common.Constants.GMS_PACKAGE_NAME.equals(record.packageName)
                || !org.microg.gms.common.Constants.GMS_PACKAGE_SIGNATURE_SHA1.equals(record.signatureDigest)
                || getLocalNodeId().equals(record.dataItem.host)) return;
        List<String> segments = Uri.parse(record.dataItem.path).getPathSegments();
        if (segments.size() != 4 || !"capabilities".equals(segments.get(0))) return;
        String owner = segments.get(1);
        if (!segments.get(2).equals(PackageUtils.firstSignatureDigest(context, owner))) return;
        String capability = segments.get(3);
        com.google.android.gms.wearable.internal.CapabilityInfoParcelable info =
                new CapabilityManager(context, this, owner).getCapability(capability, CapabilityManager.FILTER_REACHABLE);
        Intent intent = new Intent("com.google.android.gms.wearable.CAPABILITY_CHANGED");
        intent.setPackage(owner);
        intent.setData(new Uri.Builder().scheme("wear").authority(record.dataItem.host).path("/" + capability).build());
        invokeListeners(intent, listener -> listener.onConnectedCapabilityChanged(info));
    }

    private void notifyPeerCapabilities(String nodeId) {
        try (Cursor cursor = nodeDatabase.getDataItemsForDataHolderByHostAndPath(
                org.microg.gms.common.Constants.GMS_PACKAGE_NAME,
                org.microg.gms.common.Constants.GMS_PACKAGE_SIGNATURE_SHA1, nodeId, "/capabilities/")) {
            while (cursor.moveToNext()) {
                DataItemRecord record = new DataItemRecord();
                record.packageName = org.microg.gms.common.Constants.GMS_PACKAGE_NAME;
                record.signatureDigest = org.microg.gms.common.Constants.GMS_PACKAGE_SIGNATURE_SHA1;
                Uri uri = Uri.parse(cursor.getString(cursor.getColumnIndexOrThrow("path")));
                record.dataItem = new DataItemInternal(nodeId, uri.getPath());
                notifyCapabilityChanged(record);
            }
        }
    }

    private static final String NODE_CHANGED = "com.google.android.gms.wearable.NODE_CHANGED";

    private static Intent nodeChanged(@Nullable String nodeId) {
        Uri.Builder uri = new Uri.Builder().scheme("wear");
        if (nodeId != null) uri.authority(nodeId); else uri.authority("").path("/");
        return new Intent(NODE_CHANGED, uri.build());
    }

    public void onPeerConnected(NodeParcelable node) {
        Log.d(TAG, "onPeerConnected: " + node);
        invokeListeners(nodeChanged(node.getId()), listener -> listener.onPeerConnected(node));
        addConnectedNode(node);
        notifyPeerCapabilities(node.getId());
    }

    public void onPeerDisconnected(NodeParcelable node) {
        Log.d(TAG, "onPeerDisconnected: " + node);
        invokeListeners(nodeChanged(node.getId()), listener -> listener.onPeerDisconnected(node));
        removeConnectedNode(node.getId());
        notifyPeerCapabilities(node.getId());
    }

    public void onConnectedNodes(List<NodeParcelable> nodes) {
        Log.d(TAG, "onConnectedNodes: " + nodes);
        invokeListeners(nodeChanged(null), listener -> listener.onConnectedNodes(nodes));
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

    private String fixHost(String host, boolean nothingToLocal) {
        if (TextUtils.isEmpty(host) && nothingToLocal) return getLocalNodeId();
        if (TextUtils.isEmpty(host)) return null;
        if (host.equals("local")) return getLocalNodeId();
        return host;
    }

    public DataHolder getDataItemsByUriAsHolder(Uri uri, String packageName) {
        String firstSignature;
        try {
            firstSignature = PackageUtils.firstSignatureDigest(context, packageName);
        } catch (Exception e) {
            return null;
        }
        Cursor dataHolderItems = nodeDatabase.getDataItemsForDataHolderByHostAndPath(packageName, firstSignature, fixHost(uri.getHost(), false), uri.getPath());
        DataHolder dataHolder = new DataHolder(dataHolderItems, 0, null);
        Log.d(TAG, "Returning data holder of size " + dataHolder.getCount() + " for query " + uri);
        return dataHolder;
    }

    public synchronized void addListener(String packageName, IWearableListener listener, IntentFilter[] filters, String channelToken) {
        if (!listeners.containsKey(packageName)) {
            listeners.put(packageName, new ArrayList<ListenerInfo>());
        }
        listeners.get(packageName).add(new ListenerInfo(listener, filters == null ? new IntentFilter[0] : filters, channelToken));
    }

    public synchronized void removeListener(IWearableListener listener) {
        for (List<ListenerInfo> list : listeners.values()) {
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).listener.equals(listener)) {
                    list.remove(i);
                    i--;
                }
            }
        }
    }

    public void openChannel(String owner, String node, String path, IWearableCallbacks callback) throws RemoteException {
        channels.open(owner, node, path, callback);
    }

    public int closeChannel(String owner, String token, int error) { return channels.close(owner, token, error); }

    public ParcelFileDescriptor channelInput(String owner, String token, IChannelStreamCallbacks callback) throws IOException {
        return channels.input(owner, token, callback);
    }

    public ParcelFileDescriptor channelOutput(String owner, String token, IChannelStreamCallbacks callback) throws IOException {
        return channels.output(owner, token, callback);
    }

    public void receiveChannelFile(String owner, String token, ParcelFileDescriptor fd) throws IOException {
        channels.receiveFile(owner, token, fd);
    }

    public void sendChannelFile(String owner, String token, ParcelFileDescriptor fd, long offset, long length) throws IOException {
        channels.sendFile(owner, token, fd, offset, length);
    }

    boolean isConnected(String node) { return activeConnections.containsKey(node); }

    WearableConnection getActiveConnection(String node) { return activeConnections.get(node); }

    /** Channel frames stay on the connection that carries the channel, never on a replacement. */
    void sendChannel(WearableConnection connection, String node, Request request) throws IOException {
        if (activeConnections.get(node) != connection) throw new IOException("Target node disconnected");
        connection.writeMessage(new RootMessage.Builder().channelRequest(request).build());
    }

    void receiveChannel(WearableConnection connection, String peer, Request request) {
        networkHandler.post(() -> {
            try { channels.receive(connection, peer, request); }
            catch (IOException e) { Log.w(TAG, "Invalid channel packet", e); closeConnection(peer, connection); }
        });
    }

    void channelEvent(String owner, ChannelEventParcelable event) {
        Intent intent = new Intent("com.google.android.gms.wearable.CHANNEL_EVENT");
        intent.setPackage(owner);
        intent.setData(new Uri.Builder().scheme("wear").authority(event.channel.nodeId).path(event.channel.path).build());
        invokeListeners(intent, event.channel.token, listener -> listener.onChannelEvent(event));
    }

    public void enableConnection(String name) {
        configDatabase.setEnabledState(name, true);
        configurationsUpdated = true;
        refreshConnections();
    }

    public void disableConnection(String name) {
        configDatabase.setEnabledState(name, false);
        configurationsUpdated = true;
        refreshConnections();
    }

    public void deleteConnection(String name) {
        configDatabase.deleteConfiguration(name);
        configurationsUpdated = true;
        refreshConnections();
    }

    public void createConnection(ConnectionConfiguration config) {
        // The remote node ID is learned from its Connect message, not our identity.
        Log.d(TAG, "putConfig[nyp]: " + config);
        configDatabase.putConfiguration(config);
        configurationsUpdated = true;
        refreshConnections();
    }

    private void refreshConnections() {
        networkHandler.post(() -> {
            bluetooth.refresh();
            refreshTcpConnection();
        });
    }

    /** Emulator sockets are loopback-only and share the network handler's lifecycle. */
    private void refreshTcpConnection() {
        ConnectionConfiguration desired = null;
        for (ConnectionConfiguration config : configDatabase.getAllConfigurations()) {
            if (config.enabled && config.type == 2 && config.role == 2) {
                if (desired == null) desired = config;
                if (java.util.Objects.equals(config.name, tcpConfigName)) {
                    desired = config;
                    break;
                }
            }
        }
        if (sct != null && (desired == null || !java.util.Objects.equals(desired.name, tcpConfigName)
                || !sct.isAlive())) {
            // The listener's disconnect callback removes only its own live node connection.
            sct.close();
            sct = null;
            tcpConfigName = null;
        }
        if (sct == null && desired != null) {
            Log.d(TAG, "Starting emulator server on :" + WEAR_TCP_PORT);
            sct = SocketConnectionThread.serverListen(WEAR_TCP_PORT, new MessageHandler(context, this, desired));
            tcpConfigName = desired.name;
            sct.start();
        }
    }

    public int deleteDataItems(Uri uri, String packageName) {
        return deleteDataItems(packageName, PackageUtils.firstSignatureDigest(context, packageName), fixHost(uri.getHost(), false), uri.getPath());
    }

    int deleteDataItems(String packageName, String signatureDigest, String host, String path) {
        List<DataItemRecord> records = nodeDatabase.deleteDataItems(packageName, signatureDigest, host, path);
        for (DataItemRecord record : records) {
            syncRecordToAll(record);
        }
        return records.size();
    }

    Cursor getCapabilityItems(String ownerPackage, String ownerSignature, String path) {
        return nodeDatabase.getDataItemsForDataHolderByHostAndPath(ownerPackage, ownerSignature, null, path);
    }

    boolean receivePhoneFinder(WearableConnection connection, String peerNodeId, Request request) {
        return ringPhone.receive(connection, peerNodeId, request,
                () -> activeConnections.get(peerNodeId) == connection);
    }

    public void sendMessageReceived(String packageName, String signatureDigest, MessageEventParcelable messageEvent) {
        if (TextUtils.isEmpty(packageName) || TextUtils.isEmpty(signatureDigest)
                || !signatureDigest.equals(PackageUtils.firstSignatureDigest(context, packageName))) {
            Log.w(TAG, "Rejected message for mismatched application identity");
            return;
        }
        Log.d(TAG, "onMessageReceived: " + messageEvent);
        Intent intent = new Intent("com.google.android.gms.wearable.MESSAGE_RECEIVED");
        intent.setPackage(packageName);
        intent.setData(new Uri.Builder().scheme("wear").authority(messageEvent.sourceNodeId).path(messageEvent.getPath()).build());
        invokeListeners(intent, listener -> listener.onMessageReceived(messageEvent));
    }

    public void receiveRpcRequest(WearableConnection connection, String peerNodeId, Request request) {
        if (!TextUtils.isEmpty(request.targetNodeId) && !getLocalNodeId().equals(request.targetNodeId)) return;
        final MessageEventParcelable messageEvent = new MessageEventParcelable();
        messageEvent.data = request.rawData != null ? request.rawData.toByteArray() : null;
        messageEvent.path = request.path;
        int requestId = request.requestId != null ? request.requestId : 0;
        int generation = request.generation != null ? request.generation : 0;
        messageEvent.requestId = requestId + 31 * (generation + 527);
        messageEvent.sourceNodeId = TextUtils.isEmpty(request.sourceNodeId) ? peerNodeId : request.sourceNodeId;

        final String packageName = request.packageName;
        final String signatureDigest = request.signatureDigest;
        final String path = request.path;
        final String targetNodeId = messageEvent.sourceNodeId;
        final int senderRequestId = messageEvent.requestId;
        final int deliveryMode = request.deliveryMode != null ? request.deliveryMode : 0;
        final IRpcResponseCallback callback = new IRpcResponseCallback.Stub() {
            private final AtomicBoolean done = new AtomicBoolean();

            @Override
            public void onResponse(boolean success, byte[] data) {
                if (!done.compareAndSet(false, true)) return;
                if (pendingInboundRpcs.remove(this) != connection) return;
                if (!success) {
                    Log.w(TAG, "RPC service failed for " + path);
                    return;
                }
                Request response = new Request.Builder()
                        .requestId(0)
                        .generation(0)
                        .packageName(packageName)
                        .signatureDigest(signatureDigest)
                        .targetNodeId(targetNodeId)
                        .sourceNodeId(getLocalNodeId())
                        .path(path)
                        .senderRequestId(senderRequestId)
                        .deliveryMode(deliveryMode)
                        .rawData(data != null ? ByteString.of(data) : ByteString.EMPTY)
                        .build();
                try {
                    connection.writeMessage(new RootMessage.Builder().rpcResponse(response).build());
                } catch (IOException e) {
                    Log.w(TAG, "Failed to write RPC response", e);
                }
            }
        };
        pendingInboundRpcs.put(callback, connection);
        networkHandler.postDelayed(() -> pendingInboundRpcs.remove(callback), RPC_TIMEOUT_MILLIS);
        Intent intent = new Intent("com.google.android.gms.wearable.REQUEST_RECEIVED");
        intent.setData(new Uri.Builder().scheme("wear").authority(messageEvent.sourceNodeId).path(messageEvent.path).build());
        boolean delivered = dispatchRpcRequest(intent, messageEvent, callback);
        // Manifest listeners need not register a live Binder before a request arrives.
        // Unlike companion RPC registrations, these belong to the requesting app identity.
        if (!delivered && !TextUtils.isEmpty(packageName) && !TextUtils.isEmpty(signatureDigest)
                && signatureDigest.equals(PackageUtils.firstSignatureDigest(context, packageName))) {
            intent.setPackage(packageName);
            android.content.pm.ResolveInfo service = context.getPackageManager().resolveService(intent, 0);
            if (service != null && service.serviceInfo != null && service.serviceInfo.exported) {
                try {
                    getListener(packageName, intent.getAction(), intent.getData()).onRpcRequest(messageEvent, callback);
                    delivered = true;
                } catch (RemoteException e) {
                    Log.w(TAG, "Failed to deliver RPC request to " + packageName, e);
                }
            }
        }
        if (!delivered) {
            pendingInboundRpcs.remove(callback);
            Log.w(TAG, "No registered RPC service for " + path + " from " + messageEvent.sourceNodeId);
        }
    }

    private synchronized boolean dispatchRpcRequest(Intent intent, MessageEventParcelable messageEvent, IRpcResponseCallback callback) {
        boolean delivered = false;
        for (String packageName : new ArrayList<>(listeners.keySet())) {
            List<ListenerInfo> packageListeners = listeners.get(packageName);
            if (packageListeners == null) continue;
            for (int i = 0; i < packageListeners.size(); i++) {
                ListenerInfo info = packageListeners.get(i);
                if (info.channelToken != null) continue;
                boolean filterMatched = false;
                for (IntentFilter filter : info.filters) {
                    filterMatched |= filter.match(context.getContentResolver(), intent, false, TAG) > 0;
                }
                if (!filterMatched) continue;
                try {
                    info.listener.onRpcRequest(messageEvent, callback);
                    delivered = true;
                } catch (RemoteException e) {
                    Log.w(TAG, "Registered RPC service at package " + packageName + " failed, removing.");
                    packageListeners.remove(i);
                    i--;
                }
            }
            if (packageListeners.isEmpty()) listeners.remove(packageName);
        }
        return delivered;
    }

    private void failInboundRpcs(WearableConnection connection) {
        for (Map.Entry<IRpcResponseCallback, WearableConnection> entry : pendingInboundRpcs.entrySet()) {
            if (entry.getValue() == connection) pendingInboundRpcs.remove(entry.getKey());
        }
    }

    public DataItemRecord getDataItemByUri(Uri uri, String packageName) {
        Cursor cursor = nodeDatabase.getDataItemsByHostAndPath(packageName, PackageUtils.firstSignatureDigest(context, packageName), fixHost(uri.getHost(), true), uri.getPath());
        DataItemRecord record = null;
        if (cursor != null) {
            if (cursor.moveToNext()) {
                record = DataItemRecord.fromCursor(cursor);
            }
            cursor.close();
        }
        Log.d(TAG, "getDataItem: " + record);
        return record;
    }

    private IWearableListener getListener(String packageName, String action, Uri uri) {
        Intent intent = new Intent(action);
        intent.setPackage(packageName);
        intent.setData(uri);

        return RemoteListenerProxy.get(context, intent, IWearableListener.class, "com.google.android.gms.wearable.BIND_LISTENER");
    }

    /** Tears down the connection that failed; a replacement registered for the same node stays active. */
    private void closeConnection(String nodeId, WearableConnection connection) {
        boolean active = activeConnections.remove(nodeId, connection);
        try {
            connection.close();
        } catch (IOException e1) {
            Log.w(TAG, e1);
        }
        if (sct != null && connection == sct.getWearableConnection()) {
            sct.close();
            sct = null;
        }
        // Channel cleanup takes the ChannelManager monitor; callers may hold this one.
        networkHandler.post(() -> {
            channels.disconnected(connection);
            failRpcs(connection);
            failInboundRpcs(connection);
        });
        if (!active) return;
        for (ConnectionConfiguration config : getConfigurations()) {
            if (nodeId.equals(config.nodeId) || nodeId.equals(config.peerNodeId)) {
                config.connected = false;
            }
        }
        onPeerDisconnected(new NodeParcelable(nodeId, "Wear device"));
        Log.d(TAG, "Closed connection to " + nodeId + " on error");
    }

    public int sendMessage(String packageName, String targetNodeId, String path, byte[] data) {
        if (activeConnections.containsKey(targetNodeId)) {
            WearableConnection connection = activeConnections.get(targetNodeId);
            RpcHelper.RpcConnectionState state = rpcHelper.useConnectionState(packageName, targetNodeId, path);
            try {
                connection.writeMessage(new RootMessage.Builder().rpcRequest(new Request.Builder()
                        .targetNodeId(targetNodeId)
                        .path(path)
                        .unknown5(0)
                        .rawData(ByteString.of(data))
                        .packageName(packageName)
                        .signatureDigest(PackageUtils.firstSignatureDigest(context, packageName))
                        .sourceNodeId(getLocalNodeId())
                        .generation(state.generation)
                        .requestId(state.lastRequestId)
                        .build()).build());
            } catch (IOException e) {
                Log.w(TAG, "Error while writing, closing link", e);
                closeConnection(targetNodeId, connection);
                return -1;
            }
            return state.combinedRequestId();
        }
        Log.d(TAG, targetNodeId + " seems not reachable");
        return -1;
    }
    public interface RpcCallback {
        void complete(int status, int requestId, byte[] data);
    }

    public void sendRequest(String packageName, String nodeId, String path, byte[] data, int messageOption, RpcCallback callback) {
        networkHandler.post(() -> {
            WearableConnection connection = activeConnections.get(nodeId);
            if (connection == null) {
                callback.complete(4000, -1, new byte[0]);
                return;
            }
            RpcHelper.RpcConnectionState state = rpcHelper.useConnectionState(packageName, nodeId, path, messageOption,
                    id -> isRpcIdInUse(connection, id));
            int requestId = state.combinedRequestId();
            int deliveryMode = messageOption == 1 ? 2 : 1;
            Request request = new Request.Builder().requestId(state.lastRequestId).generation(state.generation)
                    .packageName(packageName).signatureDigest(PackageUtils.firstSignatureDigest(context, packageName))
                    .targetNodeId(nodeId).sourceNodeId(getLocalNodeId()).unknown5(0).path(path)
                    .rawData(data == null ? null : ByteString.of(data)).expectsResponse(true).deliveryMode(deliveryMode).build();
            PendingRpc pending = new PendingRpc(requestId, connection, nodeId, packageName, request.signatureDigest, path, callback);
            pendingRpcs.computeIfAbsent(requestId, ignored -> new ArrayList<>()).add(pending);
            networkHandler.postDelayed(pending, RPC_TIMEOUT_MILLIS);
            try {
                connection.writeMessage(new RootMessage.Builder().rpcResponse(request).build());
            } catch (IOException e) {
                Log.w(TAG, "Error writing RPC request, closing link", e);
                pending.complete(8, new byte[0]);
                closeConnection(nodeId, connection);
            }
        });
    }

    private boolean isRpcIdInUse(WearableConnection connection, int requestId) {
        Set<Integer> expired = expiredRpcIds.get(connection);
        if (expired != null && expired.contains(requestId)) return true;
        List<PendingRpc> requests = pendingRpcs.get(requestId);
        if (requests == null) return false;
        for (PendingRpc pending : requests) {
            if (pending.connection == connection) return true;
        }
        return false;
    }

    void receiveRpcResponse(WearableConnection connection, String peer, Request response) {
        networkHandler.post(() -> {
            if (response.senderRequestId == null) return;
            Set<Integer> expired = expiredRpcIds.get(connection);
            if (expired != null && expired.contains(response.senderRequestId)) {
                Log.d(TAG, "Dropping late RPC response id: " + response.senderRequestId);
                return;
            }
            List<PendingRpc> requests = pendingRpcs.get(response.senderRequestId);
            if (requests == null) return;
            PendingRpc match = null;
            for (PendingRpc pending : requests) {
                if (pending.connection != connection || !pending.nodeId.equals(peer)
                        || (!TextUtils.isEmpty(response.sourceNodeId) && !pending.nodeId.equals(response.sourceNodeId))
                        || (!TextUtils.isEmpty(response.targetNodeId) && !getLocalNodeId().equals(response.targetNodeId))
                        || !pending.packageName.equals(response.packageName) || !pending.path.equals(response.path)
                        || !pending.signatureDigest.equals(response.signatureDigest)) continue;
                // Stock may reset the response's MessageOptions to mode 0 (attn.a), so it cannot disambiguate IDs.
                if (match != null) {
                    Log.w(TAG, "Ambiguous RPC response id: " + response.senderRequestId);
                    return;
                }
                match = pending;
            }
            if (match != null) match.complete(0, response.rawData == null ? new byte[0] : response.rawData.toByteArray());
        });
    }

    private void failRpcs(WearableConnection connection) {
        for (List<PendingRpc> requests : new ArrayList<>(pendingRpcs.values())) {
            for (PendingRpc pending : new ArrayList<>(requests)) {
                if (pending.connection == connection) pending.complete(4000, new byte[0]);
            }
        }
        expiredRpcIds.remove(connection);
    }

    private final class PendingRpc implements Runnable {
        final int requestId;
        final WearableConnection connection;
        final String nodeId, packageName, signatureDigest, path;
        final RpcCallback callback;

        PendingRpc(int requestId, WearableConnection connection, String nodeId, String packageName, String signatureDigest,
                   String path, RpcCallback callback) {
            this.requestId = requestId;
            this.connection = connection;
            this.nodeId = nodeId;
            this.packageName = packageName;
            this.signatureDigest = signatureDigest;
            this.path = path;
            this.callback = callback;
        }

        void complete(int status, byte[] data) {
            List<PendingRpc> requests = pendingRpcs.get(requestId);
            if (requests == null || !requests.remove(this)) return;
            if (requests.isEmpty()) pendingRpcs.remove(requestId);
            networkHandler.removeCallbacks(this);
            callback.complete(status, status == 0 ? requestId : -1, data);
        }

        @Override public void run() {
            Set<Integer> expired = expiredRpcIds.get(connection);
            if (expired == null) expiredRpcIds.put(connection, expired = new HashSet<>());
            expired.add(requestId);
            complete(15, new byte[0]);
        }
    }


    public void stop() {
        try {
            this.networkHandlerLock.await();
            this.networkHandler.post(() -> {
                staticCapabilities.close();
                channels.stop();
                bluetooth.close();
                if (sct != null) sct.close();
                for (Map.Entry<String, WearableConnection> connection : activeConnections.entrySet()) {
                    closeConnection(connection.getKey(), connection.getValue());
                }
                for (List<PendingRpc> requests : new ArrayList<>(pendingRpcs.values())) {
                    for (PendingRpc pending : new ArrayList<>(requests)) pending.complete(4000, new byte[0]);
                }
                pendingInboundRpcs.clear();
                // Deliver the channel events queued by shutdown before the loop ends.
                networkHandler.getLooper().quitSafely();
            });
        } catch (InterruptedException e) {
            Log.w(TAG, e);
        }
    }

    private class ListenerInfo {
        private IWearableListener listener;
        private IntentFilter[] filters;
        private String channelToken;

        private ListenerInfo(IWearableListener listener, IntentFilter[] filters, String channelToken) {
            this.listener = listener;
            this.filters = filters;
            this.channelToken = channelToken;
        }
    }
}
