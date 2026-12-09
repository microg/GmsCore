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
import com.google.android.gms.cast.CastStatusCodes;
import com.google.android.gms.cast.LaunchOptions;
import com.google.android.gms.cast.framework.CastOptions;
import com.google.android.gms.cast.framework.ICastConnectionController;
import com.google.android.gms.cast.framework.ICastSession;
import com.google.android.gms.common.ConnectionResult;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

public class CastSessionImpl extends ICastSession.Stub {
    private static final String TAG = CastSessionImpl.class.getSimpleName();
    private final CastOptions options;
    private final SessionImpl session;
    private final ICastConnectionController controller;
    private String activeSessionId;

    public CastSessionImpl(CastOptions options, IObjectWrapper session, ICastConnectionController controller) throws RemoteException {
        this.options = options;
        Object unwrapped = ObjectWrapper.unwrap(session);
        this.session = unwrapped instanceof SessionImpl ? (SessionImpl) unwrapped : null;
        this.controller = controller;

        if (this.session != null) {
            this.session.setCastSession(this);
        }
    }

    public void launchApplication() throws RemoteException {
        if (this.controller == null || this.options == null) {
            return;
        }
        String appId = this.options.getReceiverApplicationId();
        if (appId == null || appId.isEmpty()) {
            return;
        }
        LaunchOptions launchOptions = this.options.getLaunchOptions();
        if (launchOptions == null) {
            launchOptions = new LaunchOptions();
        }
        this.controller.launchApplication(appId, launchOptions);
    }

    @Override
    public void onConnected(Bundle routeInfoExtra) throws RemoteException {
        if (this.controller == null || this.options == null) {
            return;
        }
        String appId = this.options.getReceiverApplicationId();
        if (this.session != null && this.session.isResuming() && this.session.getSessionId() != null) {
            this.controller.joinApplication(appId, this.session.getSessionId());
        } else {
            launchApplication();
        }
    }

    @Override
    public void onConnectionSuspended(int reason) {
        if (this.session != null) {
            this.session.notifySessionSuspended(reason);
        }
    }

    @Override
    public void onConnectionFailed(ConnectionResult result) {
        int errorCode = result != null ? result.getErrorCode() : CastStatusCodes.NETWORK_ERROR;
        if (this.session == null) {
            return;
        }
        if (this.session.isResuming()) {
            this.session.notifyFailedToResumeSession(errorCode);
        } else if (this.session.isConnecting()) {
            this.session.notifyFailedToStartSession(errorCode);
        } else {
            this.session.notifySessionEnded(errorCode);
        }
    }

    @Override
    public void onApplicationConnectionSuccess(ApplicationMetadata applicationMetadata, String applicationStatus, String sessionId, boolean wasLaunched) {
        this.activeSessionId = sessionId;
        if (this.session != null) {
            this.session.onApplicationConnectionSuccess(applicationMetadata, applicationStatus, sessionId, wasLaunched);
        }
    }

    @Override
    public void onApplicationConnectionFailure(int statusCode) {
        if (this.session != null) {
            this.session.onApplicationConnectionFailure(statusCode);
        }
    }

    @Override
    public void disconnectFromDevice(boolean stopApplication, int reason) {
        if (this.controller != null) {
            try {
                if (stopApplication) {
                    String targetSessionId = this.activeSessionId;
                    if (targetSessionId == null && this.session != null) {
                        targetSessionId = this.session.getSessionId();
                    }
                    this.controller.stopApplication(targetSessionId);
                }
                this.controller.closeConnection(reason);
            } catch (RemoteException ex) {
                Log.w(TAG, "Error disconnecting Cast device: " + ex.getMessage());
            }
        }
        this.activeSessionId = null;
    }
}
