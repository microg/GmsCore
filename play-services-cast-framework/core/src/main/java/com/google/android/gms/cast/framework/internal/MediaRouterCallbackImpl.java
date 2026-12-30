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

import androidx.mediarouter.media.MediaRouter;

import com.google.android.gms.cast.CastDevice;
import com.google.android.gms.cast.framework.ISessionProvider;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

import org.microg.gms.common.Constants;

import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class MediaRouterCallbackImpl extends IMediaRouterCallback.Stub {
    private static final String TAG = "GmsCastRouterCb";

    private final CastContextImpl castContext;
    private final Set<String> knownCastRouteIds = java.util.Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    public MediaRouterCallbackImpl(CastContextImpl castContext) {
        this.castContext = castContext;
    }

    @Override
    public void onRouteAdded(String routeId, Bundle extras) {
        if (routeId != null && hasCastDevice(extras)) {
            knownCastRouteIds.add(routeId);
        }
        refreshDiscovery();
    }

    @Override
    public void onRouteChanged(String routeId, Bundle extras) {
        if (routeId != null && hasCastDevice(extras)) {
            knownCastRouteIds.add(routeId);
        }
        SessionManagerImpl sm = (SessionManagerImpl) castContext.getSessionManagerImpl();
        if (sm != null) {
            SessionImpl active = sm.getCurrentSessionInternal();
            if (active != null && Objects.equals(routeId, active.getRouteId())) {
                active.onRouteChanged(extras);
            }
        }
        refreshDiscovery();
    }

    @Override
    public void onRouteRemoved(String routeId, Bundle extras) {
        if (routeId != null) {
            knownCastRouteIds.remove(routeId);
        }
        refreshDiscovery();
    }

    @Override
    public void onRouteSelected(String routeId, Bundle extras) throws RemoteException {
        handleRouteSelection(routeId, extras);
    }

    @Override
    public void unknown(String routeId, Bundle extras) {
        // Legacy prepare/pre-select hook in older Cast SDK builds
    }

    @Override
    public void onRouteUnselected(String routeId, Bundle extras, int reason) {
        SessionManagerImpl sm = (SessionManagerImpl) castContext.getSessionManagerImpl();
        if (sm == null) return;
        SessionImpl current = sm.getCurrentSessionInternal();
        if (current != null && (routeId == null || Objects.equals(routeId, current.getRouteId()))) {
            boolean stopCasting = (reason == MediaRouter.UNSELECT_REASON_STOPPED)
                    || castContext.getCastOptions().getStopReceiverApplicationWhenEndingSession();
            try {
                sm.endCurrentSession(false, stopCasting);
            } catch (RemoteException e) {
                Log.w(TAG, "Failed ending session on route unselect", e);
            }
        }
        refreshDiscovery();
    }

    @Override
    public int getVersion() {
        return Constants.GMS_VERSION_CODE;
    }

    @Override
    public void onRouteSelectedWithId(String routeId, String fallbackRouteId, Bundle extras) throws RemoteException {
        handleRouteSelection(routeId != null ? routeId : fallbackRouteId, extras);
    }

    private void handleRouteSelection(String routeId, Bundle extras) throws RemoteException {
        if (routeId == null) return;

        SessionManagerImpl sm = (SessionManagerImpl) castContext.getSessionManagerImpl();
        if (sm != null) {
            SessionImpl existing = sm.getCurrentSessionInternal();
            if (existing != null && Objects.equals(routeId, existing.getRouteId())
                    && (existing.isConnecting() || existing.isConnected())) {
                return;
            }
        }

        Bundle resolvedExtras = extras;
        if (!hasCastDevice(resolvedExtras) && castContext.getRouter() != null) {
            Bundle queried = castContext.getRouter().getRouteInfoExtrasById(routeId);
            if (queried != null) {
                resolvedExtras = queried;
            }
        }
        CastDevice castDevice = CastDevice.getFromBundle(resolvedExtras);
        if (castDevice == null) {
            return;
        }
        knownCastRouteIds.add(routeId);

        ISessionProvider provider = castContext.getDefaultSessionProvider();
        if (provider == null) {
            Log.w(TAG, "No default SessionProvider registered for CastContext");
            return;
        }
        IObjectWrapper sessionWrapper = provider.getSession(null);
        Object unwrapped = sessionWrapper != null ? ObjectWrapper.unwrap(sessionWrapper) : null;
        if (!(unwrapped instanceof SessionImpl)) {
            Log.w(TAG, "SessionProvider did not return a valid SessionImpl wrapper");
            return;
        }

        SessionImpl session = (SessionImpl) unwrapped;
        session.start(castContext, castDevice, routeId, resolvedExtras != null ? resolvedExtras : new Bundle());
    }

    private void refreshDiscovery() {
        DiscoveryManagerImpl dm = (DiscoveryManagerImpl) castContext.getDiscoveryManagerImpl();
        if (dm != null) {
            if (!knownCastRouteIds.isEmpty()) {
                dm.updateDeviceAvailability(true);
            } else {
                dm.refreshRouteAvailability();
            }
        }
    }

    private static boolean hasCastDevice(Bundle extras) {
        return CastDevice.getFromBundle(extras) != null;
    }
}
