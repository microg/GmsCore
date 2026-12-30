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

import com.google.android.gms.cast.CastMediaControlIntent;
import com.google.android.gms.cast.framework.CastOptions;
import com.google.android.gms.cast.framework.IAppVisibilityListener;
import com.google.android.gms.cast.framework.ICastContext;
import com.google.android.gms.cast.framework.IDiscoveryManager;
import com.google.android.gms.cast.framework.ISessionManager;
import com.google.android.gms.cast.framework.ISessionProvider;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

public class CastContextImpl extends ICastContext.Stub {
    private static final String TAG = "GmsCastContextImpl";

    private final Context context;
    private final CastOptions options;
    private final IMediaRouter router;
    private final Map<String, ISessionProvider> sessionProviders = new HashMap<>();
    private final List<IAppVisibilityListener> visibilityListeners = new CopyOnWriteArrayList<>();

    private SessionManagerImpl sessionManager;
    private DiscoveryManagerImpl discoveryManager;
    private MediaRouterCallbackImpl routerCallback;
    private ISessionProvider defaultSessionProvider;
    private MediaRouteSelector mergedSelector;
    private volatile boolean appVisible = true;

    public CastContextImpl(
            IObjectWrapper contextWrapper,
            CastOptions options,
            IMediaRouter router,
            Map<String, IBinder> providerBinders) throws RemoteException {
        Object unwrapped = contextWrapper != null ? ObjectWrapper.unwrap(contextWrapper) : null;
        this.context = unwrapped instanceof Context ? (Context) unwrapped : null;
        this.options = options != null ? options : new CastOptions.Builder().build();
        this.router = router;

        updateProvidersAndSelector(this.options.getReceiverApplicationId(), providerBinders);
        this.sessionManager = new SessionManagerImpl(this);
        this.discoveryManager = new DiscoveryManagerImpl(this);
        registerRouterCallbacks();
    }

    private synchronized void updateProvidersAndSelector(String receiverAppId, Map<String, IBinder> providerBinders) {
        sessionProviders.clear();
        if (providerBinders != null) {
            for (Map.Entry<String, IBinder> entry : providerBinders.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    sessionProviders.put(entry.getKey(), ISessionProvider.Stub.asInterface(entry.getValue()));
                }
            }
        }

        String resolvedAppId = (receiverAppId != null && !receiverAppId.isEmpty())
                ? receiverAppId
                : CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID;
        List<String> namespaces = options.getSupportedNamespaces();
        String defaultCategory = (namespaces == null || namespaces.isEmpty())
                ? CastMediaControlIntent.categoryForCast(resolvedAppId)
                : CastMediaControlIntent.categoryForCast(resolvedAppId, namespaces);

        defaultSessionProvider = sessionProviders.get(defaultCategory);
        if (defaultSessionProvider == null && !sessionProviders.isEmpty()) {
            defaultSessionProvider = sessionProviders.values().iterator().next();
        }

        MediaRouteSelector.Builder builder = new MediaRouteSelector.Builder()
                .addControlCategory(CastMediaControlIntent.CATEGORY_CAST)
                .addControlCategory(defaultCategory);
        for (String category : sessionProviders.keySet()) {
            builder.addControlCategory(category);
        }
        for (String extraAppId : options.getRouteDiscoveryReceiverApplicationIds()) {
            if (extraAppId != null && !extraAppId.isEmpty()) {
                builder.addControlCategory(CastMediaControlIntent.categoryForCast(extraAppId));
            }
        }
        mergedSelector = builder.build();
    }

    private void registerRouterCallbacks() {
        if (router == null || mergedSelector == null) return;
        try {
            Bundle selectorBundle = mergedSelector.asBundle();
            if (routerCallback == null) {
                routerCallback = new MediaRouterCallbackImpl(this);
            }
            router.registerMediaRouterCallbackImpl(selectorBundle, routerCallback);
            discoveryManager.startDiscovery();
        } catch (RemoteException e) {
            Log.w(TAG, "Failed registering MediaRouter callback", e);
        }
    }

    public Context getContext() {
        return context;
    }

    public CastOptions getCastOptions() {
        return options;
    }

    public IMediaRouter getRouter() {
        return router;
    }

    public synchronized ISessionProvider getDefaultSessionProvider() {
        return defaultSessionProvider;
    }

    @Override
    public synchronized Bundle getMergedSelectorAsBundle() {
        return mergedSelector != null ? mergedSelector.asBundle() : new Bundle();
    }

    @Override
    public boolean isApplicationVisible() {
        return appVisible;
    }

    @Override
    public void addVisibilityChangeListener(IAppVisibilityListener listener) {
        if (listener == null) return;
        removeVisibilityChangeListener(listener);
        visibilityListeners.add(listener);
    }

    @Override
    public void removeVisibilityChangeListener(IAppVisibilityListener listener) {
        if (listener == null) return;
        Object targetKey = unwrapVisibilityKey(listener);
        for (IAppVisibilityListener existing : visibilityListeners) {
            Object existingKey = unwrapVisibilityKey(existing);
            if ((targetKey != null && Objects.equals(targetKey, existingKey))
                    || Objects.equals(existing.asBinder(), listener.asBinder())) {
                visibilityListeners.remove(existing);
            }
        }
    }

    private static Object unwrapVisibilityKey(IAppVisibilityListener listener) {
        try {
            IObjectWrapper wrapper = listener.getThisObject();
            return wrapper != null ? ObjectWrapper.unwrap(wrapper) : null;
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public ISessionManager getSessionManagerImpl() {
        return sessionManager;
    }

    @Override
    public IDiscoveryManager getDiscoveryManagerImpl() {
        return discoveryManager;
    }

    @Override
    public void destroy() {
        if (discoveryManager != null) {
            discoveryManager.stopDiscovery();
        }
        if (router != null) {
            try {
                router.clearCallbacks();
            } catch (RemoteException ignored) {
            }
        }
    }

    @Override
    public void onActivityResumed(IObjectWrapper activity) {
        if (!appVisible) {
            appVisible = true;
            for (IAppVisibilityListener l : visibilityListeners) {
                try {
                    l.onAppEnteredForeground();
                } catch (RemoteException ignored) {
                }
            }
        }
        if (discoveryManager != null) {
            discoveryManager.startDiscovery();
        }
    }

    @Override
    public void onActivityPaused(IObjectWrapper activity) {
        if (appVisible) {
            appVisible = false;
            for (IAppVisibilityListener l : visibilityListeners) {
                try {
                    l.onAppEnteredBackground();
                } catch (RemoteException ignored) {
                }
            }
        }
    }

    @Override
    public IObjectWrapper getWrappedThis() {
        return ObjectWrapper.wrap(this);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void setReceiverApplicationId(String receiverApplicationId, Map sessionProvidersByCategory) {
        if (discoveryManager != null) {
            discoveryManager.stopDiscovery();
        }
        if (router != null) {
            try {
                router.clearCallbacks();
            } catch (RemoteException ignored) {
            }
        }
        options.setReceiverApplicationId(receiverApplicationId);
        updateProvidersAndSelector(receiverApplicationId, sessionProvidersByCategory);
        registerRouterCallbacks();
    }
}
