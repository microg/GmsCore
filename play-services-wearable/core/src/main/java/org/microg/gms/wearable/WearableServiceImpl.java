/*
 * Copyright (C) 2013-2019 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.text.TextUtils;
import android.util.Log;

import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.wearable.Asset;
import com.google.android.gms.wearable.ConnectionConfiguration;
import com.google.android.gms.wearable.MessageOptions;
import com.google.android.gms.wearable.PutDataRequest;
import com.google.android.gms.wearable.WearableStatusCodes;
import com.google.android.gms.wearable.internal.AddListenerRequest;
import com.google.android.gms.wearable.internal.AddLocalCapabilityResponse;
import com.google.android.gms.wearable.internal.AncsNotificationParcelable;
import com.google.android.gms.wearable.internal.CapabilityInfoParcelable;
import com.google.android.gms.wearable.internal.ChannelReceiveFileResponse;
import com.google.android.gms.wearable.internal.ChannelSendFileResponse;
import com.google.android.gms.wearable.internal.CloseChannelResponse;
import com.google.android.gms.wearable.internal.DeleteDataItemsResponse;
import com.google.android.gms.wearable.internal.GetAllCapabilitiesResponse;
import com.google.android.gms.wearable.internal.GetCapabilityResponse;
import com.google.android.gms.wearable.internal.GetChannelInputStreamResponse;
import com.google.android.gms.wearable.internal.GetChannelOutputStreamResponse;
import com.google.android.gms.wearable.internal.GetCloudSyncOptInOutDoneResponse;
import com.google.android.gms.wearable.internal.GetCloudSyncOptInStatusResponse;
import com.google.android.gms.wearable.internal.GetCloudSyncSettingResponse;
import com.google.android.gms.wearable.internal.GetCompanionPackageForNodeResponse;
import com.google.android.gms.wearable.internal.GetConfigResponse;
import com.google.android.gms.wearable.internal.GetConfigsResponse;
import com.google.android.gms.wearable.internal.GetConnectedNodesResponse;
import com.google.android.gms.wearable.internal.GetDataItemResponse;
import com.google.android.gms.wearable.internal.GetFdForAssetResponse;
import com.google.android.gms.wearable.internal.GetLocalNodeResponse;
import com.google.android.gms.wearable.internal.GetNodeIdResponse;
import com.google.android.gms.wearable.internal.IChannelStreamCallbacks;
import com.google.android.gms.wearable.internal.IWearableCallbacks;
import com.google.android.gms.wearable.internal.IWearableService;
import com.google.android.gms.wearable.internal.NodeParcelable;
import com.google.android.gms.wearable.internal.PutDataResponse;
import com.google.android.gms.wearable.internal.RemoveListenerRequest;
import com.google.android.gms.wearable.internal.RemoveLocalCapabilityResponse;
import com.google.android.gms.wearable.internal.SendMessageResponse;

import org.microg.gms.common.PackageUtils;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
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

    private void postNetwork(IWearableCallbacks callbacks, RemoteExceptionRunnable runnable) {
        this.wearable.networkHandler.post(new CallbackRunnable(callbacks) {
            @Override
            public void run(IWearableCallbacks callbacks) throws RemoteException {
                runnable.run();
            }
        });
    }

    /*
     * Config
     */

    @Override
    public void putConfig(IWearableCallbacks callbacks, final ConnectionConfiguration config) throws RemoteException {
        postNetwork(callbacks, () -> {
            wearable.createConnection(config);
            callbacks.onStatus(Status.SUCCESS);
        });
    }

    @Override
    public void deleteConfig(IWearableCallbacks callbacks, final String name) throws RemoteException {
        postNetwork(callbacks, () -> {
            wearable.deleteConnection(name);
            callbacks.onStatus(Status.SUCCESS);
        });
    }

    @Override
    public void getConfigs(IWearableCallbacks callbacks) throws RemoteException {
        postMain(callbacks, () -> {
            try {
                callbacks.onGetConfigsResponse(new GetConfigsResponse(CommonStatusCodes.SUCCESS, wearable.getConfigurations()));
            } catch (Exception e) {
                callbacks.onGetConfigsResponse(new GetConfigsResponse(CommonStatusCodes.INTERNAL_ERROR, new ConnectionConfiguration[0]));
            }
        });
    }

    @Override
    public void enableConfig(IWearableCallbacks callbacks, final String name) throws RemoteException {
        postNetwork(callbacks, () -> {
            wearable.enableConnection(name);
            callbacks.onStatus(Status.SUCCESS);
        });
    }

    @Override
    public void disableConfig(IWearableCallbacks callbacks, final String name) throws RemoteException {
        postNetwork(callbacks, () -> {
            wearable.disableConnection(name);
            callbacks.onStatus(Status.SUCCESS);
        });
    }

    /*
     * DataItems
     */

    @Override
    public void putData(IWearableCallbacks callbacks, final PutDataRequest request) throws RemoteException {
        if (request == null || request.getUri() == null) {
            callbacks.onPutDataResponse(new PutDataResponse(CommonStatusCodes.DEVELOPER_ERROR, null));
            return;
        }
        postNetwork(callbacks, () -> {
            DataItemRecord record = wearable.putData(request, packageName);
            callbacks.onPutDataResponse(new PutDataResponse(CommonStatusCodes.SUCCESS, record.toParcelable()));
        });
    }

    @Override
    public void getDataItem(IWearableCallbacks callbacks, final Uri uri) throws RemoteException {
        postMain(callbacks, () -> {
            DataItemRecord record = wearable.getDataItemByUri(uri, packageName);
            callbacks.onGetDataItemResponse(new GetDataItemResponse(CommonStatusCodes.SUCCESS, record != null ? record.toParcelable() : null));
        });
    }

    @Override
    public void getDataItems(final IWearableCallbacks callbacks) throws RemoteException {
        postMain(callbacks, () -> callbacks.onDataItemChanged(wearable.getDataItemsAsHolder(packageName)));
    }

    @Override
    public void getDataItemsByUri(IWearableCallbacks callbacks, Uri uri) throws RemoteException {
        getDataItemsByUriWithFilter(callbacks, uri, 0);
    }

    @Override
    public void getDataItemsByUriWithFilter(IWearableCallbacks callbacks, final Uri uri, final int typeFilter) throws RemoteException {
        postMain(callbacks, () -> callbacks.onDataItemChanged(wearable.getDataItemsByUriAsHolder(uri, packageName, typeFilter)));
    }

    @Override
    public void deleteDataItems(IWearableCallbacks callbacks, Uri uri) throws RemoteException {
        deleteDataItemsWithFilter(callbacks, uri, 0);
    }

    @Override
    public void deleteDataItemsWithFilter(IWearableCallbacks callbacks, final Uri uri, final int typeFilter) throws RemoteException {
        postNetwork(callbacks, () ->
                callbacks.onDeleteDataItemsResponse(new DeleteDataItemsResponse(CommonStatusCodes.SUCCESS, wearable.deleteDataItems(uri, packageName, typeFilter))));
    }

    /*
     * Messages & RPC
     */

    @Override
    public void sendMessage(IWearableCallbacks callbacks, String targetNodeId, String path, byte[] data) throws RemoteException {
        sendMessageWithOptions(callbacks, targetNodeId, path, data, null);
    }

    @Override
    public void sendMessageWithOptions(
            final IWearableCallbacks callbacks,
            final String targetNodeId,
            final String path,
            final byte[] data,
            final MessageOptions options) throws RemoteException {
        postNetwork(callbacks, () -> {
            final SendMessageResponse sendMessageResponse = new SendMessageResponse();
            try {
                sendMessageResponse.requestId = wearable.sendMessage(packageName, targetNodeId, path, data, options);
                if (sendMessageResponse.requestId == -1) {
                    sendMessageResponse.statusCode = WearableStatusCodes.TARGET_NODE_NOT_CONNECTED;
                } else {
                    sendMessageResponse.statusCode = CommonStatusCodes.SUCCESS;
                }
            } catch (Exception e) {
                sendMessageResponse.statusCode = CommonStatusCodes.INTERNAL_ERROR;
            }
            mainHandler.post(() -> {
                try {
                    callbacks.onSendMessageResponse(sendMessageResponse);
                } catch (RemoteException e) {
                    Log.w(TAG, "Failed delivering onSendMessageResponse", e);
                }
            });
        });
    }

    @Override
    public void sendRequest(
            final IWearableCallbacks callbacks,
            final String targetNodeId,
            final String path,
            final byte[] data) throws RemoteException {
        postNetwork(callbacks, () -> wearable.sendRequest(packageName, targetNodeId, path, data, callbacks));
    }

    @Override
    public void getFdForAsset(IWearableCallbacks callbacks, final Asset asset) throws RemoteException {
        postMain(callbacks, () -> {
            if (asset == null) {
                callbacks.onGetFdForAssetResponse(new GetFdForAssetResponse(CommonStatusCodes.DEVELOPER_ERROR, null));
                return;
            }
            if (asset.getFd() != null) {
                try {
                    callbacks.onGetFdForAssetResponse(new GetFdForAssetResponse(CommonStatusCodes.SUCCESS, asset.getFd().dup()));
                } catch (IOException e) {
                    callbacks.onGetFdForAssetResponse(new GetFdForAssetResponse(WearableStatusCodes.ASSET_UNAVAILABLE, null));
                }
                return;
            }
            String digest = asset.getDigest();
            if (TextUtils.isEmpty(digest) && asset.getData() != null) {
                digest = WearableImpl.calculateDigest(asset.getData());
            }
            if (TextUtils.isEmpty(digest)) {
                callbacks.onGetFdForAssetResponse(new GetFdForAssetResponse(WearableStatusCodes.ASSET_UNAVAILABLE, null));
                return;
            }
            String sig = PackageUtils.firstSignatureDigest(context, packageName);
            if (sig != null && !wearable.getNodeDatabase().hasAssetAccess(digest, packageName, sig)
                    && !packageName.equals(context.getPackageName())) {
                Log.w(TAG, "Rejected unauthorized asset read for " + packageName + " on " + digest);
                callbacks.onGetFdForAssetResponse(new GetFdForAssetResponse(WearableStatusCodes.ASSET_UNAVAILABLE, null));
                return;
            }
            File file = wearable.createAssetFile(digest);
            try {
                ParcelFileDescriptor pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
                callbacks.onGetFdForAssetResponse(new GetFdForAssetResponse(CommonStatusCodes.SUCCESS, pfd));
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
        wearable.setCloudSyncEnabled(enable);
        callbacks.onStatus(Status.SUCCESS);
    }

    @Override
    @Deprecated
    public void getCloudSyncOptInDone(IWearableCallbacks callbacks) throws RemoteException {
        callbacks.onGetCloudSyncOptInOutDoneResponse(new GetCloudSyncOptInOutDoneResponse(CommonStatusCodes.SUCCESS, wearable.isCloudSyncOptInDone()));
    }

    @Override
    public void setCloudSyncSetting(IWearableCallbacks callbacks, boolean enable) throws RemoteException {
        wearable.setCloudSyncEnabled(enable);
        callbacks.onStatus(Status.SUCCESS);
    }

    @Override
    public void getCloudSyncSetting(IWearableCallbacks callbacks) throws RemoteException {
        callbacks.onGetCloudSyncSettingResponse(new GetCloudSyncSettingResponse(CommonStatusCodes.SUCCESS, wearable.isCloudSyncEnabled()));
    }

    @Override
    public void getCloudSyncOptInStatus(IWearableCallbacks callbacks) throws RemoteException {
        callbacks.onGetCloudSyncOptInStatusResponse(
                new GetCloudSyncOptInStatusResponse(CommonStatusCodes.SUCCESS, wearable.isCloudSyncOptInDone(), wearable.isCloudSyncEnabled())
        );
    }

    @Override
    public void sendRemoteCommand(IWearableCallbacks callbacks, byte command) throws RemoteException {
        callbacks.onStatus(Status.SUCCESS);
    }

    /*
     * Nodes
     */

    @Override
    public void getLocalNode(IWearableCallbacks callbacks) throws RemoteException {
        postMain(callbacks, () -> {
            try {
                String localId = wearable.getLocalNodeId();
                callbacks.onGetLocalNodeResponse(new GetLocalNodeResponse(CommonStatusCodes.SUCCESS, new NodeParcelable(localId, localId, 0, false)));
            } catch (Exception e) {
                callbacks.onGetLocalNodeResponse(new GetLocalNodeResponse(CommonStatusCodes.INTERNAL_ERROR, null));
            }
        });
    }

    @Override
    public void getConnectedNodes(IWearableCallbacks callbacks) throws RemoteException {
        postMain(callbacks, () -> callbacks.onGetConnectedNodesResponse(new GetConnectedNodesResponse(CommonStatusCodes.SUCCESS, wearable.getConnectedNodesParcelableList())));
    }

    @Override
    public void getCompanionPackageForNode(IWearableCallbacks callbacks, final String nodeId) throws RemoteException {
        postMain(callbacks, () -> callbacks.onGetCompanionPackageForNodeResponse(
                new GetCompanionPackageForNodeResponse(CommonStatusCodes.SUCCESS, wearable.getCompanionPackageForNode(nodeId))
        ));
    }

    @Override
    public void getNodeId(IWearableCallbacks callbacks, String targetPackageName) throws RemoteException {
        postMain(callbacks, () -> callbacks.onGetNodeIdResponse(
                new GetNodeIdResponse(CommonStatusCodes.SUCCESS, wearable.getLocalNodeId())
        ));
    }

    /*
     * Capabilities
     */

    @Override
    public void getConnectedCapability(IWearableCallbacks callbacks, final String capability, final int nodeFilter) throws RemoteException {
        postNetwork(callbacks, () -> {
            CapabilityInfoParcelable capabilityInfo = capabilities.getCapabilityInfo(capability, nodeFilter);
            callbacks.onGetCapabilityResponse(new GetCapabilityResponse(CommonStatusCodes.SUCCESS, capabilityInfo));
        });
    }

    @Override
    public void getAllCapabilities(IWearableCallbacks callbacks, final int nodeFilter) throws RemoteException {
        postNetwork(callbacks, () -> {
            List<CapabilityInfoParcelable> all = capabilities.getAllCapabilities(nodeFilter);
            callbacks.onGetAllCapabilitiesResponse(new GetAllCapabilitiesResponse(CommonStatusCodes.SUCCESS, all));
        });
    }

    @Override
    public void addLocalCapability(IWearableCallbacks callbacks, final String capability) throws RemoteException {
        postNetwork(callbacks, () -> callbacks.onAddLocalCapabilityResponse(new AddLocalCapabilityResponse(capabilities.add(capability))));
    }

    @Override
    public void removeLocalCapability(IWearableCallbacks callbacks, final String capability) throws RemoteException {
        postNetwork(callbacks, () -> callbacks.onRemoveLocalCapabilityResponse(new RemoveLocalCapabilityResponse(capabilities.remove(capability))));
    }

    /*
     * Listeners
     */

    @Override
    public void addListener(IWearableCallbacks callbacks, AddListenerRequest request) throws RemoteException {
        if (request != null && request.listener != null) {
            wearable.addListener(packageName, request.listener, request.intentFilters, request.channelTokenString, request.capability);
        }
        callbacks.onStatus(Status.SUCCESS);
    }

    @Override
    public void removeListener(IWearableCallbacks callbacks, RemoveListenerRequest request) throws RemoteException {
        if (request != null) {
            wearable.removeListener(request.listener);
        }
        callbacks.onStatus(Status.SUCCESS);
    }

    /*
     * Storage & Auxiliary
     */

    @Override
    public void getStorageInformation(IWearableCallbacks callbacks) throws RemoteException {
        postNetwork(callbacks, () -> callbacks.onStorageInfoResponse(wearable.buildStorageInfoResponse()));
    }

    @Override
    public void clearStorage(IWearableCallbacks callbacks) throws RemoteException {
        postNetwork(callbacks, () -> {
            wearable.clearAllStorage();
            callbacks.onStatus(Status.SUCCESS);
        });
    }

    @Override
    public void endCall(IWearableCallbacks callbacks) throws RemoteException {
        callbacks.onStatus(Status.SUCCESS);
    }

    @Override
    public void acceptRingingCall(IWearableCallbacks callbacks) throws RemoteException {
        callbacks.onStatus(Status.SUCCESS);
    }

    @Override
    public void silenceRinger(IWearableCallbacks callbacks) throws RemoteException {
        callbacks.onStatus(Status.SUCCESS);
    }

    /*
     * Apple Notification Center Service
     */

    @Override
    public void injectAncsNotificationForTesting(IWearableCallbacks callbacks, AncsNotificationParcelable notification) throws RemoteException {
        callbacks.onStatus(Status.SUCCESS);
    }

    @Override
    public void doAncsPositiveAction(IWearableCallbacks callbacks, int notificationUid) throws RemoteException {
        callbacks.onStatus(Status.SUCCESS);
    }

    @Override
    public void doAncsNegativeAction(IWearableCallbacks callbacks, int notificationUid) throws RemoteException {
        callbacks.onStatus(Status.SUCCESS);
    }

    /*
     * Channels
     */

    @Override
    public void openChannel(final IWearableCallbacks callbacks, final String nodeId, final String path) throws RemoteException {
        postNetwork(callbacks, () -> wearable.getChannelManager().openChannel(packageName, nodeId, path, callbacks));
    }

    @Override
    public void closeChannel(final IWearableCallbacks callbacks, final String token) throws RemoteException {
        postNetwork(callbacks, () -> {
            int status = wearable.getChannelManager().closeChannel(packageName, token, 0);
            callbacks.onCloseChannelResponse(new CloseChannelResponse(status));
        });
    }

    @Override
    public void closeChannelWithError(final IWearableCallbacks callbacks, final String token, final int errorCode) throws RemoteException {
        postNetwork(callbacks, () -> {
            int status = wearable.getChannelManager().closeChannel(packageName, token, errorCode);
            callbacks.onCloseChannelWithErrorResponse(new CloseChannelResponse(status));
        });
    }

    @Override
    public void getChannelInputStream(
            final IWearableCallbacks callbacks,
            final IChannelStreamCallbacks channelCallbacks,
            final String token) throws RemoteException {
        postNetwork(callbacks, () -> {
            try {
                ParcelFileDescriptor readFd = wearable.getChannelManager().getInputStream(packageName, token, channelCallbacks);
                try {
                    callbacks.onGetChannelInputStreamResponse(new GetChannelInputStreamResponse(CommonStatusCodes.SUCCESS, readFd));
                } finally {
                    try {
                        readFd.close();
                    } catch (IOException ignored) {
                    }
                }
            } catch (IOException e) {
                callbacks.onGetChannelInputStreamResponse(new GetChannelInputStreamResponse(CommonStatusCodes.ERROR, null));
            }
        });
    }

    @Override
    public void getChannelOutputStream(
            final IWearableCallbacks callbacks,
            final IChannelStreamCallbacks channelCallbacks,
            final String token) throws RemoteException {
        postNetwork(callbacks, () -> {
            try {
                ParcelFileDescriptor writeFd = wearable.getChannelManager().getOutputStream(packageName, token, channelCallbacks);
                try {
                    callbacks.onGetChannelOutputStreamResponse(new GetChannelOutputStreamResponse(CommonStatusCodes.SUCCESS, writeFd));
                } finally {
                    try {
                        writeFd.close();
                    } catch (IOException ignored) {
                    }
                }
            } catch (IOException e) {
                callbacks.onGetChannelOutputStreamResponse(new GetChannelOutputStreamResponse(CommonStatusCodes.ERROR, null));
            }
        });
    }

    @Override
    public void writeChannelInputToFd(
            final IWearableCallbacks callbacks,
            final String token,
            final ParcelFileDescriptor fd) throws RemoteException {
        postNetwork(callbacks, () -> {
            try {
                wearable.getChannelManager().receiveFile(packageName, token, fd);
                callbacks.onChannelReceiveFileResponse(new ChannelReceiveFileResponse(CommonStatusCodes.SUCCESS));
            } catch (IOException e) {
                callbacks.onChannelReceiveFileResponse(new ChannelReceiveFileResponse(CommonStatusCodes.ERROR));
            } finally {
                if (fd != null) {
                    try {
                        fd.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        });
    }

    @Override
    public void readChannelOutputFromFd(
            final IWearableCallbacks callbacks,
            final String token,
            final ParcelFileDescriptor fd,
            final long startOffset,
            final long length) throws RemoteException {
        postNetwork(callbacks, () -> {
            try {
                wearable.getChannelManager().sendFile(packageName, token, fd, startOffset, length);
                callbacks.onChannelSendFileResponse(new ChannelSendFileResponse(CommonStatusCodes.SUCCESS));
            } catch (IOException e) {
                callbacks.onChannelSendFileResponse(new ChannelSendFileResponse(CommonStatusCodes.ERROR));
            } finally {
                if (fd != null) {
                    try {
                        fd.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        });
    }

    @Override
    public void syncWifiCredentials(IWearableCallbacks callbacks) throws RemoteException {
        callbacks.onStatus(Status.SUCCESS);
    }

    /*
     * Connection deprecated
     */

    @Override
    @Deprecated
    public void putConnection(IWearableCallbacks callbacks, final ConnectionConfiguration config) throws RemoteException {
        putConfig(callbacks, config);
    }

    @Override
    @Deprecated
    public void getConnection(IWearableCallbacks callbacks) throws RemoteException {
        postMain(callbacks, () -> {
            ConnectionConfiguration[] configurations = wearable.getConfigurations();
            if (configurations == null || configurations.length == 0) {
                callbacks.onGetConfigResponse(new GetConfigResponse(1, new ConnectionConfiguration(null, null, 0, 0, false)));
            } else {
                callbacks.onGetConfigResponse(new GetConfigResponse(CommonStatusCodes.SUCCESS, configurations[0]));
            }
        });
    }

    @Override
    @Deprecated
    public void enableConnection(IWearableCallbacks callbacks) throws RemoteException {
        postNetwork(callbacks, () -> {
            ConnectionConfiguration[] configurations = wearable.getConfigurations();
            if (configurations != null && configurations.length > 0) {
                wearable.enableConnection(configurations[0].name);
            }
            callbacks.onStatus(Status.SUCCESS);
        });
    }

    @Override
    @Deprecated
    public void disableConnection(IWearableCallbacks callbacks) throws RemoteException {
        postNetwork(callbacks, () -> {
            ConnectionConfiguration[] configurations = wearable.getConfigurations();
            if (configurations != null && configurations.length > 0) {
                wearable.disableConnection(configurations[0].name);
            }
            callbacks.onStatus(Status.SUCCESS);
        });
    }

    @Override
    public boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (super.onTransact(code, data, reply, flags)) return true;
        Log.d(TAG, "onTransact [unknown]: " + code + ", flags=" + flags);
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
                        if (callbacks != null) {
                            callbacks.onStatus(Status.CANCELED);
                        }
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
