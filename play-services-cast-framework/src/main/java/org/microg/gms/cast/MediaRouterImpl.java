/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.cast;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.mediarouter.media.MediaRouteSelector;
import androidx.mediarouter.media.MediaRouter;

import com.google.android.gms.cast.framework.internal.IMediaRouter;
import com.google.android.gms.cast.framework.internal.IMediaRouterCallback;

import org.microg.gms.common.Constants;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class MediaRouterImpl extends IMediaRouter.Stub {
    private static final String TAG = "GmsCastMediaRouter";

    private final Context context;
    private final Handler mainHandler;
    private final Map<MediaRouteSelector, List<MediaRouter.Callback>> registeredCallbacks = new HashMap<>();
    private volatile MediaRouter routerInstance;

    public MediaRouterImpl(Context context) {
        this.context = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        this.mainHandler = new Handler(Looper.getMainLooper());
    }

    private MediaRouter getRouterOnMain() {
        if (routerInstance == null) {
            routerInstance = MediaRouter.getInstance(context);
        }
        return routerInstance;
    }

    private void runOnMainSync(Runnable task) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
            return;
        }
        final Object lock = new Object();
        final boolean[] finished = {false};
        mainHandler.post(() -> {
            try {
                task.run();
            } finally {
                synchronized (lock) {
                    finished[0] = true;
                    lock.notifyAll();
                }
            }
        });
        synchronized (lock) {
            while (!finished[0]) {
                try {
                    lock.wait(2000L);
                    break;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }

    @Override
    public void registerMediaRouterCallbackImpl(Bundle selectorBundle, IMediaRouterCallback callback) {
        if (selectorBundle == null || callback == null) return;
        MediaRouteSelector selector = MediaRouteSelector.fromBundle(selectorBundle);
        if (selector == null) return;

        MediaRouter.Callback routerCallback = new MediaRouter.Callback() {
            @Override
            public void onRouteAdded(@NonNull MediaRouter router, @NonNull MediaRouter.RouteInfo route) {
                try {
                    callback.onRouteAdded(route.getId(), safeExtras(route));
                } catch (RemoteException e) {
                    Log.d(TAG, "onRouteAdded remote error", e);
                }
            }

            @Override
            public void onRouteChanged(@NonNull MediaRouter router, @NonNull MediaRouter.RouteInfo route) {
                try {
                    callback.onRouteChanged(route.getId(), safeExtras(route));
                } catch (RemoteException e) {
                    Log.d(TAG, "onRouteChanged remote error", e);
                }
            }

            @Override
            public void onRouteRemoved(@NonNull MediaRouter router, @NonNull MediaRouter.RouteInfo route) {
                try {
                    callback.onRouteRemoved(route.getId(), safeExtras(route));
                } catch (RemoteException e) {
                    Log.d(TAG, "onRouteRemoved remote error", e);
                }
            }

            @Override
            public void onRouteSelected(@NonNull MediaRouter router, @NonNull MediaRouter.RouteInfo route, int reason) {
                try {
                    int cbVersion = 0;
                    try {
                        cbVersion = callback.getVersion();
                    } catch (Exception ignored) {
                    }
                    if (cbVersion >= 220400000) {
                        callback.onRouteSelectedWithId(route.getId(), route.getId(), safeExtras(route));
                    } else {
                        callback.onRouteSelected(route.getId(), safeExtras(route));
                    }
                } catch (RemoteException e) {
                    Log.d(TAG, "onRouteSelected remote error", e);
                }
            }

            @Override
            public void onRouteUnselected(@NonNull MediaRouter router, @NonNull MediaRouter.RouteInfo route, int reason) {
                try {
                    callback.onRouteUnselected(route.getId(), safeExtras(route), reason);
                } catch (RemoteException e) {
                    Log.d(TAG, "onRouteUnselected remote error", e);
                }
            }
        };

        synchronized (registeredCallbacks) {
            List<MediaRouter.Callback> list = registeredCallbacks.get(selector);
            if (list == null) {
                list = new ArrayList<>();
                registeredCallbacks.put(selector, list);
            }
            list.add(routerCallback);
        }
    }

    @Override
    public void addCallback(Bundle selectorBundle, int flags) {
        if (selectorBundle == null) return;
        MediaRouteSelector selector = MediaRouteSelector.fromBundle(selectorBundle);
        if (selector == null) return;
        runOnMainSync(() -> {
            MediaRouter router = getRouterOnMain();
            List<MediaRouter.Callback> callbacks;
            synchronized (registeredCallbacks) {
                List<MediaRouter.Callback> existing = registeredCallbacks.get(selector);
                callbacks = existing != null ? new ArrayList<>(existing) : new ArrayList<>();
            }
            for (MediaRouter.Callback cb : callbacks) {
                router.addCallback(selector, cb, flags);
            }
        });
    }

    @Override
    public void removeCallback(Bundle selectorBundle) {
        if (selectorBundle == null) return;
        MediaRouteSelector selector = MediaRouteSelector.fromBundle(selectorBundle);
        if (selector == null) return;
        runOnMainSync(() -> {
            MediaRouter router = getRouterOnMain();
            List<MediaRouter.Callback> callbacks;
            synchronized (registeredCallbacks) {
                List<MediaRouter.Callback> existing = registeredCallbacks.get(selector);
                callbacks = existing != null ? new ArrayList<>(existing) : new ArrayList<>();
            }
            for (MediaRouter.Callback cb : callbacks) {
                router.removeCallback(cb);
            }
        });
    }

    @Override
    public boolean isRouteAvailable(Bundle selectorBundle, int flags) {
        if (selectorBundle == null) return false;
        MediaRouteSelector selector = MediaRouteSelector.fromBundle(selectorBundle);
        if (selector == null) return false;
        final boolean[] available = {false};
        runOnMainSync(() -> available[0] = getRouterOnMain().isRouteAvailable(selector, flags));
        return available[0];
    }

    @Override
    public void selectRouteById(String routeId) {
        if (routeId == null) return;
        runOnMainSync(() -> {
            MediaRouter router = getRouterOnMain();
            for (MediaRouter.RouteInfo route : router.getRoutes()) {
                if (Objects.equals(routeId, route.getId())) {
                    router.selectRoute(route);
                    break;
                }
            }
        });
    }

    @Override
    public void selectDefaultRoute() {
        runOnMainSync(() -> {
            MediaRouter router = getRouterOnMain();
            router.selectRoute(router.getDefaultRoute());
        });
    }

    @Override
    public boolean isDefaultRouteSelected() {
        final boolean[] isDefault = {true};
        runOnMainSync(() -> {
            MediaRouter router = getRouterOnMain();
            MediaRouter.RouteInfo selected = router.getSelectedRoute();
            MediaRouter.RouteInfo def = router.getDefaultRoute();
            isDefault[0] = (selected != null && def != null && Objects.equals(selected.getId(), def.getId()));
        });
        return isDefault[0];
    }

    @Override
    public Bundle getRouteInfoExtrasById(String routeId) {
        if (routeId == null) return null;
        final Bundle[] result = {null};
        runOnMainSync(() -> {
            MediaRouter router = getRouterOnMain();
            for (MediaRouter.RouteInfo route : router.getRoutes()) {
                if (Objects.equals(routeId, route.getId())) {
                    result[0] = safeExtras(route);
                    break;
                }
            }
        });
        return result[0];
    }

    @Override
    public String getSelectedRouteId() {
        final String[] selectedId = {null};
        runOnMainSync(() -> {
            MediaRouter.RouteInfo selected = getRouterOnMain().getSelectedRoute();
            if (selected != null) {
                selectedId[0] = selected.getId();
            }
        });
        return selectedId[0];
    }

    @Override
    public int getSupportedVersion() {
        return Constants.GMS_VERSION_CODE;
    }

    @Override
    public void clearCallbacks() {
        runOnMainSync(() -> {
            MediaRouter router = getRouterOnMain();
            synchronized (registeredCallbacks) {
                for (List<MediaRouter.Callback> list : registeredCallbacks.values()) {
                    for (MediaRouter.Callback cb : list) {
                        router.removeCallback(cb);
                    }
                }
                registeredCallbacks.clear();
            }
        });
    }

    @Override
    public boolean isBluetoothRouteSelected() {
        final boolean[] bt = {false};
        runOnMainSync(() -> {
            MediaRouter.RouteInfo selected = getRouterOnMain().getSelectedRoute();
            bt[0] = selected != null && selected.isBluetooth();
        });
        return bt[0];
    }

    @Override
    public void unselect(int reason) {
        runOnMainSync(() -> getRouterOnMain().unselect(reason));
    }

    private static Bundle safeExtras(MediaRouter.RouteInfo route) {
        Bundle extras = route.getExtras();
        return extras != null ? new Bundle(extras) : new Bundle();
    }
}
