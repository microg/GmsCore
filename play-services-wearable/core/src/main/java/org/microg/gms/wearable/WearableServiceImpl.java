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

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.telecom.TelecomManager;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.RequiresApi;
import androidx.core.content.ContextCompat;

import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.ConnectionConfiguration;
import com.google.android.gms.wearable.WearableStatusCodes;
import com.google.android.gms.wearable.internal.*;

import java.io.FileNotFoundException;
import java.util.Collections;
import java.util.List;

public class WearableServiceImpl extends IWearableService.Stub {
    private static final String TAG = "GmsWearSvcImpl";

    private final Context context;
    private final String packageName;
    private final WearableImpl wearable;
    private final Handler mainHandler;
    private final CapabilityManager capabilities;

    public WearableServiceImpl(Context context, WearableImpl wearable, String packageName) {
        this.context = context;
        this.wearable = wearable;
        this.packageName = packageName;
        this.capabilities = new CapabilityManager(context, wearable, packageName);
        this.mainHandler = new Handler(context.getMainLooper());
    }

    private void postMain(IWearableCallbacks callbacks, RemoteExceptionRunnable runnable) {
        mainHandler.post(new CallbackRunnable(callbacks) {
            @Override
            public void run(IWearableCallbacks callbacks) throws RemoteException {
                runnable.run();
            }
        });
    }

    private boolean postNetwork(IWearableCallbacks callbacks, RemoteExceptionRunnable runnable) {
        Handler handler = wearable.networkHandler;
        if (handler == null) {
            return false;
        }
        handler.post(new CallbackRunnable(callbacks) {
            @Override
            public void run(IWearableCallbacks callbacks) throws RemoteException {
                runnable.run();
            }
        });
        return true;
    }

    /*
     * Config
     */

    @Override
    public void putConfig(IWearableCallbacks callbacks, final ConnectionConfiguration config) throws RemoteException {
        postMain(callbacks, () -> {
            wearable.createConnection(config, packageName);
            callbacks.onStatus(Status.SUCCESS);
        });
    }

    @Override
    public void deleteConfig(IWearableCallbacks callbacks, final String name) throws RemoteException {
        postMain(callbacks, () -> {
            wearable.deleteConnection(name);
            callbacks.onStatus(Status.SUCCESS);
        });
    }

    @Override
    public void getConfigs(IWearableCallbacks callbacks) throws RemoteException {
        Log.d(TAG, "getConfigs");
        postMain(callbacks, () -> {
            try {
                callbacks.onGetConfigsResponse(new GetConfigsResponse(0, wearable.getConfigurations()));
            } catch (Exception e) {
                callbacks.onGetConfigsResponse(new GetConfigsResponse(8, new ConnectionConfiguration[0]));
            }
        });
    }

    @Override
    public void enableConfig(IWearableCallbacks callbacks, final String name) throws RemoteException {
        Log.d(TAG, "enableConfig: " + name);
        postMain(callbacks, () -> {
            wearable.enableConnection(name);
            callbacks.onStatus(Status.SUCCESS);
        });
    }

    @Override
    public void disableConfig(IWearableCallbacks callbacks, final String name) throws RemoteException {
        Log.d(TAG, "disableConfig: " + name);
        postMain(callbacks, () -> {
            wearable.disableConnection(name);
            callbacks.onStatus(Status.SUCCESS);
        });
    }

    /*
     * DataItems
     */

    @Override
    public void putData(IWearableCallbacks callbacks, final PutDataRequest request) throws RemoteException {
        Log.d(TAG, "putData: " + request.getUri());
        if (!postNetwork(callbacks, () -> {
            DataItemRecord record = wearable.putData(request, packageName);
            callbacks.onPutDataResponse(new PutDataResponse(0, record.toParcelable()));
        })) {
            callbacks.onPutDataResponse(new PutDataResponse(CommonStatusCodes.INTERNAL_ERROR, null));
        }
    }

    @Override
    public void getDataItem(IWearableCallbacks callbacks, final Uri uri) throws RemoteException {
        Log.d(TAG, "getDataItem: " + uri);
        postMain(callbacks, () -> {
            DataItemRecord record = wearable.getDataItemByUri(uri, packageName);
            callbacks.onGetDataItemResponse(new GetDataItemResponse(0, record != null ? record.toParcelable() : null));
        });
    }

    @Override
    public void getDataItems(final IWearableCallbacks callbacks) throws RemoteException {
        Log.d(TAG, "getDataItems");
        postMain(callbacks, () -> callbacks.onDataItemChanged(wearable.getDataItemsAsHolder(packageName)));
    }

