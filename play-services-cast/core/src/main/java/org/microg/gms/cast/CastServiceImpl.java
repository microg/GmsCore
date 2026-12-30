/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.cast;

import android.os.Bundle;
import android.os.RemoteException;
import android.util.Log;

import com.google.android.gms.cast.CastDevice;
import com.google.android.gms.cast.RequestItem;
import com.google.android.gms.cast.internal.IBundleCallback;
import com.google.android.gms.cast.internal.ICastService;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.api.internal.IStatusCallback;

import java.util.List;

public class CastServiceImpl extends ICastService.Stub {
    private static final String TAG = "GmsCastService";

    @Override
    public void broadcastPrecacheMessageLegacy(IStatusCallback callback, String[] appIds, String precacheData) throws RemoteException {
        if (callback != null) {
            callback.onResult(Status.SUCCESS);
        }
    }

    @Override
    public void broadcastPrecacheMessage(IStatusCallback callback, String[] appIds, String precacheData, List<RequestItem> requestItems) throws RemoteException {
        if (callback != null) {
            callback.onResult(Status.SUCCESS);
        }
    }

    @Override
    public void getCxLessStatus(IStatusCallback callback) throws RemoteException {
        if (callback != null) {
            callback.onResult(Status.SUCCESS);
        }
    }

    @Override
    public void getFeatureFlags(IBundleCallback callback, String[] flags) throws RemoteException {
        Bundle result = new Bundle();
        if (flags != null) {
            for (String flag : flags) {
                if (flag == null) continue;
                switch (flag) {
                    case "cast_cxless_enabled":
                    case "enable_cxless":
                    case "cast_CAF_cxless_enabled":
                    case "enable_output_switcher":
                    case "enable_session_transfer":
                        result.putBoolean(flag, true);
                        break;
                    default:
                        result.putBoolean(flag, false);
                        break;
                }
            }
        }
        if (callback != null) {
            callback.onBundle(result);
        }
    }

    @Override
    public void getCastStatusCodeDictionary(IBundleCallback callback, String[] dictionaries) throws RemoteException {
        Bundle result = new Bundle();
        if (dictionaries != null) {
            for (String key : dictionaries) {
                if (key != null) {
                    result.putBundle(key, new Bundle());
                }
            }
        }
        if (callback != null) {
            callback.onBundle(result);
        }
    }

    @Override
    public void getDeviceStatus(IBundleCallback callback, String[] deviceIds) throws RemoteException {
        Bundle result = new Bundle();
        if (deviceIds != null) {
            CastDeviceRegistry registry = CastDeviceRegistry.getInstance();
            for (String id : deviceIds) {
                if (id == null) continue;
                CastDeviceRegistry.DiscoveredDevice discovered = registry.getByDeviceId(id);
                if (discovered != null && discovered.castDevice != null) {
                    Bundle deviceBundle = new Bundle();
                    discovered.castDevice.putInBundle(deviceBundle);
                    deviceBundle.putInt("status", discovered.castDevice.getStatus());
                    result.putBundle(id, deviceBundle);
                }
            }
        }
        if (callback != null) {
            try {
                callback.onBundle(result);
            } catch (RemoteException e) {
                Log.w(TAG, "Failed delivering device status bundle", e);
                throw e;
            }
        }
    }
}
