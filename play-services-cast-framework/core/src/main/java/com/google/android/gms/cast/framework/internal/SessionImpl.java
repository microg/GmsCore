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
import com.google.android.gms.cast.framework.ISession;
import com.google.android.gms.cast.framework.ISessionProxy;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

import org.microg.gms.common.Constants;

public class SessionImpl extends ISession.Stub {
    private static final String TAG = "GmsCastSessionImpl";

    private final String category;
    private volatile String sessionId;
    private final ISessionProxy proxy;

    private CastSessionImpl castSession;
    private CastContextImpl castContext;
    private CastDevice castDevice;
    private Bundle routeInfoExtra;
    private volatile String routeId;

    private volatile boolean connecting;
    private volatile boolean connected;
    private volatile boolean disconnecting;
    private volatile boolean resuming;
    private volatile boolean suspended;

    public SessionImpl(String category, String sessionId, ISessionProxy proxy) {
        this.category = category;
        this.sessionId = sessionId;
        this.proxy = proxy;
    }

    public void start(CastContextImpl castContext, CastDevice castDevice, String routeId, Bundle routeInfoExtra) throws RemoteException {
        this.castContext = castContext;
        this.castDevice = castDevice;
        this.routeId = routeId;
        this.routeInfoExtra = routeInfoExtra != null ? new Bundle(routeInfoExtra) : new Bundle();

        this.connecting = true;
        this.connected = false;
        this.disconnecting = false;
        this.resuming = false;
        this.suspended = false;

        if (proxy != null) {
            try {
                if (proxy.getSupportedVersion() >= 210000000) {
                    proxy.onStarting(this.routeInfoExtra);
                }
            } catch (Exception ignored) {
            }
        }
        SessionManagerImpl sm = getSessionManager();
        if (sm != null) {
            sm.onSessionStarting(this);
        }
        if (proxy != null) {
            proxy.start(this.routeInfoExtra);
        }
    }

    public void resume(CastContextImpl castContext, CastDevice castDevice, String routeId, Bundle routeInfoExtra) throws RemoteException {
        this.castContext = castContext;
        this.castDevice = castDevice;
        this.routeId = routeId;
        this.routeInfoExtra = routeInfoExtra != null ? new Bundle(routeInfoExtra) : new Bundle();

        this.resuming = true;
        this.connecting = false;
        this.connected = false;
        this.disconnecting = false;

        if (proxy != null) {
            try {
                if (proxy.getSupportedVersion() >= 210000000) {
                    proxy.onResuming(this.routeInfoExtra);
                }
            } catch (Exception ignored) {
            }
        }
        SessionManagerImpl sm = getSessionManager();
        if (sm != null) {
            sm.onSessionResuming(this, sessionId != null ? sessionId : "");
        }
        if (proxy != null) {
            proxy.resume(this.routeInfoExtra);
        }
    }

    public void end(boolean unselectRoute, boolean stopCasting) {
        if (!connecting && !connected && !resuming && !suspended) {
            return;
        }
        this.disconnecting = true;
        SessionManagerImpl sm = getSessionManager();
        if (sm != null) {
            sm.onSessionEnding(this);
        }
        if (proxy != null) {
            try {
                proxy.end(stopCasting);
            } catch (RemoteException e) {
                Log.w(TAG, "RemoteException calling proxy.end", e);
                notifySessionEnded(0);
            }
        } else {
            notifySessionEnded(0);
        }

        if (unselectRoute && castContext != null && castContext.getRouter() != null) {
            try {
                castContext.getRouter().selectDefaultRoute();
            } catch (RemoteException ignored) {
            }
        }
    }

    public void onRouteChanged(Bundle extras) {
        if (extras == null) return;
        this.routeInfoExtra = new Bundle(extras);
        if (proxy != null) {
            try {
                if (proxy.getSupportedVersion() >= 220000000) {
                    proxy.onRouteChanged(this.routeInfoExtra);
                }
            } catch (Exception ignored) {
            }
        }
    }

    public void onApplicationConnectionSuccess(
            ApplicationMetadata applicationMetadata,
            String applicationStatus,
            String resolvedSessionId,
            boolean wasLaunched) {
        if (resuming) {
            if (resolvedSessionId != null && !resolvedSessionId.isEmpty()) {
                this.sessionId = resolvedSessionId;
            }
            notifySessionResumed(suspended);
        } else {
            notifySessionStarted(resolvedSessionId != null ? resolvedSessionId : (this.sessionId != null ? this.sessionId : ""));
        }
        if (castContext != null && castContext.getRouter() != null && routeId != null) {
            try {
                castContext.getRouter().selectRouteById(routeId);
            } catch (RemoteException ignored) {
            }
        }
    }

