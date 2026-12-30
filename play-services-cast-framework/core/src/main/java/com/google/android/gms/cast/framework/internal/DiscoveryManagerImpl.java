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

import com.google.android.gms.cast.framework.IDiscoveryManager;
import com.google.android.gms.cast.framework.IDiscoveryManagerListener;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

public class DiscoveryManagerImpl extends IDiscoveryManager.Stub {
    private static final String TAG = "GmsCastDiscoveryMgr";

    private final CastContextImpl castContext;
    private final List<IDiscoveryManagerListener> listeners = new CopyOnWriteArrayList<>();
    private volatile boolean discovering;
    private volatile boolean devicesAvailable;

    public DiscoveryManagerImpl(CastContextImpl castContext) {
        this.castContext = castContext;
    }

    @Override
    public void startDiscovery() {
        IMediaRouter router = castContext.getRouter();
        if (router == null) return;
        Bundle selector = castContext.getMergedSelectorAsBundle();
        try {
            int flags = MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY | MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN;
            router.addCallback(selector, flags);
            discovering = true;
            refreshRouteAvailability();
        } catch (RemoteException e) {
            Log.w(TAG, "Failed starting route discovery", e);
        }
    }

    @Override
    public void stopDiscovery() {
        IMediaRouter router = castContext.getRouter();
        if (router == null || !discovering) return;
        try {
            router.removeCallback(castContext.getMergedSelectorAsBundle());
        } catch (RemoteException e) {
            Log.d(TAG, "Failed stopping route discovery", e);
        } finally {
            discovering = false;
        }
    }

    public void refreshRouteAvailability() {
        IMediaRouter router = castContext.getRouter();
        if (router == null) return;
        try {
            boolean available = router.isRouteAvailable(
                    castContext.getMergedSelectorAsBundle(),
                    MediaRouter.AVAILABILITY_FLAG_IGNORE_DEFAULT_ROUTE
            );
            updateDeviceAvailability(available);
        } catch (RemoteException ignored) {
        }
    }

    public void updateDeviceAvailability(boolean available) {
        boolean changed = (this.devicesAvailable != available);
        this.devicesAvailable = available;
        SessionManagerImpl sm = (SessionManagerImpl) castContext.getSessionManagerImpl();
        if (sm != null) {
            sm.onDeviceAvailabilityUpdated(available);
        }
        if (changed) {
            for (IDiscoveryManagerListener listener : listeners) {
                try {
                    listener.onDeviceAvailabilityChanged(available);
                } catch (RemoteException ignored) {
                }
            }
        }
    }

    @Override
    public void addDiscoveryManagerListener(IDiscoveryManagerListener listener) {
        if (listener == null) return;
        removeDiscoveryManagerListener(listener);
        listeners.add(listener);
    }

    @Override
    public void removeDiscoveryManagerListener(IDiscoveryManagerListener listener) {
        if (listener == null) return;
        Object targetKey = unwrapKey(listener);
        for (IDiscoveryManagerListener existing : listeners) {
            Object existingKey = unwrapKey(existing);
            if ((targetKey != null && Objects.equals(targetKey, existingKey))
                    || Objects.equals(existing.asBinder(), listener.asBinder())) {
                listeners.remove(existing);
            }
        }
    }

    private static Object unwrapKey(IDiscoveryManagerListener listener) {
        try {
            IObjectWrapper wrapped = listener.getWrappedThis();
            return wrapped != null ? ObjectWrapper.unwrap(wrapped) : null;
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public IObjectWrapper getWrappedThis() {
        return ObjectWrapper.wrap(this);
    }
}
