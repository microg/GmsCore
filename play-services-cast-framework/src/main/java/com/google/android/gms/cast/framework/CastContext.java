/*
 * SPDX-FileCopyrightText: 2022 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 * Notice: Portions of this file are reproduced from work created and shared by Google and used
 *         according to terms described in the Creative Commons 4.0 Attribution License.
 *         See https://developers.google.com/readme/policies for details.
 */

package com.google.android.gms.cast.framework;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;
import android.view.KeyEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.mediarouter.media.MediaRouteSelector;

import com.google.android.gms.cast.framework.internal.IMediaRouter;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;

import org.microg.gms.cast.CastDynamiteModule;
import org.microg.gms.cast.CastSessionProvider;
import org.microg.gms.cast.MediaRouterImpl;
import org.microg.gms.common.Constants;
import org.microg.gms.common.PublicApi;

import java.lang.reflect.InvocationTargetException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

@PublicApi
public class CastContext {
    public static final String OPTIONS_PROVIDER_CLASS_NAME_KEY = "com.google.android.gms.cast.framework.OPTIONS_PROVIDER_CLASS_NAME";

    private static volatile CastContext sharedInstance;
    private static final Object INIT_LOCK = new Object();

    private final Context appContext;
    private final CastOptions castOptions;
    private final IMediaRouter mediaRouter;
    private final List<SessionProvider> additionalSessionProviders;
    private CastSessionProvider castSessionProvider;
    private final ICastContext delegate;
    private final SessionManager sessionManager;
    private final DiscoveryManager discoveryManager;

    @Nullable
    public static CastContext getSharedInstance() {
        return sharedInstance;
    }

    @Deprecated
    @NonNull
    public static CastContext getSharedInstance(@NonNull Context context) {
        if (sharedInstance == null) {
            synchronized (INIT_LOCK) {
                if (sharedInstance == null) {
                    Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
                    OptionsProvider optionsProvider = getOptionsProvider(appCtx);
                    CastOptions castOptions = optionsProvider.getCastOptions(appCtx);
                    try {
                        sharedInstance = new CastContext(appCtx, castOptions, optionsProvider.getAdditionalSessionProviders(appCtx));
                    } catch (ModuleUnavailableException e) {
                        throw new RuntimeException(e);
                    }
                }
            }
        }
        return sharedInstance;
    }

    @NonNull
    public static Task<CastContext> getSharedInstance(@NonNull Context context, @NonNull Executor executor) {
        if (sharedInstance != null) {
            return Tasks.forResult(sharedInstance);
        }
        Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        OptionsProvider optionsProvider = getOptionsProvider(appCtx);
        CastOptions castOptions = optionsProvider.getCastOptions(appCtx);
        List<SessionProvider> extraProviders = optionsProvider.getAdditionalSessionProviders(appCtx);
        return Tasks.call(executor, () -> {
            synchronized (INIT_LOCK) {
                if (sharedInstance == null) {
                    sharedInstance = new CastContext(appCtx, castOptions, extraProviders);
                }
                return sharedInstance;
            }
        });
    }

    private CastContext(Context appContext, CastOptions castOptions, @Nullable List<SessionProvider> additionalSessionProviders)
            throws ModuleUnavailableException {
        this.appContext = appContext;
        this.castOptions = castOptions != null ? castOptions : new CastOptions.Builder().build();
        this.mediaRouter = new MediaRouterImpl(appContext);
        this.additionalSessionProviders = additionalSessionProviders;
        this.castSessionProvider = new CastSessionProvider(appContext, this.castOptions);
        try {
            this.delegate = CastDynamiteModule.newCastContext(appContext, this.castOptions, mediaRouter, getSessionProviderMap());
            this.sessionManager = new SessionManager(appContext, delegate.getSessionManagerImpl());
            this.discoveryManager = new DiscoveryManager(appContext, delegate.getDiscoveryManagerImpl());
        } catch (RemoteException e) {
            throw new IllegalStateException("Failed to call Cast dynamite module", e);
        }
    }

    @NonNull
    public CastOptions getCastOptions() {
        return castOptions;
    }

    @NonNull
    public SessionManager getSessionManager() {
        return sessionManager;
    }

    @NonNull
    public DiscoveryManager getDiscoveryManager() {
        return discoveryManager;
    }

    @Nullable
    public MediaRouteSelector getMergedSelector() {
        try {
            Bundle bundle = delegate.getMergedSelectorAsBundle();
            return bundle != null ? MediaRouteSelector.fromBundle(bundle) : null;
        } catch (RemoteException e) {
            return null;
        }
    }