    @Override
    public void getDataItemsByUri(IWearableCallbacks callbacks, Uri uri) throws RemoteException {
        getDataItemsByUriWithFilter(callbacks, uri, NodeDatabaseHelper.FILTER_LITERAL);
    }

    @Override
    public void getDataItemsByUriWithFilter(IWearableCallbacks callbacks, final Uri uri, final int typeFilter) throws RemoteException {
        Log.d(TAG, "getDataItemsByUriWithFilter: " + uri + ", filter=" + typeFilter);
        postMain(callbacks, () -> callbacks.onDataItemChanged(wearable.getDataItemsByUriAsHolder(uri, packageName, typeFilter)));
    }

    @Override
    public void deleteDataItems(IWearableCallbacks callbacks, Uri uri) throws RemoteException {
        deleteDataItemsWithFilter(callbacks, uri, NodeDatabaseHelper.FILTER_LITERAL);
    }

    @Override
    public void deleteDataItemsWithFilter(IWearableCallbacks callbacks, final Uri uri, final int typeFilter) throws RemoteException {
        Log.d(TAG, "deleteDataItemsWithFilter: " + uri + ", filter=" + typeFilter);
        if (!postNetwork(callbacks, () -> {
            int deleted = wearable.deleteDataItems(uri, packageName, typeFilter);
            callbacks.onDeleteDataItemsResponse(new DeleteDataItemsResponse(0, deleted));
        })) {
            callbacks.onDeleteDataItemsResponse(new DeleteDataItemsResponse(CommonStatusCodes.INTERNAL_ERROR, 0));
        }
    }

    @Override
    public void sendMessage(IWearableCallbacks callbacks, final String targetNodeId, final String path, final byte[] data) throws RemoteException {
        Log.d(TAG, "sendMessage: " + targetNodeId + " / " + path);
        if (!postNetwork(callbacks, () -> {
            SendMessageResponse sendMessageResponse = new SendMessageResponse();
            try {
                sendMessageResponse.requestId = wearable.sendMessage(packageName, targetNodeId, path, data);
                if (sendMessageResponse.requestId == -1) {
                    sendMessageResponse.statusCode = WearableStatusCodes.TARGET_NODE_NOT_CONNECTED;
                }
            } catch (Exception e) {
                sendMessageResponse.statusCode = CommonStatusCodes.INTERNAL_ERROR;
            }
            mainHandler.post(() -> {
                try {
                    callbacks.onSendMessageResponse(sendMessageResponse);
                } catch (RemoteException e) {
                    Log.w(TAG, e);
                }
            });
        })) {
            SendMessageResponse resp = new SendMessageResponse();
            resp.statusCode = CommonStatusCodes.INTERNAL_ERROR;
            resp.requestId = -1;
            callbacks.onSendMessageResponse(resp);
        }
    }

    @Override
    public void sendRpcRequest(IWearableCallbacks callbacks, final String targetNodeId, final String path, final byte[] data) throws RemoteException {
        Log.d(TAG, "sendRpcRequest: " + targetNodeId + " / " + path);
        if (!postNetwork(callbacks, () -> wearable.getRpcManager().sendRpcRequest(packageName, targetNodeId, path, data, callbacks))) {
            callbacks.onRpcResponse(new RpcResponse(CommonStatusCodes.INTERNAL_ERROR, -1, null));
        }
    }

    @Override
    public void getFdForAsset(IWearableCallbacks callbacks, final Asset asset) throws RemoteException {
        Log.d(TAG, "getFdForAsset " + asset);
        postMain(callbacks, () -> {
            if (asset == null || TextUtils.isEmpty(asset.getDigest())) {
                callbacks.onGetFdForAssetResponse(new GetFdForAssetResponse(WearableStatusCodes.ASSET_UNAVAILABLE, null));
                return;
            }
            try {
                ParcelFileDescriptor pfd = ParcelFileDescriptor.open(
                        wearable.createAssetFile(asset.getDigest()),
                        ParcelFileDescriptor.MODE_READ_ONLY
                );
                try {
                    callbacks.onGetFdForAssetResponse(new GetFdForAssetResponse(0, pfd));
                } finally {
                    try {
                        pfd.close();
                    } catch (Exception ignored) {
                    }
                }
            } catch (FileNotFoundException e) {
                callbacks.onGetFdForAssetResponse(new GetFdForAssetResponse(WearableStatusCodes.ASSET_UNAVAILABLE, null));
            }
        });
    }

