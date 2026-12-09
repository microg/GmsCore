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

import android.content.Context;
import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;
import android.util.Log;

import androidx.mediarouter.media.MediaRouteSelector;
import androidx.mediarouter.media.MediaRouter;

import com.google.android.gms.cast.CastMediaControlIntent;
import com.google.android.gms.cast.framework.CastOptions;
import com.google.android.gms.cast.framework.IAppVisibilityListener;
import com.google.android.gms.cast.framework.ICastContext;
import com.google.android.gms.cast.framework.IDiscoveryManager;
import com.google.android.gms.cast.framework.ISessionManager;
import com.google.android.gms.cast.framework.ISessionProvider;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class CastContextImpl extends ICastContext.Stub {
    private static final String TAG = CastContextImpl.class.getSimpleName();

    private final SessionManagerImpl sessionManager;
    private final DiscoveryManagerImpl discoveryManager;
    private final MediaRouterCallbackImpl mediaRouterCallback;
    private final Set<IAppVisibilityListener> visibilityListeners = new HashSet<IAppVisibilityListener>();

    private final Context context;
    private final CastOptions options;
    private final IMediaRouter router;
    private final Map<String, ISessionProvider> sessionProviders = new LinkedHashMap<String, ISessionProvider>();
    public ISessionProvider defaultSessionProvider;

    private String currentReceiverApplicationId;
    private MediaRouteSelector mergedSelector;
    private boolean applicationVisible = true;

    public CastContextImpl(IObjectWrapper context, CastOptions options, IMediaRouter router, Map<String, IBinder> sessionProviders) throws RemoteException {
        this.context = (Context) ObjectWrapper.unwrap(context);
        this.options = options;
        this.router = router;
        this.currentReceiverApplicationId = options != null ? options.getReceiverApplicationId() : null;

        this.sessionManager = new SessionManagerImpl(this);
        this.discoveryManager = new DiscoveryManagerImpl(this);
        this.mediaRouterCallback = new MediaRouterCallbackImpl(this);

        updateSessionProviders(this.currentReceiverApplicationId, sessionProviders);
        registerRouterCallbacks();
    }

    private void updateSessionProviders(String receiverApplicationId, Map<?, ?> rawProviders) {
        this.sessionProviders.clear();
        if (rawProviders != null) {
            for (Map.Entry<?, ?> entry : rawProviders.entrySet()) {
                if (entry.getKey() instanceof String) {
                    Object value = entry.getValue();
                    ISessionProvider provider = null;
                    if (value instanceof ISessionProvider) {
                        provider = (ISessionProvider) value;
                    } else if (value instanceof IBinder) {
                        provider = ISessionProvider.Stub.asInterface((IBinder) value);
                    }
                    if (provider != null) {
                        this.sessionProviders.put((String) entry.getKey(), provider);
                    }
                }
            }
        }

        String defaultCategory = null;
        if (receiverApplicationId != null && !receiverApplicationId.isEmpty()) {
            List<String> namespaces = options != null ? options.getSupportedNamespaces() : Collections.<String>emptyList();
            if (namespaces != null && !namespaces.isEmpty()) {
                defaultCategory = CastMediaControlIntent.categoryForCast(receiverApplicationId, namespaces);
            } else {
                defaultCategory = CastMediaControlIntent.categoryForCast(receiverApplicationId);
            }
        }

        this.defaultSessionProvider = defaultCategory != null ? this.sessionProviders.get(defaultCategory) : null;
        if (this.defaultSessionProvider == null && receiverApplicationId != null && !receiverApplicationId.isEmpty()) {
            this.defaultSessionProvider = this.sessionProviders.get(CastMediaControlIntent.categoryForCast(receiverApplicationId));
        }
        if (this.defaultSessionProvider == null && !this.sessionProviders.isEmpty()) {
            this.defaultSessionProvider = this.sessionProviders.values().iterator().next();
        }

        this.mergedSelector = buildMergedSelector(receiverApplicationId);
    }

    private MediaRouteSelector buildMergedSelector(String receiverApplicationId) {
        MediaRouteSelector.Builder builder = new MediaRouteSelector.Builder();
        boolean hasCategory = false;

        for (String category : this.sessionProviders.keySet()) {
            if (category != null && !category.isEmpty()) {
                builder.addControlCategory(category);
                hasCategory = true;
            }
        }

        if (receiverApplicationId != null && !receiverApplicationId.isEmpty()) {
            builder.addControlCategory(CastMediaControlIntent.categoryForCast(receiverApplicationId));
            hasCategory = true;
        }

        if (options != null) {
            for (String extraAppId : options.getRouteDiscoveryReceiverApplicationIds()) {
                if (extraAppId != null && !extraAppId.isEmpty()) {
                    builder.addControlCategory(CastMediaControlIntent.categoryForCast(extraAppId));
                    hasCategory = true;
                }
            }
        }

        if (!hasCategory) {
            builder.addControlCategory(CastMediaControlIntent.CATEGORY_CAST);
        }

        return builder.build();
    }

    private void registerRouterCallbacks() {
        if (this.router == null || this.mergedSelector == null) {
            return;
        }
        try {
            Bundle selectorBundle = this.mergedSelector.asBundle();
            this.router.registerMediaRouterCallbackImpl(selectorBundle, this.mediaRouterCallback);
            this.router.addCallback(selectorBundle, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY);
            boolean available = this.router.isRouteAvailable(selectorBundle, MediaRouter.AVAILABILITY_FLAG_IGNORE_DEFAULT_ROUTE);
            updateDeviceAvailability(available);
        } catch (RemoteException ex) {
            Log.w(TAG, "Failed to register MediaRouter callbacks: " + ex.getMessage());
        }
    }

    private void unregisterRouterCallbacks() {
        if (this.router == null || this.mergedSelector == null) {
            return;
        }
        try {
            this.router.removeCallback(this.mergedSelector.asBundle());
        } catch (RemoteException ex) {
            Log.w(TAG, "Failed to remove MediaRouter callback: " + ex.getMessage());
        }
    }

    void updateDeviceAvailability(boolean available) {
        this.sessionManager.onRouteAvailabilityChanged(available);
        this.discoveryManager.onDeviceAvailabilityChanged(available);
    }

    ISessionProvider findSessionProviderForRoute(String routeId, Bundle extras) {
        if (this.defaultSessionProvider != null) {
            return this.defaultSessionProvider;
        }
        if (!this.sessionProviders.isEmpty()) {
            return this.sessionProviders.values().iterator().next();
        }
        return null;
    }

    MediaRouterCallbackImpl getMediaRouterCallback() {
        return this.mediaRouterCallback;
    }

    @Override
    public Bundle getMergedSelectorAsBundle() throws RemoteException {
        return this.mergedSelector != null ? this.mergedSelector.asBundle() : new Bundle();
    }

    @Override
    public void addVisibilityChangeListener(IAppVisibilityListener listener) {
        if (listener != null) {
            this.visibilityListeners.add(listener);
        }
    }

    @Override
    public void removeVisibilityChangeListener(IAppVisibilityListener listener) {
        if (listener != null) {
            this.visibilityListeners.remove(listener);
        }
    }

    @Override
    public boolean isApplicationVisible() throws RemoteException {
        return this.applicationVisible;
    }

    @Override
    public SessionManagerImpl getSessionManagerImpl() {
        return this.sessionManager;
    }

    @Override
    public IDiscoveryManager getDiscoveryManagerImpl() throws RemoteException {
        return this.discoveryManager;
    }

    @Override
    public void destroy() throws RemoteException {
        this.sessionManager.endCurrentSession(true, false);
        unregisterRouterCallbacks();
        if (this.router != null) {
            try {
                this.router.clearCallbacks();
            } catch (RemoteException ex) {
                Log.w(TAG, "Failed to clear MediaRouter callbacks: " + ex.getMessage());
            }
        }
        this.visibilityListeners.clear();
    }

    @Override
    public void onActivityResumed(IObjectWrapper activity) throws RemoteException {
        if (!this.applicationVisible) {
            this.applicationVisible = true;
            for (IAppVisibilityListener listener : new ArrayList<IAppVisibilityListener>(this.visibilityListeners)) {
                try {
                    listener.onAppEnteredForeground();
                } catch (RemoteException ex) {
                    Log.w(TAG, "Error notifying onAppEnteredForeground: " + ex.getMessage());
                }
            }
            if (this.router != null && this.mergedSelector != null) {
                try {
                    this.router.addCallback(this.mergedSelector.asBundle(), MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY);
                } catch (RemoteException ex) {
                    Log.w(TAG, "Failed to refresh MediaRouter discovery callback: " + ex.getMessage());
                }
            }
        }
    }

    @Override
    public void onActivityPaused(IObjectWrapper activity) throws RemoteException {
        if (this.applicationVisible) {
            this.applicationVisible = false;
            for (IAppVisibilityListener listener : new ArrayList<IAppVisibilityListener>(this.visibilityListeners)) {
                try {
                    listener.onAppEnteredBackground();
                } catch (RemoteException ex) {
                    Log.w(TAG, "Error notifying onAppEnteredBackground: " + ex.getMessage());
                }
            }
        }
    }

    @Override
    public void setReceiverApplicationId(String receiverApplicationId, Map sessionProvidersByCategory) throws RemoteException {
        unregisterRouterCallbacks();
        this.currentReceiverApplicationId = receiverApplicationId;
        this.mediaRouterCallback.clearDiscoveredRoutes();
        updateSessionProviders(receiverApplicationId, sessionProvidersByCategory);
        registerRouterCallbacks();
    }

    public Context getContext() {
        return this.context;
    }

    public IMediaRouter getRouter() {
        return this.router;
    }

    public MediaRouteSelector getMergedSelector() {
        return this.mergedSelector;
    }

    public CastOptions getOptions() {
        return this.options;
    }

    public String getCurrentReceiverApplicationId() {
        return this.currentReceiverApplicationId;
    }

    @Override
    public IObjectWrapper getWrappedThis() throws RemoteException {
        return ObjectWrapper.wrap(this);
    }
}
