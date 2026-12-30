/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework.internal;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

import com.google.android.gms.cast.framework.IDiscoveryManager;
import com.google.android.gms.cast.framework.IReconnectionService;
import com.google.android.gms.cast.framework.ISessionManager;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

public class ReconnectionServiceImpl extends IReconnectionService.Stub {
    private final Service clientService;
    private final ISessionManager sessionManager;
    private final IDiscoveryManager discoveryManager;

    public ReconnectionServiceImpl(
            IObjectWrapper serviceWrapper,
            IObjectWrapper sessionManagerWrapper,
            IObjectWrapper discoveryManagerWrapper) {
        Object svc = serviceWrapper != null ? ObjectWrapper.unwrap(serviceWrapper) : null;
        this.clientService = svc instanceof Service ? (Service) svc : null;

        Object sm = sessionManagerWrapper != null ? ObjectWrapper.unwrap(sessionManagerWrapper) : null;
        this.sessionManager = sm instanceof ISessionManager ? (ISessionManager) sm : null;

        Object dm = discoveryManagerWrapper != null ? ObjectWrapper.unwrap(discoveryManagerWrapper) : null;
        this.discoveryManager = dm instanceof IDiscoveryManager ? (IDiscoveryManager) dm : null;
    }

    @Override
    public void onCreate() {
        if (discoveryManager != null) {
            try {
                discoveryManager.startDiscovery();
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return Service.START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
    }
}