    /*
     * Cloud Sync
     */

    @Override
    public void optInCloudSync(IWearableCallbacks callbacks, boolean enable) throws RemoteException {
        callbacks.onStatus(Status.SUCCESS);
    }

    @Override
    @Deprecated
    public void getCloudSyncOptInDone(IWearableCallbacks callbacks) throws RemoteException {
        callbacks.onGetCloudSyncOptInOutDoneResponse(new GetCloudSyncOptInOutDoneResponse(0, true));
    }

    @Override
    public void setCloudSyncSetting(IWearableCallbacks callbacks, boolean enable) throws RemoteException {
        callbacks.onStatus(new Status(WearableStatusCodes.FEATURE_DISABLED));
    }

    @Override
    public void getCloudSyncSetting(IWearableCallbacks callbacks) throws RemoteException {
        callbacks.onGetCloudSyncSettingResponse(new GetCloudSyncSettingResponse(0, false));
    }

    @Override
    public void getCloudSyncOptInStatus(IWearableCallbacks callbacks) throws RemoteException {
        callbacks.onGetCloudSyncOptInStatusResponse(new GetCloudSyncOptInStatusResponse(0, true, false));
    }

    @Override
    public void sendRemoteCommand(IWearableCallbacks callbacks, byte b) throws RemoteException {
        Log.d(TAG, "sendRemoteCommand: " + b);
        callbacks.onStatus(new Status(WearableStatusCodes.FEATURE_DISABLED));
    }

    /*
     * Nodes
     */

    @Override
    public void getLocalNode(IWearableCallbacks callbacks) throws RemoteException {
        postMain(callbacks, () -> {
            try {
                String id = wearable.getLocalNodeId();
                callbacks.onGetLocalNodeResponse(new GetLocalNodeResponse(0, new NodeParcelable(id, id, 0, true)));
            } catch (Exception e) {
                callbacks.onGetLocalNodeResponse(new GetLocalNodeResponse(CommonStatusCodes.INTERNAL_ERROR, null));
            }
        });
    }

    @Override
    public void getConnectedNodes(IWearableCallbacks callbacks) throws RemoteException {
        postMain(callbacks, () -> callbacks.onGetConnectedNodesResponse(
                new GetConnectedNodesResponse(0, wearable.getConnectedNodesParcelableList())
        ));
    }

    @Override
    public void getCompanionPackageForNode(IWearableCallbacks callbacks, final String nodeId) throws RemoteException {
        postMain(callbacks, () -> {
            String companion = wearable.getCompanionPackageForNode(nodeId);
            int status = companion != null ? CommonStatusCodes.SUCCESS : WearableStatusCodes.INVALID_TARGET_NODE;
            callbacks.onGetCompanionPackageForNodeResponse(new GetCompanionPackageForNodeResponse(status, companion));
        });
    }

    @Override
    public void getNodeId(IWearableCallbacks callbacks, final String bluetoothAddress) throws RemoteException {
        postMain(callbacks, () -> {
            String nodeId = wearable.getNodeIdForBluetoothAddress(bluetoothAddress);
            int status = nodeId != null ? CommonStatusCodes.SUCCESS : WearableStatusCodes.INVALID_TARGET_NODE;
            callbacks.onGetNodeIdResponse(new GetNodeIdResponse(status, nodeId));
        });
    }

    /*
     * Capabilities
     */

    @Override
    public void getConnectedCapability(IWearableCallbacks callbacks, final String capability, final int nodeFilter) throws RemoteException {
        if (TextUtils.isEmpty(capability) || !CapabilityManager.isValidNodeFilter(nodeFilter)) {
            callbacks.onGetCapabilityResponse(new GetCapabilityResponse(
                    CommonStatusCodes.DEVELOPER_ERROR,
                    new CapabilityInfoParcelable(capability != null ? capability : "", Collections.emptyList())
            ));
            return;
        }
        if (!postNetwork(callbacks, () -> {
            CapabilityInfoParcelable info = capabilities.getCapabilityInfo(capability, nodeFilter);
            mainHandler.post(() -> {
                try {
                    callbacks.onGetCapabilityResponse(new GetCapabilityResponse(CommonStatusCodes.SUCCESS, info));
                } catch (RemoteException e) {
                    Log.w(TAG, e);
                }
            });
        })) {
            callbacks.onGetCapabilityResponse(new GetCapabilityResponse(
                    CommonStatusCodes.INTERNAL_ERROR,
                    new CapabilityInfoParcelable(capability, Collections.emptyList())
            ));
        }
    }

