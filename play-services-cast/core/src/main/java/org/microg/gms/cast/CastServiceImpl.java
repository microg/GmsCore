/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.cast;

import android.content.Context;
import android.os.Bundle;
import android.os.RemoteException;
import android.util.Log;

import com.google.android.gms.cast.RequestItem;
import com.google.android.gms.cast.internal.IBundleCallback;
import com.google.android.gms.cast.internal.ICastService;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.api.internal.IStatusCallback;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class CastServiceImpl extends ICastService.Stub {
    private static final String TAG = "GmsCastService";

    public static final String FLAG_OUTPUT_SWITCHER_ENABLED =
            "com.google.android.gms.cast.FLAG_OUTPUT_SWITCHER_ENABLED";
    public static final String FLAG_CLIENT_SESSION_ANALYTICS_ENABLED =
            "com.google.android.gms.cast.FLAG_CLIENT_SESSION_ANALYTICS_ENABLED";
    public static final String FLAG_CLIENT_FEATURE_USAGE_ANALYTICS_ENABLED =
            "com.google.android.gms.cast.FLAG_CLIENT_FEATURE_USAGE_ANALYTICS_ENABLED";
    public static final String FLAG_FIRELOG_UPLOAD_MODE =
            "com.google.android.gms.cast.FLAG_FIRELOG_UPLOAD_MODE";
    public static final String FLAG_ANALYTICS_LOGGING_BUCKET_SIZE =
            "com.google.android.gms.cast.FLAG_ANALYTICS_LOGGING_BUCKET_SIZE";

    private final Context context;

    public CastServiceImpl(Context context) {
        this.context = context;
    }

    @Override
    public void broadcastPrecacheMessageLegacy(IStatusCallback callback, String[] arg2, String precacheData) throws RemoteException {
        Log.d(TAG, "broadcastPrecacheMessageLegacy");
        if (callback != null) {
            callback.onResult(Status.SUCCESS);
        }
    }

    @Override
    public void broadcastPrecacheMessage(IStatusCallback callback, String[] arg2, String precacheData, List<RequestItem> requestItems) throws RemoteException {
        Log.d(TAG, "broadcastPrecacheMessage");
        if (callback != null) {
            callback.onResult(Status.SUCCESS);
        }
    }

    @Override
    public void getCxLessStatus(IStatusCallback callback) throws RemoteException {
        Log.d(TAG, "getCxLessStatus");
        if (callback != null) {
            callback.onResult(Status.SUCCESS);
        }
    }

    @Override
    public void getFeatureFlags(IBundleCallback callback, String[] flags) throws RemoteException {
        Log.d(TAG, "getFeatureFlags");
        if (callback != null) {
            callback.onBundle(buildFeatureFlagsBundle(flags));
        }
    }

    @Override
    public void getCastStatusCodeDictionary(IBundleCallback callback, String[] dictionaries) throws RemoteException {
        Log.d(TAG, "getCastStatusCodeDictionary");
        if (callback != null) {
            callback.onBundle(new Bundle());
        }
    }

    @Override
    public void getDeviceStatus(IBundleCallback callback, String[] deviceIds) throws RemoteException {
        Log.d(TAG, "getDeviceStatus");
        if (callback != null) {
            callback.onBundle(new Bundle());
        }
    }

    static Map<String, Object> resolveFeatureFlags(String[] flags) {
        Map<String, Object> resolved = new LinkedHashMap<String, Object>();
        if (flags == null) {
            return resolved;
        }
        for (String flag : flags) {
            if (FLAG_OUTPUT_SWITCHER_ENABLED.equals(flag)) {
                resolved.put(flag, Boolean.TRUE);
            } else if (FLAG_CLIENT_SESSION_ANALYTICS_ENABLED.equals(flag)
                    || FLAG_CLIENT_FEATURE_USAGE_ANALYTICS_ENABLED.equals(flag)) {
                resolved.put(flag, Boolean.FALSE);
            } else if (FLAG_FIRELOG_UPLOAD_MODE.equals(flag)
                    || FLAG_ANALYTICS_LOGGING_BUCKET_SIZE.equals(flag)) {
                resolved.put(flag, Integer.valueOf(0));
            }
        }
        return resolved;
    }

    static Bundle buildFeatureFlagsBundle(String[] flags) {
        Bundle result = new Bundle();
        for (Map.Entry<String, Object> entry : resolveFeatureFlags(flags).entrySet()) {
            Object value = entry.getValue();
            if (value instanceof Boolean) {
                result.putBoolean(entry.getKey(), ((Boolean) value).booleanValue());
            } else if (value instanceof Integer) {
                result.putInt(entry.getKey(), ((Integer) value).intValue());
            }
        }
        return result;
    }
}
