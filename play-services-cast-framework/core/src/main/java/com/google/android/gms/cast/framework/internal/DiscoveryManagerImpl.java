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

import android.os.RemoteException;
import android.util.Log;

import androidx.mediarouter.media.MediaRouteSelector;
import androidx.mediarouter.media.MediaRouter;

import com.google.android.gms.cast.framework.IDiscoveryManager;
import com.google.android.gms.cast.framework.IDiscoveryManagerListener;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;

public class DiscoveryManagerImpl extends IDiscoveryManager.Stub {
    private static final String TAG = DiscoveryManagerImpl.class.getSimpleName();

    private final CastContextImpl castContextImpl;
    private final Set<IDiscoveryManagerListener> discoveryManagerListeners = new LinkedHashSet<IDiscoveryManagerListener>();
    private boolean deviceAvailable = false;

    public DiscoveryManagerImpl(CastContextImpl castContextImpl) {
        this.castContextImpl = castContextImpl;
    }

    @Override
    public void startDiscovery() {
        IMediaRouter router = this.castContextImpl.getRouter();
        MediaRouteSelector selector = this.castContextImpl.getMergedSelector();
        if (router != null && selector != null) {
            try {
                router.addCallback(selector.asBundle(), MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN);
            } catch (RemoteException ex) {
                Log.w(TAG, "Error starting Cast discovery: " + ex.getMessage());
            }
        }
    }

    @Override
    public void stopDiscovery() {
        IMediaRouter router = this.castContextImpl.getRouter();
        MediaRouteSelector selector = this.castContextImpl.getMergedSelector();
        if (router != null && selector != null) {
            try {
                router.addCallback(selector.asBundle(), MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY);
            } catch (RemoteException ex) {
                Log.w(TAG, "Error stopping active Cast discovery: " + ex.getMessage());
            }
        }
    }

    void onDeviceAvailabilityChanged(boolean available) {
        if (this.deviceAvailable == available) {
            return;
        }
        this.deviceAvailable = available;
        for (IDiscoveryManagerListener listener : new ArrayList<IDiscoveryManagerListener>(this.discoveryManagerListeners)) {
            try {
                listener.onDeviceAvailabilityChanged(available);
            } catch (RemoteException ex) {
                Log.w(TAG, "Error notifying onDeviceAvailabilityChanged: " + ex.getMessage());
            }
        }
    }

    @Override
    public void addDiscoveryManagerListener(IDiscoveryManagerListener listener) {
        if (listener != null) {
            this.discoveryManagerListeners.add(listener);
            try {
                listener.onDeviceAvailabilityChanged(this.deviceAvailable);
            } catch (RemoteException ex) {
                Log.w(TAG, "Error sending initial device availability: " + ex.getMessage());
            }
        }
    }

    @Override
    public void removeDiscoveryManagerListener(IDiscoveryManagerListener listener) {
        if (listener != null) {
            this.discoveryManagerListeners.remove(listener);
        }
    }

    @Override
    public IObjectWrapper getWrappedThis() throws RemoteException {
        return ObjectWrapper.wrap(this);
    }
}
