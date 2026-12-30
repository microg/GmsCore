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

import com.google.android.gms.cast.CastDevice;
import com.google.android.gms.cast.framework.CastState;
import com.google.android.gms.cast.framework.ICastStateListener;
import com.google.android.gms.cast.framework.ISessionManager;
import com.google.android.gms.cast.framework.ISessionManagerListener;
import com.google.android.gms.cast.framework.ISessionProvider;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

public class SessionManagerImpl extends ISessionManager.Stub {
    private static final String TAG = "GmsCastSessionMgr";

    private final CastContextImpl castContext;
    private final List<ISessionManagerListener> sessionManagerListeners = new CopyOnWriteArrayList<>();
    private final List<ICastStateListener> castStateListeners = new CopyOnWriteArrayList<>();

    private volatile SessionImpl currentSession;
    private volatile boolean devicesAvailable;
    private volatile int castState = CastState.NO_DEVICES_AVAILABLE;

    public SessionManagerImpl(CastContextImpl castContext) {
        this.castContext = castContext;
    }

    public SessionImpl getCurrentSessionInternal() {
        return currentSession;
    }

    public void onDeviceAvailabilityUpdated(boolean available) {
        this.devicesAvailable = available;
        if (currentSession == null || currentSession.isDisconnected()) {
            setCastState(available ? CastState.NOT_CONNECTED : CastState.NO_DEVICES_AVAILABLE);
        }
    }

    @Override
    public IObjectWrapper getWrappedCurrentSession() throws RemoteException {
        SessionImpl active = this.currentSession;
        if (active == null) {
            return ObjectWrapper.wrap(null);
        }
        return active.getWrappedSession();
    }

    @Override
    public void endCurrentSession(boolean unselectRoute, boolean stopCasting) throws RemoteException {
        SessionImpl active = this.currentSession;
        if (active != null) {
            active.end(unselectRoute, stopCasting);
        } else if (unselectRoute && castContext.getRouter() != null) {
            castContext.getRouter().selectDefaultRoute();
        }
    }

    @Override
    public void addSessionManagerListener(ISessionManagerListener listener) {
        if (listener == null) return;
        removeSessionManagerListener(listener);
        sessionManagerListeners.add(listener);
    }

    @Override
    public void removeSessionManagerListener(ISessionManagerListener listener) {
        if (listener == null) return;
        Object targetKey = unwrapSessionListenerKey(listener);
        for (ISessionManagerListener existing : sessionManagerListeners) {
            Object existingKey = unwrapSessionListenerKey(existing);
            if ((targetKey != null && Objects.equals(targetKey, existingKey))
                    || Objects.equals(existing.asBinder(), listener.asBinder())) {
                sessionManagerListeners.remove(existing);
            }
        }
    }

    @Override
    public void addCastStateListener(ICastStateListener listener) {
        if (listener == null) return;
        removeCastStateListener(listener);
        castStateListeners.add(listener);
    }

    @Override
    public void removeCastStateListener(ICastStateListener listener) {
        if (listener == null) return;
        Object targetKey = unwrapCastStateKey(listener);
        for (ICastStateListener existing : castStateListeners) {
            Object existingKey = unwrapCastStateKey(existing);
            if ((targetKey != null && Objects.equals(targetKey, existingKey))
                    || Objects.equals(existing.asBinder(), listener.asBinder())) {
                castStateListeners.remove(existing);
            }
        }
    }

    @Override
    public IObjectWrapper getWrappedThis() {
        return ObjectWrapper.wrap(this);
    }

    @Override
    public int getCastState() {
        return castState;
    }

    @Override
    public void startSession(Bundle params) {
        if (params == null) return;
        String routeId = params.getString("CAST_INTENT_TO_CAST_ROUTE_ID_KEY");
        String sessionId = params.getString("CAST_INTENT_TO_CAST_SESSION_ID_KEY");
        try {
            if (routeId != null && castContext.getRouter() != null) {
                Bundle extras = castContext.getRouter().getRouteInfoExtrasById(routeId);
                CastDevice device = CastDevice.getFromBundle(extras != null ? extras : params);
                ISessionProvider provider = castContext.getDefaultSessionProvider();
                if (device != null && provider != null) {
                    IObjectWrapper wrapper = provider.getSession(sessionId);
                    Object unwrapped = wrapper != null ? ObjectWrapper.unwrap(wrapper) : null;
                    if (unwrapped instanceof SessionImpl) {
                        SessionImpl session = (SessionImpl) unwrapped;
                        if (sessionId != null && !sessionId.isEmpty()) {
                            session.resume(castContext, device, routeId, extras != null ? extras : params);
                        } else {
                            session.start(castContext, device, routeId, extras != null ? extras : params);
                        }
                        return;
                    }
                }
                castContext.getRouter().selectRouteById(routeId);
            }
        } catch (RemoteException e) {
            Log.w(TAG, "Failed starting session from intent bundle", e);
        }
    }

    private synchronized void setCastState(int nextState) {
        if (this.castState == nextState) {
            return;
        }
        this.castState = nextState;
        for (ICastStateListener listener : castStateListeners) {
            try {
                listener.onCastStateChanged(nextState);
            } catch (RemoteException e) {
                Log.d(TAG, "RemoteException calling onCastStateChanged", e);
            }
        }
    }

