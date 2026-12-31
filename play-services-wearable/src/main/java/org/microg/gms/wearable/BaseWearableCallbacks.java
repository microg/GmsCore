/*
 * Copyright (C) 2013-2017 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.os.RemoteException;
import android.util.Log;

import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.data.DataHolder;
import com.google.android.gms.wearable.internal.AddLocalCapabilityResponse;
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
import com.google.android.gms.wearable.internal.IWearableCallbacks;
import com.google.android.gms.wearable.internal.OpenChannelResponse;
import com.google.android.gms.wearable.internal.PutDataResponse;
import com.google.android.gms.wearable.internal.RemoveLocalCapabilityResponse;
import com.google.android.gms.wearable.internal.SendMessageResponse;
import com.google.android.gms.wearable.internal.SendRequestResponse;
import com.google.android.gms.wearable.internal.StorageInfoResponse;

public class BaseWearableCallbacks extends IWearableCallbacks.Stub {
    private static final String TAG = "GmsWearBaseCb";

    @Override
    public void onGetConfigResponse(GetConfigResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onGetConfigResponse");
    }

    @Override
    public void onGetConfigsResponse(GetConfigsResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onGetConfigsResponse");
    }

    @Override
    public void onGetCloudSyncOptInOutDoneResponse(GetCloudSyncOptInOutDoneResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onGetCloudSyncOptInOutDoneResponse");
    }

    @Override
    public void onGetCloudSyncSettingResponse(GetCloudSyncSettingResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onGetCloudSyncSettingResponse");
    }

    @Override
    public void onGetCloudSyncOptInStatusResponse(GetCloudSyncOptInStatusResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onGetCloudSyncOptInStatusResponse");
    }

    @Override
    public void onPutDataResponse(PutDataResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onPutDataResponse");
    }

    @Override
    public void onGetDataItemResponse(GetDataItemResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onGetDataItemResponse");
    }

    @Override
    public void onDataItemChanged(DataHolder dataHolder) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onDataItemChanged");
        if (dataHolder != null) dataHolder.close();
    }

    @Override
    public void onDeleteDataItemsResponse(DeleteDataItemsResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onDeleteDataItemsResponse");
    }

    @Override
    public void onSendMessageResponse(SendMessageResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onSendMessageResponse");
    }

    @Override
    public void onGetFdForAssetResponse(GetFdForAssetResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onGetFdForAssetResponse");
    }

    @Override
    public void onGetLocalNodeResponse(GetLocalNodeResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onGetLocalNodeResponse");
    }

    @Override
    public void onGetConnectedNodesResponse(GetConnectedNodesResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onGetConnectedNodesResponse");
    }

    @Override
    public void onSendRequestResponse(SendRequestResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onSendRequestResponse");
    }

    @Override
    public void onGetCompanionPackageForNodeResponse(GetCompanionPackageForNodeResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onGetCompanionPackageForNodeResponse");
    }

    @Override
    public void onGetNodeIdResponse(GetNodeIdResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onGetNodeIdResponse");
    }

    @Override
    public void onOpenChannelResponse(OpenChannelResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onOpenChannelResponse");
    }

    @Override
    public void onCloseChannelResponse(CloseChannelResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onCloseChannelResponse");
    }

    @Override
    public void onCloseChannelWithErrorResponse(CloseChannelResponse response) throws RemoteException {
        onCloseChannelResponse(response);
    }

    @Override
    public void onGetChannelInputStreamResponse(GetChannelInputStreamResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onGetChannelInputStreamResponse");
    }

    @Override
    public void onGetChannelOutputStreamResponse(GetChannelOutputStreamResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onGetChannelOutputStreamResponse");
    }

    @Override
    public void onChannelReceiveFileResponse(ChannelReceiveFileResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onChannelReceiveFileResponse");
    }

    @Override
    public void onChannelSendFileResponse(ChannelSendFileResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onChannelSendFileResponse");
    }

    @Override
    public void onStatus(Status status) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onStatus");
    }

    @Override
    public void onStorageInfoResponse(StorageInfoResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onStorageInfoResponse");
    }

    @Override
    public void onGetCapabilityResponse(GetCapabilityResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onGetCapabilityResponse");
    }

    @Override
    public void onGetAllCapabilitiesResponse(GetAllCapabilitiesResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onGetAllCapabilitiesResponse");
    }

    @Override
    public void onAddLocalCapabilityResponse(AddLocalCapabilityResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onAddLocalCapabilityResponse");
    }

    @Override
    public void onRemoveLocalCapabilityResponse(RemoveLocalCapabilityResponse response) throws RemoteException {
        Log.d(TAG, "unimplemented Method: onRemoveLocalCapabilityResponse");
    }
}
