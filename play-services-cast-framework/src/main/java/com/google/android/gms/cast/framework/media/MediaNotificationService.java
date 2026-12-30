/*
 * SPDX-FileCopyrightText: 2022 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework.media;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.RemoteException;

import androidx.annotation.Nullable;

import com.google.android.gms.cast.framework.CastContext;

import org.microg.gms.cast.CastDynamiteModule;
import org.microg.gms.common.PublicApi;

@PublicApi
public class MediaNotificationService extends Service {
    public static final String ACTION_UPDATE_NOTIFICATION = "com.google.android.gms.cast.framework.action.UPDATE_NOTIFICATION";

    private IMediaNotificationService delegate;

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            CastContext castContext = CastContext.getSharedInstance(this);
            CastMediaOptions mediaOptions = castContext.getCastOptions().getCastMediaOptions();
            delegate = CastDynamiteModule.newMediaNotificationService(
                    this,
                    castContext.getWrappedThis(),
                    getResources(),
                    mediaOptions
            );
            if (delegate != null) {
                delegate.onCreate();
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (delegate != null) {
            try {
                return delegate.onStartCommand(intent, flags, startId);
            } catch (RemoteException ignored) {
            }
        }
        return super.onStartCommand(intent, flags, startId);
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        if (delegate != null) {
            try {
                return delegate.onBind(intent);
            } catch (RemoteException ignored) {
            }
        }
        return null;
    }

    @Override
    public void onDestroy() {
        if (delegate != null) {
            try {
                delegate.onDestroy();
            } catch (RemoteException ignored) {
            }
        }
        super.onDestroy();
    }
}
