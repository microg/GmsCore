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

import com.google.android.gms.cast.ApplicationMetadata;
import com.google.android.gms.cast.CastMediaControlIntent;
import com.google.android.gms.cast.CastStatusCodes;
import com.google.android.gms.cast.framework.CastOptions;
import com.google.android.gms.cast.framework.ICastConnectionController;
import com.google.android.gms.cast.framework.ICastSession;
import com.google.android.gms.common.ConnectionResult;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

public class CastSessionImpl extends ICastSession.Stub {
    private static final String TAG = "GmsCastSessionDelegate";

    private final CastOptions options;
    private final SessionImpl session;
    private final ICastConnectionController controller;
    private volatile String receiverSessionId;

    public CastSessionImpl(CastOptions options, IObjectWrapper sessionWrapper, ICastConnectionController controller) {
        this.options = options != null ? options : new CastOptions.Builder().build();
        Object unwrapped = sessionWrapper != null ? ObjectWrapper.unwrap(sessionWrapper) : null;
        this.session = unwrapped instanceof SessionImpl ? (SessionImpl) unwrapped : null;
        this.controller = controller;
        if (this.session != null) {
            this.session.setCastSession(this);
        }
    }

    private String resolveApplicationId() {
        String appId = options.getReceiverApplicationId();
        if (appId == null || appId.isEmpty()) {
            return CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID;
        }
        return appId;
    }

    @Override
    public void onConnected(Bundle connectionHint) throws RemoteException {
        if (controller == null) return;
        String appId = resolveApplicationId();
        if (session != null && session.isResuming()) {
            String savedSessionId = session.getSessionId();
            controller.joinApplication(appId, savedSessionId);
        } else {
            controller.launchApplication(appId, options.getLaunchOptions());
        }
    }

    @Override
    public void onConnectionSuspended(int cause) {
        if (session != null) {
            session.notifySessionSuspended(cause);
        }
    }

    @Override
    public void onConnectionFailed(ConnectionResult result) {
        int errorCode = result != null ? result.getErrorCode() : CastStatusCodes.NETWORK_ERROR;
        if (session != null) {
            session.onApplicationConnectionFailure(errorCode);
        }
    }

    @Override
    public void onApplicationConnectionSuccess(
            ApplicationMetadata applicationMetadata,
            String applicationStatus,
            String sessionId,
            boolean wasLaunched) {
        this.receiverSessionId = sessionId;
        if (session != null) {
            session.onApplicationConnectionSuccess(applicationMetadata, applicationStatus, sessionId, wasLaunched);
        }
    }

    @Override
    public void onApplicationConnectionFailure(int statusCode) {
        if (session != null) {
            session.onApplicationConnectionFailure(statusCode);
        }
    }

    @Override
    public void disconnectFromDevice(boolean stopCasting, int statusCode) {
        if (controller != null) {
            try {
                if (stopCasting) {
                    controller.stopApplication(receiverSessionId);
                }
                controller.onDisconnected(statusCode);
            } catch (RemoteException e) {
                Log.w(TAG, "Error disconnecting CastConnectionController", e);
            }
        }
        receiverSessionId = null;
        if (session != null) {
            session.notifySessionEnded(statusCode);
        }
    }
}
