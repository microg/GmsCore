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

package com.google.android.gms.cast.framework.internal;

import android.os.Bundle;
import android.os.RemoteException;
import android.util.Log;

import com.google.android.gms.cast.CastDevice;

import java.util.HashSet;
import java.util.Set;

public class MediaRouterCallbackImpl extends IMediaRouterCallback.Stub {
    private static final String TAG = MediaRouterCallbackImpl.class.getSimpleName();
    private static final int CALLBACK_VERSION = CastDynamiteModuleImpl.MODULE_VERSION;

    private final CastContextImpl castContext;
    private final Set<String> discoveredRouteIds = new HashSet<String>();

    public MediaRouterCallbackImpl(CastContextImpl castContext) {
        this.castContext = castContext;
    }

    void clearDiscoveredRoutes() {
        this.discoveredRouteIds.clear();
        this.castContext.updateDeviceAvailability(false);
    }

    @Override
    public void onRouteAdded(String routeId, Bundle extras) {
        if (routeId != null) {
            this.discoveredRouteIds.add(routeId);
        }
        this.castContext.updateDeviceAvailability(!this.discoveredRouteIds.isEmpty());
    }

    @Override
    public void onRouteChanged(String routeId, Bundle extras) {
        if (routeId != null) {
            this.discoveredRouteIds.add(routeId);
        }
        this.castContext.updateDeviceAvailability(!this.discoveredRouteIds.isEmpty());
    }

    @Override
    public void onRouteRemoved(String routeId, Bundle extras) {
        if (routeId != null) {
            this.discoveredRouteIds.remove(routeId);
        }
        this.castContext.updateDeviceAvailability(!this.discoveredRouteIds.isEmpty());
    }

    @Override
    public void onRouteSelected(String routeId, Bundle extras) throws RemoteException {
        handleRouteSelected(routeId, extras);
    }

    @Override
    public void onRouteSelectedWithId(String routeId, String originalRouteId, Bundle extras) throws RemoteException {
        handleRouteSelected(routeId != null ? routeId : originalRouteId, extras);
    }

    private void handleRouteSelected(String routeId, Bundle extras) throws RemoteException {
        if (routeId != null) {
            this.discoveredRouteIds.add(routeId);
            this.castContext.updateDeviceAvailability(true);
        }

        Bundle routeInfoExtras = extras;
        if (routeInfoExtras == null && this.castContext.getRouter() != null && routeId != null) {
            try {
                routeInfoExtras = this.castContext.getRouter().getRouteInfoExtrasById(routeId);
            } catch (RemoteException ex) {
                Log.w(TAG, "Failed to fetch route info extras for " + routeId + ": " + ex.getMessage());
            }
        }
        if (routeInfoExtras == null) {
            routeInfoExtras = new Bundle();
        }

        CastDevice castDevice = CastDevice.getFromBundle(routeInfoExtras);
        this.castContext.getSessionManagerImpl().startSessionForRoute(routeId, castDevice, routeInfoExtras);
    }

    @Override
    public void unknown(String routeId, Bundle extras) {
        Log.d(TAG, "Ignoring unknown MediaRouterCallback event for route " + routeId);
    }

    @Override
    public void onRouteUnselected(String routeId, Bundle extras, int reason) {
        this.castContext.getSessionManagerImpl().onRouteUnselected(routeId, reason);
    }

    @Override
    public int getVersion() {
        return CALLBACK_VERSION;
    }
}