    public int getCastState() {
        return sessionManager.getCastState();
    }

    public void addCastStateListener(@NonNull CastStateListener listener) throws NullPointerException {
        sessionManager.addCastStateListener(listener);
    }

    public void removeCastStateListener(@NonNull CastStateListener listener) {
        sessionManager.removeCastStateListener(listener);
    }

    public void addAppVisibilityListener(@NonNull AppVisibilityListener listener) throws NullPointerException {
        if (listener == null) throw new NullPointerException("AppVisibilityListener must not be null");
        try {
            delegate.addVisibilityChangeListener(new AppVisibilityListenerStub(listener));
        } catch (RemoteException ignored) {
        }
    }

    public void removeAppVisibilityListener(@NonNull AppVisibilityListener listener) {
        if (listener == null) return;
        try {
            delegate.removeVisibilityChangeListener(new AppVisibilityListenerStub(listener));
        } catch (RemoteException ignored) {
        }
    }

    @Deprecated
    public boolean isAppVisible() {
        try {
            return delegate.isApplicationVisible();
        } catch (RemoteException e) {
            return true;
        }
    }

    public void setReceiverApplicationId(@NonNull String applicationId) {
        if (applicationId == null) return;
        this.castOptions.setReceiverApplicationId(applicationId);
        this.castSessionProvider = new CastSessionProvider(appContext, this.castOptions);
        try {
            delegate.setReceiverApplicationId(applicationId, getSessionProviderMap());
        } catch (RemoteException ignored) {
        }
    }

    @Deprecated
    public boolean onDispatchVolumeKeyEventBeforeJellyBean(KeyEvent event) {
        return false;
    }

    public IObjectWrapper getWrappedThis() {
        try {
            return delegate.getWrappedThis();
        } catch (RemoteException e) {
            return null;
        }
    }

    private Map<String, IBinder> getSessionProviderMap() {
        Map<String, IBinder> map = new HashMap<>();
        if (castSessionProvider != null) {
            map.put(castSessionProvider.getCategory(), castSessionProvider.asBinder());
        }
        if (additionalSessionProviders != null) {
            for (SessionProvider sessionProvider : additionalSessionProviders) {
                if (sessionProvider == null) {
                    throw new IllegalArgumentException("Additional SessionProvider must not be null.");
                }
                if (sessionProvider.getCategory() == null || sessionProvider.getCategory().isEmpty()) {
                    throw new IllegalArgumentException("Category for SessionProvider must not be null or empty string.");
                }
                if (map.containsKey(sessionProvider.getCategory())) {
                    throw new IllegalArgumentException("SessionProvider for category " + sessionProvider.getCategory() + " already added");
                }
                map.put(sessionProvider.getCategory(), sessionProvider.asBinder());
            }
        }
        return map;
    }

    private static OptionsProvider getOptionsProvider(Context context) {
        try {
            Bundle metaData = context.getPackageManager()
                    .getApplicationInfo(context.getPackageName(), PackageManager.GET_META_DATA).metaData;
            if (metaData == null) {
                throw new IllegalStateException("Application metadata is null");
            }
            String optionsProviderClassName = metaData.getString(OPTIONS_PROVIDER_CLASS_NAME_KEY);
            if (optionsProviderClassName != null) {
                return Class.forName(optionsProviderClassName)
                        .asSubclass(OptionsProvider.class)
                        .getDeclaredConstructor()
                        .newInstance();
            }
            throw new IllegalStateException("The fully qualified name of the implementation of OptionsProvider must be provided as a metadata in the AndroidManifest.xml with key com.google.android.gms.cast.framework.OPTIONS_PROVIDER_CLASS_NAME.");
        } catch (PackageManager.NameNotFoundException | ClassNotFoundException | NoSuchMethodException
                 | IllegalAccessException | InstantiationException | InvocationTargetException e) {
            throw new IllegalStateException("Failed to initialize CastContext.", e);
        }
    }

    private static final class AppVisibilityListenerStub extends IAppVisibilityListener.Stub {
        private final AppVisibilityListener listener;

        AppVisibilityListenerStub(AppVisibilityListener listener) {
            this.listener = listener;
        }

        @Override
        public IObjectWrapper getThisObject() {
            return ObjectWrapper.wrap(listener);
        }

        @Override
        public void onAppEnteredForeground() {
            listener.onAppEnteredForeground();
        }

        @Override
        public void onAppEnteredBackground() {
            listener.onAppEnteredBackground();
        }

        @Override
        public int getSupportedVersion() {
            return Constants.GMS_VERSION_CODE;
        }
    }
}