    public void onSessionStarting(SessionImpl session) {
        this.currentSession = session;
        setCastState(CastState.CONNECTING);
        IObjectWrapper clientWrapper = safeWrappedClientSession(session);
        for (ISessionManagerListener listener : sessionManagerListeners) {
            try {
                listener.onSessionStarting(clientWrapper);
            } catch (RemoteException e) {
                Log.d(TAG, "RemoteException calling onSessionStarting", e);
            }
        }
    }

    public void onSessionStartFailed(SessionImpl session, int error) {
        if (this.currentSession == session) {
            this.currentSession = null;
        }
        setCastState(devicesAvailable ? CastState.NOT_CONNECTED : CastState.NO_DEVICES_AVAILABLE);
        IObjectWrapper clientWrapper = safeWrappedClientSession(session);
        for (ISessionManagerListener listener : sessionManagerListeners) {
            try {
                listener.onSessionStartFailed(clientWrapper, error);
            } catch (RemoteException e) {
                Log.d(TAG, "RemoteException calling onSessionStartFailed", e);
            }
        }
    }

    public void onSessionStarted(SessionImpl session, String sessionId) {
        this.currentSession = session;
        this.devicesAvailable = true;
        setCastState(CastState.CONNECTED);
        IObjectWrapper clientWrapper = safeWrappedClientSession(session);
        for (ISessionManagerListener listener : sessionManagerListeners) {
            try {
                listener.onSessionStarted(clientWrapper, sessionId);
            } catch (RemoteException e) {
                Log.d(TAG, "RemoteException calling onSessionStarted", e);
            }
        }
    }

    public void onSessionResuming(SessionImpl session, String sessionId) {
        this.currentSession = session;
        setCastState(CastState.CONNECTING);
        IObjectWrapper clientWrapper = safeWrappedClientSession(session);
        for (ISessionManagerListener listener : sessionManagerListeners) {
            try {
                listener.onSessionResuming(clientWrapper, sessionId);
            } catch (RemoteException e) {
                Log.d(TAG, "RemoteException calling onSessionResuming", e);
            }
        }
    }

    public void onSessionResumed(SessionImpl session, boolean wasSuspended) {
        this.currentSession = session;
        this.devicesAvailable = true;
        setCastState(CastState.CONNECTED);
        IObjectWrapper clientWrapper = safeWrappedClientSession(session);
        for (ISessionManagerListener listener : sessionManagerListeners) {
            try {
                listener.onSessionResumed(clientWrapper, wasSuspended);
            } catch (RemoteException e) {
                Log.d(TAG, "RemoteException calling onSessionResumed", e);
            }
        }
    }

    public void onSessionResumeFailed(SessionImpl session, int error) {
        if (this.currentSession == session) {
            this.currentSession = null;
        }
        setCastState(devicesAvailable ? CastState.NOT_CONNECTED : CastState.NO_DEVICES_AVAILABLE);
        IObjectWrapper clientWrapper = safeWrappedClientSession(session);
        for (ISessionManagerListener listener : sessionManagerListeners) {
            try {
                listener.onSessionResumeFailed(clientWrapper, error);
            } catch (RemoteException e) {
                Log.d(TAG, "RemoteException calling onSessionResumeFailed", e);
            }
        }
    }

    public void onSessionEnding(SessionImpl session) {
        IObjectWrapper clientWrapper = safeWrappedClientSession(session);
        for (ISessionManagerListener listener : sessionManagerListeners) {
            try {
                listener.onSessionEnding(clientWrapper);
            } catch (RemoteException e) {
                Log.d(TAG, "RemoteException calling onSessionEnding", e);
            }
        }
    }

    public void onSessionEnded(SessionImpl session, int error) {
        if (this.currentSession == session) {
            this.currentSession = null;
        }
        setCastState(devicesAvailable ? CastState.NOT_CONNECTED : CastState.NO_DEVICES_AVAILABLE);
        IObjectWrapper clientWrapper = safeWrappedClientSession(session);
        for (ISessionManagerListener listener : sessionManagerListeners) {
            try {
                listener.onSessionEnded(clientWrapper, error);
            } catch (RemoteException e) {
                Log.d(TAG, "RemoteException calling onSessionEnded", e);
            }
        }
    }

    public void onSessionSuspended(SessionImpl session, int reason) {
        setCastState(CastState.CONNECTING);
        IObjectWrapper clientWrapper = safeWrappedClientSession(session);
        for (ISessionManagerListener listener : sessionManagerListeners) {
            try {
                listener.onSessionSuspended(clientWrapper, reason);
            } catch (RemoteException e) {
                Log.d(TAG, "RemoteException calling onSessionSuspended", e);
            }
        }
    }

    private static IObjectWrapper safeWrappedClientSession(SessionImpl session) {
        if (session == null) return ObjectWrapper.wrap(null);
        try {
            return session.getWrappedSession();
        } catch (RemoteException e) {
            return ObjectWrapper.wrap(null);
        }
    }

    private static Object unwrapSessionListenerKey(ISessionManagerListener listener) {
        try {
            IObjectWrapper wrapped = listener.getWrappedThis();
            return wrapped != null ? ObjectWrapper.unwrap(wrapped) : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static Object unwrapCastStateKey(ICastStateListener listener) {
        try {
            IObjectWrapper wrapped = listener.getWrappedThis();
            return wrapped != null ? ObjectWrapper.unwrap(wrapped) : null;
        } catch (Exception e) {
            return null;
        }
    }
}
