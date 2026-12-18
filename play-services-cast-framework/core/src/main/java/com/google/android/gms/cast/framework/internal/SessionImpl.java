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
import com.google.android.gms.cast.CastDevice;
import com.google.android.gms.cast.CastStatusCodes;
import com.google.android.gms.cast.framework.ISession;
import com.google.android.gms.cast.framework.ISessionProxy;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

public class SessionImpl extends ISession.Stub {
    private static final String TAG = SessionImpl.class.getSimpleName();

    private static final int STATE_DISCONNECTED = 0;
    private static final int STATE_STARTING = 1;
    private static final int STATE_CONNECTED = 2;
    private static final int STATE_RESUMING = 3;
    private static final int STATE_SUSPENDED = 4;
    private static final int STATE_ENDING = 5;

    private final String category;
    private String sessionId;
    private final ISessionProxy proxy;

    private CastSessionImpl castSession;

    private CastContextImpl castContext;
    private CastDevice castDevice;
    private Bundle routeInfoExtra;

    private int state = STATE_DISCONNECTED;
    private String routeId = null;

    public SessionImpl(String category, String sessionId, ISessionProxy proxy) {
        this.category = category;
        this.sessionId = sessionId;
        this.proxy = proxy;
    }

    public void start(CastContextImpl castContext, CastDevice castDevice, String routeId, Bundle routeInfoExtra) throws RemoteException {
        this.castContext = castContext;
        this.castDevice = castDevice;
        this.routeInfoExtra = routeInfoExtra;
        this.routeId = routeId;
        this.state = STATE_STARTING;

        if (this.proxy != null) {
            try {
                this.proxy.onStarting(routeInfoExtra);
            } catch (RemoteException ex) {
                Log.d(TAG, "Optional proxy.onStarting failed: " + ex.getMessage());
            }
        }
        if (this.castContext != null) {
            this.castContext.getSessionManagerImpl().onSessionStarting(this);
        }
        if (this.proxy != null) {
            this.proxy.start(routeInfoExtra);
        }
    }

    public void resume(CastContextImpl castContext, CastDevice castDevice, String routeId, Bundle routeInfoExtra, String existingSessionId) throws RemoteException {
        this.castContext = castContext;
        this.castDevice = castDevice;
        this.routeInfoExtra = routeInfoExtra;
        this.routeId = routeId;
        this.sessionId = existingSessionId;
        this.state = STATE_RESUMING;

        if (this.proxy != null) {
            try {
                this.proxy.onResuming(routeInfoExtra);
            } catch (RemoteException ex) {
                Log.d(TAG, "Optional proxy.onResuming failed: " + ex.getMessage());
            }
        }
        if (this.castContext != null) {
            this.castContext.getSessionManagerImpl().onSessionResuming(this, existingSessionId);
        }
        if (this.proxy != null) {
            this.proxy.resume(routeInfoExtra);
        }
    }

    public void end(boolean stopCasting) throws RemoteException {
        if (this.state == STATE_DISCONNECTED || this.state == STATE_ENDING) {
            return;
        }
        this.state = STATE_ENDING;
        if (this.castContext != null) {
            this.castContext.getSessionManagerImpl().onSessionEnding(this);
        }
        if (this.proxy != null) {
            try {
                this.proxy.end(stopCasting);
            } catch (RemoteException ex) {
                Log.w(TAG, "Error calling proxy.end: " + ex.getMessage());
            }
        }
        if (this.state != STATE_DISCONNECTED) {
            notifySessionEnded(CastStatusCodes.SUCCESS);
        }
    }

    public void onApplicationConnectionSuccess(ApplicationMetadata applicationMetadata, String applicationStatus, String sessionId, boolean wasLaunched) {
        if (this.state == STATE_RESUMING) {
            this.sessionId = sessionId;
            notifySessionResumed(false);
        } else {
            notifySessionStarted(sessionId);
        }
    }

    public void onApplicationConnectionFailure(int statusCode) {
        if (this.state == STATE_RESUMING) {
            notifyFailedToResumeSession(statusCode);
        } else {
            notifyFailedToStartSession(statusCode);
        }
    }

    public void onRouteSelected(Bundle extras) {
    }

    public CastSessionImpl getCastSession() {
        return this.castSession;
    }

    public void setCastSession(CastSessionImpl castSession) {
        this.castSession = castSession;
    }