    @Override
    public void getAllCapabilities(IWearableCallbacks callbacks, final int nodeFilter) throws RemoteException {
        if (!CapabilityManager.isValidNodeFilter(nodeFilter)) {
            callbacks.onGetAllCapabilitiesResponse(new GetAllCapabilitiesResponse(
                    CommonStatusCodes.DEVELOPER_ERROR,
                    Collections.emptyList()
            ));
            return;
        }
        if (!postNetwork(callbacks, () -> {
            List<CapabilityInfoParcelable> all = capabilities.getAllCapabilities(nodeFilter);
            mainHandler.post(() -> {
                try {
                    callbacks.onGetAllCapabilitiesResponse(new GetAllCapabilitiesResponse(CommonStatusCodes.SUCCESS, all));
                } catch (RemoteException e) {
                    Log.w(TAG, e);
                }
            });
        })) {
            callbacks.onGetAllCapabilitiesResponse(new GetAllCapabilitiesResponse(
                    CommonStatusCodes.INTERNAL_ERROR,
                    Collections.emptyList()
            ));
        }
    }

    @Override
    public void addLocalCapability(IWearableCallbacks callbacks, final String capability) throws RemoteException {
        if (TextUtils.isEmpty(capability)) {
            callbacks.onAddLocalCapabilityResponse(new AddLocalCapabilityResponse(CommonStatusCodes.DEVELOPER_ERROR));
            return;
        }
        if (!postNetwork(callbacks, () -> {
            int result = capabilities.add(capability);
            mainHandler.post(() -> {
                try {
                    callbacks.onAddLocalCapabilityResponse(new AddLocalCapabilityResponse(result));
                } catch (RemoteException e) {
                    Log.w(TAG, e);
                }
            });
        })) {
            callbacks.onAddLocalCapabilityResponse(new AddLocalCapabilityResponse(CommonStatusCodes.INTERNAL_ERROR));
        }
    }

    @Override
    public void removeLocalCapability(IWearableCallbacks callbacks, final String capability) throws RemoteException {
        if (TextUtils.isEmpty(capability)) {
            callbacks.onRemoveLocalCapabilityResponse(new RemoveLocalCapabilityResponse(CommonStatusCodes.DEVELOPER_ERROR));
            return;
        }
        if (!postNetwork(callbacks, () -> {
            int result = capabilities.remove(capability);
            mainHandler.post(() -> {
                try {
                    callbacks.onRemoveLocalCapabilityResponse(new RemoveLocalCapabilityResponse(result));
                } catch (RemoteException e) {
                    Log.w(TAG, e);
                }
            });
        })) {
            callbacks.onRemoveLocalCapabilityResponse(new RemoveLocalCapabilityResponse(CommonStatusCodes.INTERNAL_ERROR));
        }
    }

    @Override
    public void addListener(IWearableCallbacks callbacks, AddListenerRequest request) throws RemoteException {
        if (request != null && request.listener != null) {
            wearable.addListener(packageName, request.listener, request.intentFilters, request.channelTokenString);
        }
        callbacks.onStatus(Status.SUCCESS);
    }

    @Override
    public void removeListener(IWearableCallbacks callbacks, RemoveListenerRequest request) throws RemoteException {
        if (request != null && request.listener != null) {
            wearable.removeListener(request.listener);
        }
        callbacks.onStatus(Status.SUCCESS);
    }

    /*
     * Storage
     */

    @Override
    public void getStorageInformation(IWearableCallbacks callbacks) throws RemoteException {
        if (!postNetwork(callbacks, () -> {
            long bytes = wearable.calculateTotalStorageBytes();
            callbacks.onStorageInfoResponse(new StorageInfoResponse(CommonStatusCodes.SUCCESS, bytes, Collections.emptyList()));
        })) {
            callbacks.onStorageInfoResponse(new StorageInfoResponse(CommonStatusCodes.INTERNAL_ERROR, 0L, Collections.emptyList()));
        }
    }

    @Override
    public void clearStorage(IWearableCallbacks callbacks) throws RemoteException {
        if (!postNetwork(callbacks, () -> {
            wearable.clearStorage();
            callbacks.onStatus(Status.SUCCESS);
        })) {
            callbacks.onStatus(new Status(CommonStatusCodes.INTERNAL_ERROR));
        }
    }

