/*
 * Copyright (C) 2013-2019 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.text.TextUtils;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.Nullable;

import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.CapabilityApi;
import com.google.android.gms.wearable.ChannelApi;
import com.google.android.gms.wearable.ConnectionConfiguration;
import com.google.android.gms.wearable.DataApi;
import com.google.android.gms.wearable.DataMap;
import com.google.android.gms.wearable.MessageOptions;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.PutDataMapRequest;
import com.google.android.gms.wearable.PutDataRequest;
import com.google.android.gms.wearable.WearableStatusCodes;
import com.google.android.gms.wearable.internal.CapabilityInfoParcelable;
import com.google.android.gms.wearable.internal.ChannelEventParcelable;
import com.google.android.gms.wearable.internal.IRpcResponseCallback;
import com.google.android.gms.wearable.internal.IWearableCallbacks;
import com.google.android.gms.wearable.internal.IWearableListener;
import com.google.android.gms.wearable.internal.MessageEventParcelable;
import com.google.android.gms.wearable.internal.NodeParcelable;
import com.google.android.gms.wearable.internal.PackageStorageInfoParcelable;
import com.google.android.gms.wearable.internal.SendRequestResponse;
import com.google.android.gms.wearable.internal.StorageInfoResponse;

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
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.lang.ref.WeakReference;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import okio.ByteString;

public class WearableImpl {

    private static final String TAG = "GmsWear";
    private static final int WEAR_TCP_PORT = 5601;
    private static final int ASSET_PIECE_BYTES = 12215;
    private static final long RPC_REQUEST_TIMEOUT_MS = 30000L;

    private static volatile WeakReference<WearableImpl> instanceRef;

    private final Context context;
    private final NodeDatabaseHelper nodeDatabase;
    private final ConfigurationDatabaseHelper configDatabase;
    private final Map<String, List<ListenerInfo>> listeners = new HashMap<String, List<ListenerInfo>>();
    private final Set<Node> connectedNodes = Collections.synchronizedSet(new LinkedHashSet<Node>());
    private final ConcurrentMap<String, WearableConnection> activeConnections = new ConcurrentHashMap<String, WearableConnection>();
    private final ConcurrentMap<Integer, PendingRpcRequest> pendingRpcRequests = new ConcurrentHashMap<Integer, PendingRpcRequest>();
    private final RpcHelper rpcHelper;
    private final ClockworkNodePreferences clockworkNodePreferences;
    private final Handler mainHandler;
    private final HandlerThread networkThread;
    public final Handler networkHandler;
    private final ChannelManager channelManager;
    private final BluetoothConnectionManager bluetoothConnectionManager;
    private final WearMediaBridgeController mediaBridgeController;

    private SocketConnectionThread sct;
    private ConnectionConfiguration[] configurations;
    private boolean configurationsUpdated = false;
    private volatile boolean cloudSyncEnabled = false;
    private volatile boolean cloudSyncOptInDone = true;

    public WearableImpl(Context context, NodeDatabaseHelper nodeDatabase, ConfigurationDatabaseHelper configDatabase) {
        this.context = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        this.nodeDatabase = nodeDatabase;
        this.configDatabase = configDatabase;
        this.clockworkNodePreferences = new ClockworkNodePreferences(context);
        this.rpcHelper = new RpcHelper(context);
        this.mainHandler = new Handler(Looper.getMainLooper());
        this.networkThread = new HandlerThread("GmsWearNetwork");
        this.networkThread.start();
        this.networkHandler = new Handler(this.networkThread.getLooper());
        this.channelManager = new ChannelManager(this, mainHandler);
        this.bluetoothConnectionManager = new BluetoothConnectionManager(context, this, networkHandler);
        this.mediaBridgeController = new WearMediaBridgeController(context, this, mainHandler);
        instanceRef = new WeakReference<WearableImpl>(this);
        this.networkHandler.post(this::refreshConfiguredTransports);
    }

    @Nullable
    public static WearableImpl getInstance() {
        WeakReference<WearableImpl> ref = instanceRef;
        return ref != null ? ref.get() : null;
    }

    public NodeDatabaseHelper getNodeDatabase() {
        return nodeDatabase;
    }

    public ChannelManager getChannelManager() {
        return channelManager;
    }

    public BluetoothConnectionManager getBluetoothConnectionManager() {
        return bluetoothConnectionManager;
    }

    public WearMediaBridgeController getMediaBridgeController() {
        return mediaBridgeController;
    }

    @Nullable
    public WearableConnection getActiveConnection(String nodeId) {
        return nodeId != null ? activeConnections.get(nodeId) : null;
    }

    public String getLocalNodeId() {
        return clockworkNodePreferences.getLocalNodeId();
    }

    @Nullable
    public String resolvePackageSignatureDigest(String packageName, @Nullable String fallbackIfOwnPackage) {
        if (TextUtils.isEmpty(packageName)) return null;
        try {
            String sig = PackageUtils.firstSignatureDigest(context, packageName);
            if (!TextUtils.isEmpty(sig)) return sig;
        } catch (Exception ignored) {
        }
        if (packageName.equals(context.getPackageName()) && !TextUtils.isEmpty(fallbackIfOwnPackage)) {
            return fallbackIfOwnPackage;
        }
        return null;
    }

    private String ownSignatureDigest() {
        String sig = resolvePackageSignatureDigest(context.getPackageName(), "0000000000000000000000000000000000000000");
        return sig != null ? sig : "0000000000000000000000000000000000000000";
    }

    public void putInternalDataMap(String path, DataMap dataMap) {
        if (TextUtils.isEmpty(path) || dataMap == null) return;
        final String normalizedPath = path.startsWith("/") ? path : ("/" + path);
        networkHandler.post(() -> {
            PutDataMapRequest req = PutDataMapRequest.create(normalizedPath);
            req.getDataMap().putAll(dataMap);
            PutDataRequest putReq = req.asPutDataRequest();
            DataItemInternal item = new DataItemInternal(getLocalNodeId(), normalizedPath);
            item.data = putReq.getData();
            DataItemRecord record = putDataItem(context.getPackageName(), ownSignatureDigest(), getLocalNodeId(), item);
            syncRecordToAll(record);
        });
    }

    public void deleteInternalDataItem(String path) {
        if (TextUtils.isEmpty(path)) return;
        final String normalizedPath = path.startsWith("/") ? path : ("/" + path);
        networkHandler.post(() -> {
            Uri uri = Uri.parse("wear://" + getLocalNodeId() + normalizedPath);
            List<DataItemRecord> records = nodeDatabase.deleteDataItems(
                    context.getPackageName(),
                    ownSignatureDigest(),
                    getLocalNodeId(),
                    normalizedPath,
                    DataApi.FILTER_LITERAL
            );
            for (DataItemRecord record : records) {
                syncRecordToAll(record);
            }
        });
    }

    public boolean handleInternalBridgeRpc(@Nullable String packageName, @Nullable String path, @Nullable byte[] payload) {
        if (WearNotificationBridgeService.isNotificationControlPath(path)) {
            WearNotificationBridgeService notifBridge = WearNotificationBridgeService.getInstance();
            return notifBridge != null && notifBridge.handleRemoteCommand(path, payload);
        }
        if (WearMediaBridgeController.isMediaControlPath(path)) {
            return mediaBridgeController.handleRemoteCommand(payload);
        }
        return false;
    }

    private synchronized void refreshConfiguredTransports() {
        ConnectionConfiguration serverConfig = null;
        for (ConnectionConfiguration cfg : getConfigurations()) {
            if (cfg != null && cfg.enabled
                    && ("server".equals(cfg.name)
                    || (cfg.role == ConnectionConfiguration.ROLE_SERVER
                    && (cfg.type == ConnectionConfiguration.TYPE_NETWORK || cfg.type == 0)))) {
                serverConfig = cfg;
                break;
            }
        }
        if (serverConfig != null && sct == null) {
            Log.d(TAG, "Starting TCP server on :" + WEAR_TCP_PORT);
            sct = SocketConnectionThread.serverListen(WEAR_TCP_PORT, new MessageHandler(context, this, serverConfig));
            sct.start();
        } else if (serverConfig == null && sct != null) {
            sct.close();
            sct.interrupt();
            sct = null;
        }
        bluetoothConnectionManager.refresh();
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
        if (record.source.equals(getLocalNodeId())) {
            record.seqId = record.v1SeqId;
        }
        return putDataItem(record);
    }

    public DataItemRecord putDataItem(DataItemRecord record) {
        if (record == null || record.dataItem == null) return record;
        nodeDatabase.putRecord(record);
        if (!record.assetsAreReady && !record.deleted) {
            WearableConnection sourceConn = activeConnections.get(record.source);
            for (Asset asset : record.dataItem.getAssets().values()) {
                if (asset != null && asset.getDigest() != null && !nodeDatabase.hasAsset(asset)) {
                    Log.d(TAG, "Asset missing locally, requesting fetch: " + asset.getDigest());
                    requestMissingAsset(sourceConn, record.packageName, record.signatureDigest, asset.getDigest());
                }
            }
        }
        if (record.assetsAreReady || record.deleted) {
            dispatchDataChangedForRecord(record);
        }
        maybeNotifyCapabilityRecord(record);
        return record;
    }

    private void requestMissingAsset(@Nullable WearableConnection preferredConn, String packageName, String signatureDigest, String digest) {
        FetchAsset fetch = new FetchAsset.Builder()
                .assetName(digest)
                .packageName(packageName)
                .signatureDigest(signatureDigest)
                .permission(false)
                .build();
        RootMessage msg = new RootMessage.Builder().fetchAsset(fetch).build();
        if (preferredConn != null) {
            try {
                preferredConn.writeMessage(msg);
                return;
            } catch (IOException e) {
                Log.w(TAG, "Failed requesting missing asset from source peer", e);
            }
        }
        for (WearableConnection conn : activeConnections.values()) {
            try {
                conn.writeMessage(msg);
                return;
            } catch (IOException ignored) {
            }
        }
    }

    private void dispatchDataChangedForRecord(DataItemRecord record) {
        if (record.dataItem == null || record.dataItem.path == null) return;
        if (record.dataItem.path.startsWith(CapabilityManager.CAPABILITY_PATH_PREFIX)) {
            return;
        }
        Intent intent = new Intent("com.google.android.gms.wearable.DATA_CHANGED");
        intent.setPackage(record.packageName);
        intent.setData(record.dataItem.uri);
        invokeListeners(record.packageName, intent, null, null, listener -> listener.onDataChanged(record.toEventDataHolder()));
    }

    private void maybeNotifyCapabilityRecord(DataItemRecord record) {
        if (record.dataItem == null || record.dataItem.path == null) return;
        String prefix = "/capabilities/" + record.packageName + "/" + record.signatureDigest + "/";
        if (!record.dataItem.path.startsWith(prefix)) return;
        String encodedCap = record.dataItem.path.substring(prefix.length());
        if (encodedCap.isEmpty()) return;
        String capability = Uri.decode(encodedCap);
        if (resolvePackageSignatureDigest(record.packageName, null) != null) {
            CapabilityInfoParcelable info = new CapabilityManager(context, this, record.packageName)
                    .getCapabilityInfo(capability, CapabilityApi.FILTER_REACHABLE);
            notifyCapabilityChanged(record.packageName, info);
        }
    }

    public void notifyCapabilityChanged(String packageName, final CapabilityInfoParcelable capabilityInfo) {
        if (TextUtils.isEmpty(packageName) || capabilityInfo == null) return;
        Intent intent = new Intent(CapabilityApi.ACTION_CAPABILITY_CHANGED);
        intent.setPackage(packageName);
        intent.setData(Uri.parse("wear://*/" + Uri.encode(capabilityInfo.getName())));
        invokeListeners(packageName, intent, null, capabilityInfo.getName(), listener -> listener.onConnectedCapabilityChanged(capabilityInfo));
    }

    private void notifyCapabilitiesForPeerChange(String peerNodeId) {
        if (TextUtils.isEmpty(peerNodeId)) return;
        Set<String> installedPackages = new HashSet<String>(listeners.keySet());
        Cursor cursor = nodeDatabase.getReadableDatabase().rawQuery(
                "SELECT DISTINCT packageName, signatureDigest, path FROM appKeyDataItems WHERE host = ? AND path LIKE '/capabilities/%'",
                new String[]{peerNodeId});
        if (cursor != null) {
            try {
                while (cursor.moveToNext()) {
                    String pkg = cursor.getString(0);
                    String sig = cursor.getString(1);
                    String fullPath = cursor.getString(2);
                    String prefix = "/capabilities/" + pkg + "/" + sig + "/";
                    if (fullPath != null && fullPath.startsWith(prefix) && resolvePackageSignatureDigest(pkg, null) != null) {
                        String cap = Uri.decode(fullPath.substring(prefix.length()));
                        CapabilityInfoParcelable info = new CapabilityManager(context, this, pkg)
                                .getCapabilityInfo(cap, CapabilityApi.FILTER_REACHABLE);
                        notifyCapabilityChanged(pkg, info);
                    }
                    installedPackages.remove(pkg);
                }
            } finally {
                cursor.close();
            }
        }
    }

    private Asset prepareAsset(String packageName, Asset asset) {
        if (asset == null) return null;
        if (asset.getFd() != null && asset.getData() == null) {
            try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(asset.getFd())) {
                asset = Asset.createFromBytes(Utils.readStreamToEnd(in));
            } catch (IOException e) {
                Log.w(TAG, "Failed reading asset ParcelFileDescriptor", e);
            }
        } else if (asset.getUri() != null && asset.getData() == null) {
            try (InputStream in = context.getContentResolver().openInputStream(asset.getUri())) {
                if (in != null) {
                    asset = Asset.createFromBytes(Utils.readStreamToEnd(in));
                }
            } catch (IOException | SecurityException e) {
                Log.w(TAG, "Failed reading asset URI " + asset.getUri(), e);
            }
        }
        if (asset.getData() != null) {
            String digest = calculateDigest(asset.getData());
            File assetFile = createAssetFile(digest);
            boolean success = assetFile.exists();
            if (!success) {
                File tmpFile = new File(assetFile.getParent(), assetFile.getName() + "." + System.nanoTime() + ".tmp");
                try (FileOutputStream stream = new FileOutputStream(tmpFile)) {
                    stream.write(asset.getData());
                    stream.flush();
                } catch (IOException e) {
                    Log.w(TAG, "Failed writing temporary asset file", e);
                }
                if (tmpFile.exists()) {
                    success = tmpFile.renameTo(assetFile) || assetFile.exists();
                    if (!success) {
                        tmpFile.delete();
                    }
                }
            }
            if (success) {
                String sig = PackageUtils.firstSignatureDigest(context, packageName);
                if (sig != null) {
                    nodeDatabase.allowAssetAccess(digest, packageName, sig);
                }
                return Asset.createFromRef(digest);
            }
            return null;
        }
        if (!TextUtils.isEmpty(asset.getDigest()) && createAssetFile(asset.getDigest()).exists()) {
            return Asset.createFromRef(asset.getDigest());
        }
        return null;
    }

    public File createAssetFile(String digest) {
        String safeDigest = sanitizeToken(digest);
        String bucket = safeDigest.length() >= 2 ? safeDigest.substring(safeDigest.length() - 2) : "00";
        File dir = new File(new File(context.getFilesDir(), "assets"), bucket);
        dir.mkdirs();
        return new File(dir, safeDigest + ".asset");
    }

    private File createAssetReceiveTempFile(String name) {
        File dir = new File(context.getFilesDir(), "piece");
        dir.mkdirs();
        return new File(dir, sanitizePieceFileName(name));
    }

    public static String sanitizePieceFileName(String rawName) {
        if (rawName == null || rawName.isEmpty()) {
            return "piece_unnamed";
        }
        String cleaned = rawName.replaceAll("[^A-Za-z0-9._-]", "_");
        while (cleaned.contains("..")) {
            cleaned = cleaned.replace("..", "_");
        }
        if (cleaned.isEmpty() || ".".equals(cleaned)) {
            return "piece_unnamed";
        }
        return cleaned;
    }

    private static String sanitizeToken(String value) {
        if (TextUtils.isEmpty(value)) return "empty";
        return value.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    public static String calculateDigest(byte[] data) {
        return Asset.calculateDigest(data);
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
                    if (newConfiguration.name != null && newConfiguration.name.equals(configuration.name)) {
                        newConfiguration.connected = configuration.connected;
                        if (newConfiguration.peerNodeId == null) {
                            newConfiguration.peerNodeId = configuration.peerNodeId;
                        }
                        if (newConfiguration.nodeId == null) {
                            newConfiguration.nodeId = configuration.nodeId;
                        }
                        break;
                    }
                }
            }
            configurations = newConfigurations;
        }
        return configurations;
    }

    private void addConnectedNode(Node node) {
        synchronized (connectedNodes) {
            connectedNodes.remove(node);
            connectedNodes.add(node);
        }
        onConnectedNodes(getConnectedNodesParcelableList());
    }

    private void removeConnectedNode(String nodeId) {
        if (nodeId == null) return;
        synchronized (connectedNodes) {
            for (Node connectedNode : new ArrayList<Node>(connectedNodes)) {
                if (nodeId.equals(connectedNode.getId())) {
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
        if (TextUtils.isEmpty(peerNodeId) || TextUtils.isEmpty(nodeId)) return;
        Cursor cursor = nodeDatabase.getModifiedDataItems(nodeId, seqId, false);
        if (cursor != null) {
            try {
                while (cursor.moveToNext()) {
                    if (!syncRecordToPeer(peerNodeId, DataItemRecord.fromCursor(cursor))) break;
                }
            } finally {
                cursor.close();
            }
        }
    }

    public void syncRecordToAll(DataItemRecord record) {
        if (record == null) return;
        for (String nodeId : new ArrayList<String>(activeConnections.keySet())) {
            syncRecordToPeer(nodeId, record);
        }
    }

    private boolean syncRecordToPeer(String nodeId, DataItemRecord record) {
        WearableConnection conn = activeConnections.get(nodeId);
        if (conn == null) return false;
        if (!record.deleted) {
            for (Asset asset : record.dataItem.getAssets().values()) {
                if (asset == null || asset.getDigest() == null) continue;
                try {
                    sendAssetToConnection(conn, asset.getDigest(), record.packageName, record.signatureDigest);
                } catch (Exception e) {
                    Log.w(TAG, "Could not sync asset " + asset + " for " + nodeId, e);
                    closeConnection(nodeId);
                    return false;
                }
            }
        }
        try {
            SetDataItem item = record.toSetDataItem();
            conn.writeMessage(new RootMessage.Builder().setDataItem(item).build());
        } catch (Exception e) {
            Log.w(TAG, "Failed writing SetDataItem to " + nodeId, e);
            closeConnection(nodeId);
            return false;
        }
        return true;
    }

    public void handleFetchAsset(@Nullable WearableConnection conn, FetchAsset fetchAsset) {
        if (conn == null || fetchAsset == null || TextUtils.isEmpty(fetchAsset.assetName)) return;
        String digest = fetchAsset.assetName;
        if (!TextUtils.isEmpty(fetchAsset.packageName) && !TextUtils.isEmpty(fetchAsset.signatureDigest)) {
            if (!nodeDatabase.hasAssetAccess(digest, fetchAsset.packageName, fetchAsset.signatureDigest)) {
                Log.w(TAG, "Denied FetchAsset for unauthorized package " + fetchAsset.packageName + " on " + digest);
                return;
            }
        }
        File assetFile = createAssetFile(digest);
        if (!assetFile.exists()) {
            Log.d(TAG, "Requested FetchAsset not present locally: " + digest);
            return;
        }
        try {
            sendAssetToConnection(conn, digest, fetchAsset.packageName, fetchAsset.signatureDigest);
        } catch (IOException e) {
            Log.w(TAG, "Failed streaming requested asset " + digest, e);
        }
    }

    private void sendAssetToConnection(WearableConnection conn, String digest, String packageName, String signatureDigest) throws IOException {
        File assetFile = createAssetFile(digest);
        if (!assetFile.exists()) return;

        List<AppKey> keys = (!TextUtils.isEmpty(packageName) && !TextUtils.isEmpty(signatureDigest))
                ? Collections.singletonList(new AppKey.Builder().packageName(packageName).signatureDigest(signatureDigest).build())
                : Collections.<AppKey>emptyList();
        RootMessage announceMessage = new RootMessage.Builder()
                .setAsset(new SetAsset.Builder()
                        .digest(digest)
                        .appkeys(new AppKeys.Builder().appKeys(keys).build())
                        .build())
                .hasAsset(true)
                .build();
        conn.writeMessage(announceMessage);

        String fileName = calculateDigest(announceMessage.encode());
        try (FileInputStream fis = new FileInputStream(assetFile)) {
            byte[] arr = new byte[ASSET_PIECE_BYTES];
            ByteString lastPiece = null;
            int read;
            while ((read = fis.read(arr)) > 0) {
                if (lastPiece != null) {
                    conn.writeMessage(new RootMessage.Builder()
                            .filePiece(new FilePiece.Builder()
                                    .fileName(fileName)
                                    .finalPiece(false)
                                    .piece(lastPiece)
                                    .build())
                            .build());
                }
                lastPiece = ByteString.of(arr, 0, read);
            }
            if (lastPiece == null) {
                lastPiece = ByteString.EMPTY;
            }
            conn.writeMessage(new RootMessage.Builder()
                    .filePiece(new FilePiece.Builder()
                            .fileName(fileName)
                            .finalPiece(true)
                            .piece(lastPiece)
                            .digest(digest)
                            .build())
                    .build());
        }
    }

    public void addAssetToDatabase(Asset asset, List<AppKey> appKeys) {
        if (asset == null || asset.getDigest() == null) return;
        boolean fileExists = createAssetFile(asset.getDigest()).exists();
        if (asset.getData() != null && !fileExists) {
            File target = createAssetFile(asset.getDigest());
            try (FileOutputStream fos = new FileOutputStream(target)) {
                fos.write(asset.getData());
                fileExists = true;
            } catch (IOException e) {
                Log.w(TAG, "Failed persisting inline SetAsset payload", e);
            }
        }
        nodeDatabase.putAsset(asset, fileExists);
        if (appKeys != null) {
            for (AppKey appKey : appKeys) {
                if (appKey != null) {
                    nodeDatabase.allowAssetAccess(asset.getDigest(), appKey.packageName, appKey.signatureDigest);
                }
            }
        }
        if (fileExists) {
            nodeDatabase.markAssetAsPresent(asset.getDigest());
        }
    }

    public long getCurrentSeqId(String nodeId) {
        return nodeDatabase.getCurrentSeqId(nodeId);
    }

    public void handleFilePiece(WearableConnection connection, String fileName, byte[] bytes, @Nullable String finalPieceDigest) {
        File file = createAssetReceiveTempFile(fileName);
        if (bytes != null && bytes.length > 0) {
            try (FileOutputStream fos = new FileOutputStream(file, true)) {
                fos.write(bytes);
            } catch (IOException e) {
                Log.w(TAG, "Failed appending asset piece", e);
                return;
            }
        } else if (!file.exists()) {
            try {
                file.createNewFile();
            } catch (IOException e) {
                Log.w(TAG, "Failed creating empty asset piece file", e);
                return;
            }
        }
        if (finalPieceDigest != null) {
            try {
                byte[] fullBytes;
                try (FileInputStream fis = new FileInputStream(file)) {
                    fullBytes = Utils.readStreamToEnd(fis);
                }
                String digest = calculateDigest(fullBytes);
                if (digest.equals(finalPieceDigest)) {
                    File target = createAssetFile(digest);
                    if (target.exists()) {
                        file.delete();
                    } else if (!file.renameTo(target)) {
                        Log.w(TAG, "Could not move completed asset into place; deleting temp=" + file.delete());
                        return;
                    }
                    List<DataItemRecord> newlyReady = collectItemsWaitingOnAsset(digest);
                    nodeDatabase.markAssetAsPresent(digest);
                    for (DataItemRecord readyRecord : newlyReady) {
                        if (isRecordReady(readyRecord)) {
                            dispatchDataChangedForRecord(readyRecord);
                        }
                    }
                    if (connection != null) {
                        connection.writeMessage(new RootMessage.Builder()
                                .ackAsset(new AckAsset.Builder().digest(digest).build())
                                .build());
                    }
                } else {
                    Log.w(TAG, "Received asset digest mismatch (" + digest + " != " + finalPieceDigest + "); deleting temp=" + file.delete());
                }
            } catch (IOException e) {
                Log.w(TAG, "Failed finalizing received asset piece; deleting temp=" + file.delete(), e);
            }
        }
    }

    private List<DataItemRecord> collectItemsWaitingOnAsset(String digest) {
        List<DataItemRecord> waiting = new ArrayList<DataItemRecord>();
        Cursor cursor = nodeDatabase.listMissingAssets();
        if (cursor != null) {
            try {
                Set<String> seenKeys = new HashSet<String>();
                while (cursor.moveToNext()) {
                    String itemAssetDigest = cursor.getString(12);
                    if (digest.equals(itemAssetDigest)) {
                        String rowKey = cursor.getString(0);
                        if (seenKeys.add(rowKey)) {
                            waiting.add(DataItemRecord.fromCursor(cursor));
                        }
                    }
                }
            } finally {
                cursor.close();
            }
        }
        return waiting;
    }

    private boolean isRecordReady(DataItemRecord record) {
        Cursor cursor = nodeDatabase.getDataItemsByHostAndPath(
                record.packageName,
                record.signatureDigest,
                record.dataItem.host,
                record.dataItem.path
        );
        if (cursor != null) {
            try {
                if (cursor.moveToNext()) {
                    return cursor.getInt(10) != 0;
                }
            } finally {
                cursor.close();
            }
        }
        return false;
    }

    public void onConnectReceived(WearableConnection connection, String configNodeId, Connect connect) {
        if (connect == null || TextUtils.isEmpty(connect.id)) return;
        synchronized (this) {
            for (ConnectionConfiguration config : getConfigurations()) {
                boolean matches = (configNodeId != null && configNodeId.equals(config.nodeId))
                        || connect.id.equals(config.peerNodeId)
                        || (config.role == ConnectionConfiguration.ROLE_SERVER && "server".equals(config.name));
                if (matches) {
                    config.peerNodeId = connect.id;
                    if (TextUtils.isEmpty(config.nodeId)) {
                        config.nodeId = getLocalNodeId();
                    }
                    config.connected = true;
                    configDatabase.putConfiguration(config);
                }
            }
        }
        if (connection != null) {
            activeConnections.put(connect.id, connection);
        }
        String displayName = !TextUtils.isEmpty(connect.name) ? connect.name : connect.id;
        NodeParcelable peer = new NodeParcelable(connect.id, displayName, 1, true);
        onPeerConnected(peer);
        notifyCapabilitiesForPeerChange(connect.id);

        if (Build.VERSION.SDK_INT >= 21) {
            WearNotificationBridgeService notifBridge = WearNotificationBridgeService.getInstance();
            if (notifBridge != null) {
                mainHandler.post(notifBridge::syncActiveNotificationsApi21);
            }
            mainHandler.post(mediaBridgeController::refreshSessions);
        }

        if (connection != null) {
            Cursor cursor = nodeDatabase.listMissingAssets();
            if (cursor != null) {
                try {
                    while (cursor.moveToNext()) {
                        try {
                            connection.writeMessage(new RootMessage.Builder()
                                    .fetchAsset(new FetchAsset.Builder()
                                            .assetName(cursor.getString(12))
                                            .packageName(cursor.getString(1))
                                            .signatureDigest(cursor.getString(2))
                                            .permission(false)
                                            .build())
                                    .build());
                        } catch (IOException e) {
                            Log.w(TAG, "Failed requesting missing asset on connect", e);
                            closeConnection(connect.id);
                            break;
                        }
                    }
                } finally {
                    cursor.close();
                }
            }
        }
    }

    public void onDisconnectReceived(@Nullable WearableConnection connection, @Nullable Connect connect) {
        if (connection != null) {
            channelManager.onConnectionClosed(connection);
        }
        String disconnectedNodeId = connect != null ? connect.id : null;
        if (TextUtils.isEmpty(disconnectedNodeId) && connection != null) {
            for (Map.Entry<String, WearableConnection> entry : activeConnections.entrySet()) {
                if (entry.getValue() == connection) {
                    disconnectedNodeId = entry.getKey();
                    break;
                }
            }
        }
        if (TextUtils.isEmpty(disconnectedNodeId)) return;

        synchronized (this) {
            for (ConnectionConfiguration config : getConfigurations()) {
                if (disconnectedNodeId.equals(config.nodeId) || disconnectedNodeId.equals(config.peerNodeId)) {
                    config.connected = false;
                }
            }
        }
        if (connection == null) {
            activeConnections.remove(disconnectedNodeId);
        } else {
            activeConnections.remove(disconnectedNodeId, connection);
        }
        failPendingRpcsForNode(disconnectedNodeId);
        String displayName = (connect != null && !TextUtils.isEmpty(connect.name)) ? connect.name : disconnectedNodeId;
        onPeerDisconnected(new NodeParcelable(disconnectedNodeId, displayName, Integer.MAX_VALUE, false));
        notifyCapabilitiesForPeerChange(disconnectedNodeId);
    }

    public List<NodeParcelable> getConnectedNodesParcelableList() {
        List<NodeParcelable> nodes = new ArrayList<NodeParcelable>();
        synchronized (connectedNodes) {
            for (Node connectedNode : connectedNodes) {
                nodes.add(connectedNode instanceof NodeParcelable
                        ? (NodeParcelable) connectedNode
                        : new NodeParcelable(connectedNode));
            }
        }
        return nodes;
    }

    interface ListenerInvoker {
        void invoke(IWearableListener listener) throws RemoteException;
    }

    private void invokeListeners(
            @Nullable String targetPackage,
            @Nullable Intent intent,
            @Nullable String requiredChannelToken,
            @Nullable String requiredCapability,
            ListenerInvoker invoker) {
        List<ListenerInfo> snapshot = new ArrayList<ListenerInfo>();
        List<String> snapshotPackages = new ArrayList<String>();
        synchronized (listeners) {
            List<String> packages = targetPackage != null
                    ? Collections.singletonList(targetPackage)
                    : new ArrayList<String>(listeners.keySet());
            for (String pkg : packages) {
                List<ListenerInfo> pkgListeners = listeners.get(pkg);
                if (pkgListeners == null) continue;
                for (ListenerInfo info : pkgListeners) {
                    snapshot.add(info);
                    snapshotPackages.add(pkg);
                }
            }
        }

        for (int i = 0; i < snapshot.size(); i++) {
            ListenerInfo info = snapshot.get(i);
            String pkg = snapshotPackages.get(i);
            if (requiredChannelToken != null && info.channelToken != null && !requiredChannelToken.equals(info.channelToken)) {
                continue;
            }
            if (requiredCapability != null && info.capability != null && !requiredCapability.equals(info.capability)) {
                continue;
            }
            boolean filterMatched = info.filters == null || info.filters.length == 0 || intent == null;
            if (!filterMatched) {
                for (IntentFilter filter : info.filters) {
                    if (filter != null && filter.match(context.getContentResolver(), intent, false, TAG) > 0) {
                        filterMatched = true;
                        break;
                    }
                }
            }
            if (filterMatched) {
                try {
                    invoker.invoke(info.listener);
                } catch (RemoteException e) {
                    Log.w(TAG, "Registered listener in package " + pkg + " died; removing.");
                    removeListener(info.listener);
                }
            }
        }

        if (intent != null) {
            try {
                invoker.invoke(RemoteListenerProxy.get(context, intent, IWearableListener.class, "com.google.android.gms.wearable.BIND_LISTENER"));
            } catch (Exception e) {
                Log.d(TAG, "No bound service listener for " + intent + ": " + e.getMessage());
            }
        }
    }

    public void onPeerConnected(NodeParcelable node) {
        addConnectedNode(node);
        invokeListeners(null, null, null, null, listener -> listener.onPeerConnected(node));
    }

    public void onPeerDisconnected(NodeParcelable node) {
        removeConnectedNode(node.getId());
        invokeListeners(null, null, null, null, listener -> listener.onPeerDisconnected(node));
    }

    public void onConnectedNodes(List<NodeParcelable> nodes) {
        invokeListeners(null, null, null, null, listener -> listener.onConnectedNodes(nodes));
    }

    public void dispatchChannelEvent(String packageName, final ChannelEventParcelable event) {
        if (TextUtils.isEmpty(packageName) || event == null || event.channel == null) return;
        String path = event.channel.path != null ? event.channel.path : "";
        String normalizedPath = path.startsWith("/") ? path : ("/" + path);
        Intent intent = new Intent(ChannelApi.ACTION_CHANNEL_EVENT);
        intent.setPackage(packageName);
        intent.setData(Uri.parse("wear://" + event.channel.nodeId + normalizedPath));
        invokeListeners(packageName, intent, event.channel.token, null, listener -> listener.onChannelEvent(event));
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
        if ("local".equals(host)) return getLocalNodeId();
        return host;
    }

    public DataHolder getDataItemsByUriAsHolder(Uri uri, String packageName) {
        return getDataItemsByUriAsHolder(uri, packageName, DataApi.FILTER_LITERAL);
    }

    public DataHolder getDataItemsByUriAsHolder(Uri uri, String packageName, int filterType) {
        String firstSignature;
        try {
            firstSignature = PackageUtils.firstSignatureDigest(context, packageName);
        } catch (Exception e) {
            return DataHolder.empty(CommonStatusCodes.ERROR);
        }
        String host = uri != null ? fixHost(uri.getHost(), false) : null;
        String path = uri != null ? uri.getPath() : null;
        if (path != null && path.isEmpty()) {
            path = null;
        }
        Cursor dataHolderItems = nodeDatabase.getDataItemsForDataHolderByHostAndPath(packageName, firstSignature, host, path, filterType);
        return new DataHolder(dataHolderItems, 0, null);
    }

    public void addListener(String packageName, IWearableListener listener, IntentFilter[] filters) {
        addListener(packageName, listener, filters, null, null);
    }

    public void addListener(
            String packageName,
            IWearableListener listener,
            @Nullable IntentFilter[] filters,
            @Nullable String channelToken,
            @Nullable String capability) {
        if (listener == null || TextUtils.isEmpty(packageName)) return;
        synchronized (listeners) {
            List<ListenerInfo> pkgList = listeners.get(packageName);
            if (pkgList == null) {
                pkgList = new ArrayList<ListenerInfo>();
                listeners.put(packageName, pkgList);
            }
            IBinder binder = listener.asBinder();
            for (int i = 0; i < pkgList.size(); i++) {
                if (pkgList.get(i).listener.asBinder().equals(binder)) {
                    pkgList.set(i, new ListenerInfo(listener, filters, channelToken, capability));
                    return;
                }
            }
            pkgList.add(new ListenerInfo(listener, filters, channelToken, capability));
        }
    }

    public void removeListener(@Nullable IWearableListener listener) {
        if (listener == null) return;
        IBinder targetBinder = listener.asBinder();
        synchronized (listeners) {
            for (String pkg : new ArrayList<String>(listeners.keySet())) {
                List<ListenerInfo> list = listeners.get(pkg);
                if (list == null) continue;
                for (int i = 0; i < list.size(); i++) {
                    if (list.get(i).listener.asBinder().equals(targetBinder)) {
                        list.remove(i);
                        i--;
                    }
                }
                if (list.isEmpty()) {
                    listeners.remove(pkg);
                }
            }
        }
    }

    public synchronized void enableConnection(String name) {
        configDatabase.setEnabledState(name, true);
        configurationsUpdated = true;
        refreshConfiguredTransports();
    }

    public synchronized void disableConnection(String name) {
        configDatabase.setEnabledState(name, false);
        configurationsUpdated = true;
        if ("server".equals(name) && sct != null) {
            WearableConnection serverConn = sct.getWearableConnection();
            if (serverConn != null) {
                onDisconnectReceived(serverConn, null);
            }
            sct.close();
            sct.interrupt();
            sct = null;
        }
        refreshConfiguredTransports();
    }

    public synchronized void deleteConnection(String name) {
        ConnectionConfiguration existing = configDatabase.getConfiguration(name);
        configDatabase.deleteConfiguration(name);
        configurationsUpdated = true;
        if (existing != null && existing.peerNodeId != null && activeConnections.containsKey(existing.peerNodeId)) {
            closeConnection(existing.peerNodeId);
        }
        refreshConfiguredTransports();
    }

    public synchronized void createConnection(ConnectionConfiguration config) {
        if (config == null) return;
        if (config.nodeId == null) config.nodeId = getLocalNodeId();
        configDatabase.putConfiguration(config);
        configurationsUpdated = true;
        refreshConfiguredTransports();
    }

    public int deleteDataItems(Uri uri, String packageName) {
        return deleteDataItems(uri, packageName, DataApi.FILTER_LITERAL);
    }

    public int deleteDataItems(Uri uri, String packageName, int filterType) {
        String host = uri != null ? fixHost(uri.getHost(), false) : null;
        String path = uri != null ? uri.getPath() : null;
        if (path != null && path.isEmpty()) {
            path = null;
        }
        List<DataItemRecord> records = nodeDatabase.deleteDataItems(
                packageName,
                PackageUtils.firstSignatureDigest(context, packageName),
                host,
                path,
                filterType
        );
        for (DataItemRecord record : records) {
            dispatchDataChangedForRecord(record);
            maybeNotifyCapabilityRecord(record);
            syncRecordToAll(record);
        }
        return records.size();
    }

    private Uri buildLocalWearUri(@Nullable String path) {
        String safePath = path != null ? path : "";
        String normalizedPath = safePath.startsWith("/") ? safePath : ("/" + safePath);
        return Uri.parse("wear://" + getLocalNodeId() + normalizedPath);
    }

    public void sendMessageReceived(String packageName, final MessageEventParcelable messageEvent) {
        if (TextUtils.isEmpty(packageName) || messageEvent == null) return;
        Intent intent = new Intent("com.google.android.gms.wearable.MESSAGE_RECEIVED");
        intent.setPackage(packageName);
        intent.setData(buildLocalWearUri(messageEvent.getPath()));
        invokeListeners(packageName, intent, null, null, listener -> listener.onMessageReceived(messageEvent));
    }

    public void sendRequestReceived(String packageName, final MessageEventParcelable messageEvent, final IRpcResponseCallback callback) {
        if (TextUtils.isEmpty(packageName) || messageEvent == null) return;
        Intent intent = new Intent("com.google.android.gms.wearable.REQUEST_RECEIVED");
        intent.setPackage(packageName);
        intent.setData(buildLocalWearUri(messageEvent.getPath()));
        invokeListeners(packageName, intent, null, null, listener -> listener.onRequestReceived(messageEvent, callback));
    }

    public DataItemRecord getDataItemByUri(Uri uri, String packageName) {
        if (uri == null) return null;
        Cursor cursor = nodeDatabase.getDataItemsByHostAndPath(
                packageName,
                PackageUtils.firstSignatureDigest(context, packageName),
                fixHost(uri.getHost(), true),
                uri.getPath()
        );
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
        return record;
    }

    private void closeConnection(String nodeId) {
        if (nodeId == null) return;
        WearableConnection connection = activeConnections.remove(nodeId);
        if (connection != null) {
            channelManager.onConnectionClosed(connection);
            try {
                connection.close();
            } catch (IOException e) {
                Log.w(TAG, "Error closing wearable connection to " + nodeId, e);
            }
            if (sct != null && connection == sct.getWearableConnection()) {
                sct.close();
                sct = null;
            }
        }
        synchronized (this) {
            for (ConnectionConfiguration config : getConfigurations()) {
                if (nodeId.equals(config.nodeId) || nodeId.equals(config.peerNodeId)) {
                    config.connected = false;
                }
            }
        }
        failPendingRpcsForNode(nodeId);
        onPeerDisconnected(new NodeParcelable(nodeId, "Wear device", Integer.MAX_VALUE, false));
        notifyCapabilitiesForPeerChange(nodeId);
    }

    public int sendMessage(String packageName, String targetNodeId, String path, @Nullable byte[] data) {
        return sendMessage(packageName, targetNodeId, path, data, null);
    }

    public int sendMessage(String packageName, String targetNodeId, String path, @Nullable byte[] data, @Nullable MessageOptions options) {
        if (TextUtils.isEmpty(targetNodeId)) return -1;
        if (targetNodeId.equals(getLocalNodeId())) {
            RpcHelper.RpcConnectionState state = rpcHelper.useConnectionState(packageName, targetNodeId, path != null ? path : "");
            int reqId = (state.generation + 527) * 31 + state.lastRequestId;
            MessageEventParcelable loopback = new MessageEventParcelable(reqId, path != null ? path : "", data != null ? data : new byte[0], getLocalNodeId());
            sendMessageReceived(packageName, loopback);
            return reqId;
        }
        WearableConnection connection = activeConnections.get(targetNodeId);
        if (connection != null) {
            RpcHelper.RpcConnectionState state = rpcHelper.useConnectionState(packageName, targetNodeId, path != null ? path : "");
            int priority = options != null ? options.getPriority() : MessageOptions.MESSAGE_PRIORITY_LOW;
            try {
                connection.writeMessage(new RootMessage.Builder().rpcRequest(new Request.Builder()
                        .targetNodeId(targetNodeId)
                        .path(path != null ? path : "")
                        .rawData(data != null ? ByteString.of(data) : ByteString.EMPTY)
                        .packageName(packageName)
                        .signatureDigest(PackageUtils.firstSignatureDigest(context, packageName))
                        .sourceNodeId(getLocalNodeId())
                        .generation(state.generation)
                        .requestId(state.lastRequestId)
                        .deliveryMode(priority)
                        .expectsResponse(false)
                        .build()).build());
            } catch (IOException e) {
                Log.w(TAG, "Error while writing message; closing link to " + targetNodeId, e);
                closeConnection(targetNodeId);
                return -1;
            }
            return (state.generation + 527) * 31 + state.lastRequestId;
        }
        Log.d(TAG, "Target node not connected: " + targetNodeId);
        return -1;
    }

    public void sendRequest(
            String packageName,
            String targetNodeId,
            String path,
            @Nullable byte[] data,
            final IWearableCallbacks callbacks) throws RemoteException {
        if (TextUtils.isEmpty(targetNodeId)) {
            callbacks.onSendRequestResponse(new SendRequestResponse(CommonStatusCodes.DEVELOPER_ERROR, -1, null));
            return;
        }
        if (targetNodeId.equals(getLocalNodeId())) {
            RpcHelper.RpcConnectionState state = rpcHelper.useConnectionState(packageName, targetNodeId, path != null ? path : "");
            final int correlationId = (state.generation + 527) * 31 + state.lastRequestId;
            MessageEventParcelable loopback = new MessageEventParcelable(correlationId, path != null ? path : "", data != null ? data : new byte[0], getLocalNodeId());
            sendRequestReceived(packageName, loopback, new IRpcResponseCallback.Stub() {
                @Override
                public void onResponse(boolean success, byte[] responseBytes) throws RemoteException {
                    int status = success ? CommonStatusCodes.SUCCESS : WearableStatusCodes.INVALID_TARGET_NODE;
                    callbacks.onSendRequestResponse(new SendRequestResponse(status, correlationId, responseBytes));
                }
            });
            return;
        }

        WearableConnection connection = activeConnections.get(targetNodeId);
        if (connection == null) {
            callbacks.onSendRequestResponse(new SendRequestResponse(WearableStatusCodes.TARGET_NODE_NOT_CONNECTED, -1, null));
            return;
        }

        RpcHelper.RpcConnectionState state = rpcHelper.useConnectionState(packageName, targetNodeId, path != null ? path : "");
        final int correlationId = (state.generation + 527) * 31 + state.lastRequestId;
        final PendingRpcRequest pending = new PendingRpcRequest(targetNodeId, correlationId, callbacks);
        pendingRpcRequests.put(correlationId, pending);

        Runnable timeoutTask = () -> {
            PendingRpcRequest expired = pendingRpcRequests.remove(correlationId);
            if (expired != null) {
                deliverRpcCallback(expired.callbacks, new SendRequestResponse(CommonStatusCodes.TIMEOUT, correlationId, null));
            }
        };
        pending.timeoutRunnable = timeoutTask;
        networkHandler.postDelayed(timeoutTask, RPC_REQUEST_TIMEOUT_MS);

        try {
            connection.writeMessage(new RootMessage.Builder().rpcRequest(new Request.Builder()
                    .targetNodeId(targetNodeId)
                    .path(path != null ? path : "")
                    .rawData(data != null ? ByteString.of(data) : ByteString.EMPTY)
                    .packageName(packageName)
                    .signatureDigest(PackageUtils.firstSignatureDigest(context, packageName))
                    .sourceNodeId(getLocalNodeId())
                    .generation(state.generation)
                    .requestId(state.lastRequestId)
                    .senderRequestId(correlationId)
                    .expectsResponse(true)
                    .deliveryMode(MessageOptions.MESSAGE_PRIORITY_HIGH)
                    .build()).build());
        } catch (IOException e) {
            networkHandler.removeCallbacks(timeoutTask);
            pendingRpcRequests.remove(correlationId);
            closeConnection(targetNodeId);
            callbacks.onSendRequestResponse(new SendRequestResponse(WearableStatusCodes.TARGET_NODE_NOT_CONNECTED, -1, null));
        }
    }

    public void handleRpcResponse(Request rpcResponse) {
        int correlationId = 0;
        if (rpcResponse.senderRequestId != null && rpcResponse.senderRequestId != 0) {
            correlationId = rpcResponse.senderRequestId;
        } else if (rpcResponse.requestId != null) {
            int gen = rpcResponse.generation != null ? rpcResponse.generation : 0;
            correlationId = gen > 0 ? ((gen + 527) * 31 + rpcResponse.requestId) : rpcResponse.requestId;
        }
        PendingRpcRequest pending = pendingRpcRequests.remove(correlationId);
        if (pending == null && rpcResponse.requestId != null) {
            pending = pendingRpcRequests.remove(rpcResponse.requestId);
        }
        if (pending == null) return;
        if (pending.timeoutRunnable != null) {
            networkHandler.removeCallbacks(pending.timeoutRunnable);
        }
        boolean failed = rpcResponse.unknown5 != null && rpcResponse.unknown5 < 0 && rpcResponse.rawData == null;
        byte[] bytes = rpcResponse.rawData != null ? rpcResponse.rawData.toByteArray() : (failed ? null : new byte[0]);
        int status = failed ? CommonStatusCodes.ERROR : CommonStatusCodes.SUCCESS;
        deliverRpcCallback(pending.callbacks, new SendRequestResponse(status, pending.correlationId, bytes));
    }

    private void failPendingRpcsForNode(String nodeId) {
        for (Map.Entry<Integer, PendingRpcRequest> entry : new ArrayList<Map.Entry<Integer, PendingRpcRequest>>(pendingRpcRequests.entrySet())) {
            PendingRpcRequest pending = entry.getValue();
            if (nodeId.equals(pending.targetNodeId) && pendingRpcRequests.remove(entry.getKey(), pending)) {
                if (pending.timeoutRunnable != null) {
                    networkHandler.removeCallbacks(pending.timeoutRunnable);
                }
                deliverRpcCallback(pending.callbacks, new SendRequestResponse(WearableStatusCodes.TARGET_NODE_NOT_CONNECTED, pending.correlationId, null));
            }
        }
    }

    private void deliverRpcCallback(final IWearableCallbacks callbacks, final SendRequestResponse response) {
        mainHandler.post(() -> {
            try {
                callbacks.onSendRequestResponse(response);
            } catch (RemoteException ignored) {
            }
        });
    }

    public void forwardRpcRequest(Request rpcRequest) {
        if (rpcRequest == null || TextUtils.isEmpty(rpcRequest.targetNodeId)) return;
        WearableConnection nextHop = activeConnections.get(rpcRequest.targetNodeId);
        if (nextHop != null) {
            try {
                nextHop.writeMessage(new RootMessage.Builder().rpcRequest(rpcRequest).build());
            } catch (IOException e) {
                closeConnection(rpcRequest.targetNodeId);
            }
        }
    }

    public String getCompanionPackageForNode(@Nullable String nodeId) {
        for (ConnectionConfiguration cfg : getConfigurations()) {
            if (cfg == null) continue;
            if ((nodeId == null || nodeId.equals(cfg.peerNodeId) || nodeId.equals(cfg.nodeId))
                    && !TextUtils.isEmpty(cfg.packageName)) {
                return cfg.packageName;
            }
        }
        String[] candidates = new String[]{
                "com.google.android.apps.wear.companion",
                "com.google.android.wearable.app",
                "com.samsung.android.app.watchmanager"
        };
        PackageManager pm = context.getPackageManager();
        if (pm != null) {
            for (String candidate : candidates) {
                try {
                    pm.getPackageInfo(candidate, 0);
                    return candidate;
                } catch (PackageManager.NameNotFoundException ignored) {
                }
            }
        }
        return "com.google.android.wearable.app";
    }

    public StorageInfoResponse buildStorageInfoResponse() {
        Map<String, Long> pkgBytes = new LinkedHashMap<String, Long>(nodeDatabase.getPackageStorageBytes());
        List<PackageStorageInfoParcelable> list = new ArrayList<PackageStorageInfoParcelable>();
        long total = 0L;
        PackageManager pm = context.getPackageManager();
        for (Map.Entry<String, Long> entry : pkgBytes.entrySet()) {
            String pkg = entry.getKey();
            long size = entry.getValue() != null ? entry.getValue() : 0L;
            String label = pkg;
            if (pm != null && pkg != null) {
                try {
                    ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                    CharSequence cs = pm.getApplicationLabel(ai);
                    if (!TextUtils.isEmpty(cs)) label = cs.toString();
                } catch (PackageManager.NameNotFoundException ignored) {
                }
            }
            list.add(new PackageStorageInfoParcelable(pkg, label, size));
            total += size;
        }
        total += computeDirectoryBytes(new File(context.getFilesDir(), "assets"));
        return new StorageInfoResponse(CommonStatusCodes.SUCCESS, total, list);
    }

    private static long computeDirectoryBytes(File dir) {
        if (dir == null || !dir.exists()) return 0L;
        if (dir.isFile()) return dir.length();
        long sum = 0L;
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) {
                sum += computeDirectoryBytes(child);
            }
        }
        return sum;
    }

    private static void deleteDirectoryContents(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] children = dir.listFiles();
        if (children != null) {
            for (File child : children) {
                if (child.isDirectory()) {
                    deleteDirectoryContents(child);
                }
                child.delete();
            }
        }
    }

    public void clearAllStorage() {
        nodeDatabase.clearAllData();
        deleteDirectoryContents(new File(context.getFilesDir(), "assets"));
        deleteDirectoryContents(new File(context.getFilesDir(), "piece"));
    }

    public void setCloudSyncEnabled(boolean enabled) {
        this.cloudSyncEnabled = enabled;
        this.cloudSyncOptInDone = true;
    }

    public boolean isCloudSyncEnabled() {
        return cloudSyncEnabled;
    }

    public boolean isCloudSyncOptInDone() {
        return cloudSyncOptInDone;
    }

    public void stop() {
        WeakReference<WearableImpl> ref = instanceRef;
        if (ref != null && ref.get() == this) {
            instanceRef = null;
        }
        mediaBridgeController.close();
        bluetoothConnectionManager.close();
        channelManager.stop();
        synchronized (this) {
            if (sct != null) {
                sct.close();
                sct.interrupt();
                sct = null;
            }
        }
        for (String nodeId : new ArrayList<String>(activeConnections.keySet())) {
            closeConnection(nodeId);
        }
        networkThread.quitSafely();
    }

    private static final class PendingRpcRequest {
        final String targetNodeId;
        final int correlationId;
        final IWearableCallbacks callbacks;
        volatile Runnable timeoutRunnable;

        PendingRpcRequest(String targetNodeId, int correlationId, IWearableCallbacks callbacks) {
            this.targetNodeId = targetNodeId;
            this.correlationId = correlationId;
            this.callbacks = callbacks;
        }
    }

    private static final class ListenerInfo {
        final IWearableListener listener;
        final IntentFilter[] filters;
        @Nullable
        final String channelToken;
        @Nullable
        final String capability;

        ListenerInfo(
                IWearableListener listener,
                @Nullable IntentFilter[] filters,
                @Nullable String channelToken,
                @Nullable String capability) {
            this.listener = listener;
            this.filters = filters != null ? filters : new IntentFilter[0];
            this.channelToken = channelToken;
            this.capability = capability;
        }
    }
}