    public ISessionProxy getSessionProxy() {
        return this.proxy;
    }

    public IObjectWrapper getWrappedSession() throws RemoteException {
        if (this.proxy == null) {
            return ObjectWrapper.wrap(null);
        }
        return this.proxy.getWrappedSession();
    }

    private void selectDefaultRouteQuietly(CastContextImpl context) {
        if (context == null || context.getRouter() == null) {
            return;
        }
        try {
            context.getRouter().selectDefaultRoute();
        } catch (RemoteException ex) {
            Log.e(TAG, "Error calling selectDefaultRoute: " + ex.getMessage());
        }
    }

    private void clearSessionState() {
        this.routeId = null;
        this.castDevice = null;
        this.routeInfoExtra = null;
        this.sessionId = null;
        this.castContext = null;
    }

    @Override
    public String getCategory() {
        return this.category;
    }

    @Override
    public String getSessionId() {
        return this.sessionId;
    }

    @Override
    public String getRouteId() {
        return this.routeId;
    }

    @Override
    public boolean isConnected() {
        return this.state == STATE_CONNECTED;
    }

    @Override
    public boolean isConnecting() {
        return this.state == STATE_STARTING;
    }

    @Override
    public boolean isDisconnecting() {
        return this.state == STATE_ENDING;
    }

    @Override
    public boolean isDisconnected() {
        return this.state == STATE_DISCONNECTED;
    }

    @Override
    public boolean isResuming() {
        return this.state == STATE_RESUMING;
    }

    @Override
    public boolean isSuspended() {
        return this.state == STATE_SUSPENDED;
    }

    @Override
    public void notifySessionStarted(String sessionId) {
        this.sessionId = sessionId;
        this.state = STATE_CONNECTED;
        CastContextImpl context = this.castContext;
        if (context != null) {
            context.getSessionManagerImpl().onSessionStarted(this, sessionId);
            if (context.getRouter() != null && this.routeId != null) {
                try {
                    String currentRouteId = context.getRouter().getSelectedRouteId();
                    if (!this.routeId.equals(currentRouteId)) {
                        context.getRouter().selectRouteById(this.routeId);
                    }
                } catch (RemoteException ex) {
                    Log.e(TAG, "Error calling selectRouteById: " + ex.getMessage());
                }
            }
        }
    }

    @Override
    public void notifyFailedToStartSession(int error) {
        if (this.state == STATE_DISCONNECTED) {
            return;
        }
        this.state = STATE_DISCONNECTED;
        CastContextImpl context = this.castContext;
        clearSessionState();
        if (context != null) {
            context.getSessionManagerImpl().onSessionStartFailed(this, error);
            selectDefaultRouteQuietly(context);
        }
    }

    @Override
    public void notifySessionEnded(int error) {
        if (this.state == STATE_DISCONNECTED) {
            return;
        }
        this.state = STATE_DISCONNECTED;
        CastContextImpl context = this.castContext;
        clearSessionState();
        if (context != null) {
            context.getSessionManagerImpl().onSessionEnded(this, error);
        }
    }

    @Override
    public void notifySessionResumed(boolean wasSuspended) {
        this.state = STATE_CONNECTED;
        CastContextImpl context = this.castContext;
        if (context != null) {
            context.getSessionManagerImpl().onSessionResumed(this, wasSuspended);
        }
    }

    @Override
    public void notifyFailedToResumeSession(int error) {
        if (this.state == STATE_DISCONNECTED) {
            return;
        }
        this.state = STATE_DISCONNECTED;
        CastContextImpl context = this.castContext;
        clearSessionState();
        if (context != null) {
            context.getSessionManagerImpl().onSessionResumeFailed(this, error);
            selectDefaultRouteQuietly(context);
        }
    }

    @Override
    public void notifySessionSuspended(int reason) {
        if (this.state == STATE_DISCONNECTED) {
            return;
        }
        this.state = STATE_SUSPENDED;
        CastContextImpl context = this.castContext;
        if (context != null) {
            context.getSessionManagerImpl().onSessionSuspended(this, reason);
        }
    }

    @Override
    public int getSupportedVersion() {
        return CastDynamiteModuleImpl.MODULE_VERSION;
    }

    @Override
    public int getCategoryHash() {
        return this.category != null ? this.category.hashCode() : 0;
    }

    @Override
    public IObjectWrapper getWrappedObject() {
        return ObjectWrapper.wrap(this);
    }
}