    /*
     * Calls
     */

    @Override
    public void endCall(IWearableCallbacks callbacks) throws RemoteException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            boolean ended = endCallApi28();
            callbacks.onStatus(new Status(ended ? CommonStatusCodes.SUCCESS : CommonStatusCodes.ERROR));
        } else {
            callbacks.onStatus(new Status(WearableStatusCodes.FEATURE_DISABLED));
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    @SuppressLint("MissingPermission")
    private boolean endCallApi28() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        TelecomManager tm = (TelecomManager) context.getSystemService(Context.TELECOM_SERVICE);
        if (tm == null) return false;
        try {
            return tm.endCall();
        } catch (SecurityException e) {
            Log.w(TAG, "Unable to end call", e);
            return false;
        }
    }

    @Override
    public void acceptRingingCall(IWearableCallbacks callbacks) throws RemoteException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            boolean accepted = acceptRingingCallApi26();
            callbacks.onStatus(new Status(accepted ? CommonStatusCodes.SUCCESS : CommonStatusCodes.ERROR));
        } else {
            callbacks.onStatus(new Status(WearableStatusCodes.FEATURE_DISABLED));
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    @SuppressLint("MissingPermission")
    private boolean acceptRingingCallApi26() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        TelecomManager tm = (TelecomManager) context.getSystemService(Context.TELECOM_SERVICE);
        if (tm == null) return false;
        try {
            tm.acceptRingingCall();
            return true;
        } catch (SecurityException e) {
            Log.w(TAG, "Unable to accept ringing call", e);
            return false;
        }
    }

    @Override
    public void silenceRinger(IWearableCallbacks callbacks) throws RemoteException {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            try {
                am.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_MUTE, 0);
                callbacks.onStatus(Status.SUCCESS);
                return;
            } catch (SecurityException e) {
                Log.w(TAG, "Unable to silence ringer", e);
            }
        }
        callbacks.onStatus(new Status(CommonStatusCodes.ERROR));
    }

    /*
     * Apple Notification Center Service
     */

    @Override
    public void injectAncsNotificationForTesting(IWearableCallbacks callbacks, AncsNotificationParcelable notification) throws RemoteException {
        callbacks.onStatus(new Status(WearableStatusCodes.FEATURE_DISABLED));
    }

    @Override
    public void doAncsPositiveAction(IWearableCallbacks callbacks, int i) throws RemoteException {
        callbacks.onStatus(new Status(WearableStatusCodes.FEATURE_DISABLED));
    }

    @Override
    public void doAncsNegativeAction(IWearableCallbacks callbacks, int i) throws RemoteException {
        callbacks.onStatus(new Status(WearableStatusCodes.FEATURE_DISABLED));
    }

    /*
     * Channels
     */

    @Override
    public void openChannel(IWearableCallbacks callbacks, final String nodeId, final String path) throws RemoteException {
        if (!postNetwork(callbacks, () -> wearable.getChannelManager().openChannel(packageName, nodeId, path, callbacks))) {
            callbacks.onOpenChannelResponse(new OpenChannelResponse(CommonStatusCodes.INTERNAL_ERROR, null));
        }
    }

    @Override
    public void closeChannel(IWearableCallbacks callbacks, final String token) throws RemoteException {
        closeChannelWithError(callbacks, token, 0);
    }

    @Override
    public void closeChannelWithError(IWearableCallbacks callbacks, final String token, final int errorCode) throws RemoteException {
        if (!postNetwork(callbacks, () -> wearable.getChannelManager().closeChannel(packageName, token, errorCode, callbacks))) {
            callbacks.onCloseChannelResponse(new CloseChannelResponse(CommonStatusCodes.INTERNAL_ERROR));
        }
    }

    @Override
    public void getChannelInputStream(IWearableCallbacks callbacks, final IChannelStreamCallbacks channelCallbacks, final String token) throws RemoteException {
        if (!postNetwork(callbacks, () -> wearable.getChannelManager().getChannelInputStream(packageName, token, channelCallbacks, callbacks))) {
            callbacks.onGetChannelInputStreamResponse(new GetChannelInputStreamResponse(CommonStatusCodes.INTERNAL_ERROR, null));
        }
    }

    @Override
    public void getChannelOutputStream(IWearableCallbacks callbacks, final IChannelStreamCallbacks channelCallbacks, final String token) throws RemoteException {
        if (!postNetwork(callbacks, () -> wearable.getChannelManager().getChannelOutputStream(packageName, token, channelCallbacks, callbacks))) {
            callbacks.onGetChannelOutputStreamResponse(new GetChannelOutputStreamResponse(CommonStatusCodes.INTERNAL_ERROR, null, true));
        }
    }

    @Override
    public void writeChannelInputToFd(IWearableCallbacks callbacks, final String token, final ParcelFileDescriptor fd) throws RemoteException {
        if (!postNetwork(callbacks, () -> wearable.getChannelManager().writeChannelInputToFd(packageName, token, fd, callbacks))) {
            callbacks.onChannelReceiveFileResponse(new ChannelReceiveFileResponse(CommonStatusCodes.INTERNAL_ERROR));
        }
    }

    @Override
    public void readChannelOutputFromFd(IWearableCallbacks callbacks, final String token, final ParcelFileDescriptor fd, final long startOffset, final long length) throws RemoteException {
        if (!postNetwork(callbacks, () -> wearable.getChannelManager().readChannelOutputFromFd(packageName, token, fd, startOffset, length, callbacks))) {
            callbacks.onChannelSendFileResponse(new ChannelSendFileResponse(CommonStatusCodes.INTERNAL_ERROR));
        }
    }

    @Override
    public void notifyChannelFlushed(IWearableCallbacks callbacks, final String channelToken) throws RemoteException {
        if (!postNetwork(callbacks, () -> wearable.getChannelManager().notifyChannelFlushed(packageName, channelToken, callbacks))) {
            callbacks.onStatus(new Status(CommonStatusCodes.INTERNAL_ERROR));
        }
    }

    @Override
    public void syncWifiCredentials(IWearableCallbacks callbacks) throws RemoteException {
        callbacks.onStatus(new Status(WearableStatusCodes.WIFI_CREDENTIAL_SYNC_NO_CREDENTIAL_FETCHED));
    }

    /*
     * Connection deprecated
     */

    @Override
    @Deprecated
    public void putConnection(IWearableCallbacks callbacks, ConnectionConfiguration config) throws RemoteException {
        putConfig(callbacks, config);
    }

    @Override
    @Deprecated
    public void getConnection(IWearableCallbacks callbacks) throws RemoteException {
        Log.d(TAG, "getConnection");
        postMain(callbacks, () -> {
            ConnectionConfiguration[] configurations = wearable.getConfigurations();
            if (configurations == null || configurations.length == 0) {
                callbacks.onGetConfigResponse(new GetConfigResponse(1, new ConnectionConfiguration(null, null, 0, 0, false)));
            } else {
                callbacks.onGetConfigResponse(new GetConfigResponse(0, configurations[0]));
            }
        });
    }

    @Override
    @Deprecated
    public void enableConnection(IWearableCallbacks callbacks) throws RemoteException {
        postMain(callbacks, () -> {
            ConnectionConfiguration[] configurations = wearable.getConfigurations();
            if (configurations != null && configurations.length > 0) {
                enableConfig(callbacks, configurations[0].name);
            } else {
                callbacks.onStatus(new Status(WearableStatusCodes.INVALID_TARGET_NODE));
            }
        });
    }

    @Override
    @Deprecated
    public void disableConnection(IWearableCallbacks callbacks) throws RemoteException {
        postMain(callbacks, () -> {
            ConnectionConfiguration[] configurations = wearable.getConfigurations();
            if (configurations != null && configurations.length > 0) {
                disableConfig(callbacks, configurations[0].name);
            } else {
                callbacks.onStatus(new Status(WearableStatusCodes.INVALID_TARGET_NODE));
            }
        });
    }

    @Override
    public boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (super.onTransact(code, data, reply, flags)) return true;
        Log.d(TAG, "onTransact [unknown]: code=" + code + ", flags=" + flags);
        return false;
    }

    public abstract class CallbackRunnable implements Runnable {
        private final IWearableCallbacks callbacks;

        public CallbackRunnable(IWearableCallbacks callbacks) {
            this.callbacks = callbacks;
        }

        @Override
        public void run() {
            try {
                run(callbacks);
            } catch (RemoteException e) {
                mainHandler.post(() -> {
                    try {
                        callbacks.onStatus(Status.CANCELED);
                    } catch (RemoteException e2) {
                        Log.w(TAG, e);
                    }
                });
            }
        }

        public abstract void run(IWearableCallbacks callbacks) throws RemoteException;
    }

    public interface RemoteExceptionRunnable {
        void run() throws RemoteException;
    }
}