    public void onApplicationConnectionFailure(int statusCode) {
        if (resuming) {
            notifyFailedToResumeSession(statusCode);
        } else {
            notifyFailedToStartSession(statusCode);
        }
    }

    public CastSessionImpl getCastSession() {
        return castSession;
    }

    public void setCastSession(CastSessionImpl castSession) {
        this.castSession = castSession;
    }

    public ISessionProxy getSessionProxy() {
        return proxy;
    }

    public IObjectWrapper getWrappedSession() throws RemoteException {
        if (proxy == null) {
            return ObjectWrapper.wrap(null);
        }
        return proxy.getWrappedSession();
    }

    private SessionManagerImpl getSessionManager() {
        return castContext != null ? (SessionManagerImpl) castContext.getSessionManagerImpl() : null;
    }

    @Override
    public IObjectWrapper getWrappedObject() {
        return ObjectWrapper.wrap(this);
    }

    @Override
    public String getCategory() {
        return category;
    }

    @Override
    public String getSessionId() {
        return sessionId;
    }

    @Override
    public String getRouteId() {
        return routeId;
    }

    @Override
    public boolean isConnected() {
        return connected;
    }

    @Override
    public boolean isConnecting() {
        return connecting;
    }

    @Override
    public boolean isDisconnecting() {
        return disconnecting;
    }

    @Override
    public boolean isDisconnected() {
        return !connected && !connecting && !resuming && !disconnecting && !suspended;
    }

    @Override
    public boolean isResuming() {
        return resuming;
    }

    @Override
    public boolean isSuspended() {
        return suspended;
    }

    @Override
    public void notifySessionStarted(String startedSessionId) {
        this.sessionId = startedSessionId;
        this.connecting = false;
        this.resuming = false;
        this.disconnecting = false;
        this.suspended = false;
        this.connected = true;
        SessionManagerImpl sm = getSessionManager();
        if (sm != null) {
            sm.onSessionStarted(this, startedSessionId != null ? startedSessionId : "");
        }
    }

    @Override
    public void notifyFailedToStartSession(int error) {
        this.connecting = false;
        this.connected = false;
        this.disconnecting = false;
        SessionManagerImpl sm = getSessionManager();
        if (sm != null) {
            sm.onSessionStartFailed(this, error);
        }
        unselectRouteQuietly();
    }

    @Override
    public void notifySessionEnded(int error) {
        boolean wasActive = connected || connecting || disconnecting || suspended || resuming;
        this.connecting = false;
        this.connected = false;
        this.disconnecting = false;
        this.resuming = false;
        this.suspended = false;
        if (wasActive) {
            SessionManagerImpl sm = getSessionManager();
            if (sm != null) {
                sm.onSessionEnded(this, error);
            }
        }
    }

    @Override
    public void notifySessionResumed(boolean wasSuspended) {
        this.resuming = false;
        this.connecting = false;
        this.disconnecting = false;
        this.suspended = false;
        this.connected = true;
        SessionManagerImpl sm = getSessionManager();
        if (sm != null) {
            sm.onSessionResumed(this, wasSuspended);
        }
    }

    @Override
    public void notifyFailedToResumeSession(int error) {
        this.resuming = false;
        this.connected = false;
        this.suspended = false;
        SessionManagerImpl sm = getSessionManager();
        if (sm != null) {
            sm.onSessionResumeFailed(this, error);
        }
        unselectRouteQuietly();
    }

    @Override
    public void notifySessionSuspended(int reason) {
        this.connected = false;
        this.connecting = false;
        this.suspended = true;
        SessionManagerImpl sm = getSessionManager();
        if (sm != null) {
            sm.onSessionSuspended(this, reason);
        }
    }

    @Override
    public int getSupportedVersion() {
        return Constants.GMS_VERSION_CODE;
    }

    @Override
    public int getCategoryHash() {
        return category != null ? category.hashCode() : 0;
    }

    private void unselectRouteQuietly() {
        if (castContext != null && castContext.getRouter() != null) {
            try {
                castContext.getRouter().selectDefaultRoute();
            } catch (RemoteException ignored) {
            }
        }
    }
}
