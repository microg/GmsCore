/*
 * SPDX-FileCopyrightText: 2022 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.cast;

import android.app.Service;
import android.content.Context;
import android.content.res.Resources;
import android.os.AsyncTask;
import android.os.IBinder;
import android.os.RemoteException;

import androidx.annotation.NonNull;

import com.google.android.gms.cast.framework.CastOptions;
import com.google.android.gms.cast.framework.ICastConnectionController;
import com.google.android.gms.cast.framework.ICastContext;
import com.google.android.gms.cast.framework.ICastSession;
import com.google.android.gms.cast.framework.IReconnectionService;
import com.google.android.gms.cast.framework.ISession;
import com.google.android.gms.cast.framework.ISessionProxy;
import com.google.android.gms.cast.framework.ModuleUnavailableException;
import com.google.android.gms.cast.framework.internal.ICastDynamiteModule;
import com.google.android.gms.cast.framework.internal.IMediaRouter;
import com.google.android.gms.cast.framework.media.CastMediaOptions;
import com.google.android.gms.cast.framework.media.IMediaNotificationService;
import com.google.android.gms.cast.framework.media.internal.IFetchBitmapTask;
import com.google.android.gms.cast.framework.media.internal.IFetchBitmapTaskProgressPublisher;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;
import com.google.android.gms.dynamite.DynamiteModule;

import java.util.Map;

public class CastDynamiteModule {
    public static final String MODULE_ID = "com.google.android.gms.cast.framework.dynamite";
    public static final String MODULE_IMPL_CLASS = "com.google.android.gms.cast.framework.internal.CastDynamiteModuleImpl";

    public static ICastContext newCastContext(
            Context context,
            CastOptions castOptions,
            IMediaRouter mediaRouter,
            Map<String, IBinder> sessionProviderMap) throws ModuleUnavailableException, RemoteException {
        return getInterface(context).newCastContextImpl(
                ObjectWrapper.wrap(context), castOptions, mediaRouter, sessionProviderMap);
    }

    public static ISession newSession(
            Context context,
            String category,
            String sessionId,
            ISessionProxy proxy) {
        try {
            return getInterface(context).newSessionImpl(category, sessionId, proxy);
        } catch (RemoteException | ModuleUnavailableException e) {
            return null;
        }
    }

    public static ICastSession newCastSession(
            Context context,
            CastOptions options,
            IObjectWrapper wrappedSession,
            ICastConnectionController controller) {
        try {
            return getInterface(context).newCastSessionImpl(options, wrappedSession, controller);
        } catch (RemoteException | ModuleUnavailableException e) {
            return null;
        }
    }

    public static IMediaNotificationService newMediaNotificationService(
            Service service,
            IObjectWrapper castContext,
            Resources resources,
            CastMediaOptions options) {
        try {
            return getInterface(service.getApplicationContext()).newMediaNotificationServiceImpl(
                    ObjectWrapper.wrap(service),
                    castContext,
                    ObjectWrapper.wrap(resources),
                    options
            );
        } catch (RemoteException | ModuleUnavailableException e) {
            return null;
        }
    }

    public static IReconnectionService newReconnectionService(
            Service service,
            IObjectWrapper sessionManager,
            IObjectWrapper discoveryManager) {
        try {
            return getInterface(service.getApplicationContext()).newReconnectionServiceImpl(
                    ObjectWrapper.wrap(service), sessionManager, discoveryManager);
        } catch (RemoteException | ModuleUnavailableException e) {
            return null;
        }
    }

    public static IFetchBitmapTask newFetchBitmapTask(
            Context context,
            AsyncTask<?, ?, ?> asyncTask,
            IFetchBitmapTaskProgressPublisher progressPublisher,
            int width,
            int height,
            boolean filter,
            long maxBytes,
            int i3,
            int i4,
            int i5) {
        try {
            ICastDynamiteModule module = getInterface(context);
            if (module.getVersion() >= 233700000) {
                return module.newFetchBitmapTaskImplV2(
                        ObjectWrapper.wrap(context.getApplicationContext()),
                        ObjectWrapper.wrap(asyncTask),
                        progressPublisher,
                        width, height, filter, maxBytes, i3, i4, i5
                );
            }
            return module.newFetchBitmapTaskImpl(
                    ObjectWrapper.wrap(asyncTask),
                    progressPublisher,
                    width, height, filter, maxBytes, i3, i4, i5
            );
        } catch (RemoteException | ModuleUnavailableException e) {
            return null;
        }
    }

    @NonNull
    public static ICastDynamiteModule getInterface(Context context) throws ModuleUnavailableException {
        try {
            IBinder binder = DynamiteModule.load(context, DynamiteModule.PREFER_REMOTE, MODULE_ID)
                    .instantiate(MODULE_IMPL_CLASS);
            return ICastDynamiteModule.Stub.asInterface(binder);
        } catch (DynamiteModule.LoadingException e) {
            throw new ModuleUnavailableException(e);
        }
    }
}
