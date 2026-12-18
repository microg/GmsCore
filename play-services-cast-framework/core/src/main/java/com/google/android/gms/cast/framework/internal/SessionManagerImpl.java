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

import androidx.mediarouter.media.MediaRouter;

import com.google.android.gms.cast.CastDevice;
import com.google.android.gms.cast.framework.CastOptions;
import com.google.android.gms.cast.framework.CastState;
import com.google.android.gms.cast.framework.ICastStateListener;
import com.google.android.gms.cast.framework.ISessionManager;
import com.google.android.gms.cast.framework.ISessionManagerListener;
import com.google.android.gms.cast.framework.ISessionProvider;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;

public class SessionManagerImpl extends ISessionManager.Stub {
    private static final String TAG = SessionManagerImpl.class.getSimpleName();
    private static final String KEY_ROUTE_ID = "CAST_INTENT_TO_CAST_ROUTE_ID_KEY";
    private static final String KEY_SESSION_ID = "CAST_INTENT_TO_CAST_SESSION_ID_KEY";

    private final CastContextImpl castContext;

    private final Set<ISessionManagerListener> sessionManagerListeners = new LinkedHashSet<ISessionManagerListener>();
    private final Set<ICastStateListener> castStateListeners = new LinkedHashSet<ICastStateListener>();

    private SessionImpl currentSession;
    private boolean devicesAvailable = false;
    private int castState = CastState.NO_DEVICES_AVAILABLE;

    public SessionManagerImpl(CastContextImpl castContext) {
        this.castContext = castContext;
    }

    @Override
    public IObjectWrapper getWrappedCurrentSession() throws RemoteException {
        if (this.currentSession == null) {
            return ObjectWrapper.wrap(null);
        }
        return this.currentSession.getWrappedSession();
    }

    @Override
    public void endCurrentSession(boolean b, boolean stopCasting) throws RemoteException {
        SessionImpl active = this.currentSession;
        if (active == null) {
            return;
        }
        active.end(stopCasting);
        if (this.castContext.getRouter() != null) {
            try {
                this.castContext.getRouter().selectDefaultRoute();
            } catch (RemoteException ex) {
                Log.w(TAG, "Failed to select default route when ending session: " + ex.getMessage());
            }
        }
    }

    @Override
    public void addSessionManagerListener(ISessionManagerListener listener) {
        if (listener != null) {
            this.sessionManagerListeners.add(listener);
        }
    }

    @Override
    public void removeSessionManagerListener(ISessionManagerListener listener) {
        if (listener != null) {
            this.sessionManagerListeners.remove(listener);
        }
    }

    @Override
    public void addCastStateListener(ICastStateListener listener) {
        if (listener != null) {
            this.castStateListeners.add(listener);
        }
    }

    @Override
    public void removeCastStateListener(ICastStateListener listener) {
        if (listener != null) {
            this.castStateListeners.remove(listener);
        }
    }

    @Override
    public IObjectWrapper getWrappedThis() throws RemoteException {
        return ObjectWrapper.wrap(this);
    }

    @Override
    public int getCastState() {
        return this.castState;
    }

    @Override
    public void startSession(Bundle params) {
        if (params == null) {
            return;
        }
        String routeId = params.getString(KEY_ROUTE_ID);
        String sessionId = params.getString(KEY_SESSION_ID);
        Bundle routeExtras = null;
        if (routeId != null && this.castContext.getRouter() != null) {
            try {
                routeExtras = this.castContext.getRouter().getRouteInfoExtrasById(routeId);
            } catch (RemoteException ex) {
                Log.w(TAG, "Failed to query route info for startSession: " + ex.getMessage());
            }
        }
        if (routeExtras == null) {
            routeExtras = params;
        }
        CastDevice device = CastDevice.getFromBundle(routeExtras);
        try {
            startSessionForRoute(routeId, device, routeExtras, sessionId);
        } catch (RemoteException ex) {
            Log.w(TAG, "Error starting session from intent params: " + ex.getMessage());
        }
    }

    void startSessionForRoute(String routeId, CastDevice castDevice, Bundle routeExtras) throws RemoteException {
        startSessionForRoute(routeId, castDevice, routeExtras, null);
    }

    void startSessionForRoute(String routeId, CastDevice castDevice, Bundle routeExtras, String existingSessionId) throws RemoteException {
        if (this.currentSession != null) {
            if (routeId != null && routeId.equals(this.currentSession.getRouteId())
                    && (this.currentSession.isConnecting() || this.currentSession.isConnected() || this.currentSession.isResuming())) {
                return;
            }
            this.currentSession.end(false);
        }

        ISessionProvider provider = this.castContext.findSessionProviderForRoute(routeId, routeExtras);
        if (provider == null) {
            Log.w(TAG, "No ISessionProvider available for route " + routeId);
            return;
        }

        IObjectWrapper wrappedSession = provider.getSession(existingSessionId);
        Object unwrapped = ObjectWrapper.unwrap(wrappedSession);
        if (!(unwrapped instanceof SessionImpl)) {
            Log.w(TAG, "ISessionProvider did not return a SessionImpl instance for route " + routeId);
            return;
        }

        SessionImpl session = (SessionImpl) unwrapped;
        this.currentSession = session;
        if (existingSessionId != null && !existingSessionId.isEmpty()) {
            session.resume(this.castContext, castDevice, routeId, routeExtras, existingSessionId);
        } else {
            session.start(this.castContext, castDevice, routeId, routeExtras);
        }
    }

    void onRouteUnselected(String routeId, int reason) {
        SessionImpl active = this.currentSession;
        if (active == null) {
            return;
        }
        if (routeId != null && active.getRouteId() != null && !routeId.equals(active.getRouteId())) {
            return;
        }
        CastOptions options = this.castContext.getOptions();
        boolean stopCasting = (reason == MediaRouter.UNSELECT_REASON_STOPPED)
                || (options != null && options.getStopReceiverApplicationWhenEndingSession());
        try {
            active.end(stopCasting);
        } catch (RemoteException ex) {
            Log.w(TAG, "Error ending session on route unselect: " + ex.getMessage());
        }
    }

    public void onRouteSelected(String routeId, Bundle extras) {
        try {
            startSessionForRoute(routeId, CastDevice.getFromBundle(extras), extras);
        } catch (RemoteException ex) {
            Log.w(TAG, "Error starting session on route select: " + ex.getMessage());
        }
    }

    void onRouteAvailabilityChanged(boolean available) {
        this.devicesAvailable = available;
        if (this.currentSession == null) {
            setCastState(available ? CastState.NOT_CONNECTED : CastState.NO_DEVICES_AVAILABLE);
        }
    }

    private int idleCastState() {
        return this.devicesAvailable ? CastState.NOT_CONNECTED : CastState.NO_DEVICES_AVAILABLE;
    }

    private void setCastState(int newState) {
        if (this.castState == newState) {
            return;
        }
        this.castState = newState;
        onCastStateChanged();
    }

    public void onCastStateChanged() {
        for (ICastStateListener listener : new ArrayList<ICastStateListener>(this.castStateListeners)) {
            try {
                listener.onCastStateChanged(this.castState);
            } catch (RemoteException e) {
                Log.d(TAG, "Remote exception calling onCastStateChanged: " + e.getMessage());
            }
        }
    }

    public void onSessionStarting(SessionImpl session) {
        this.currentSession = session;
        setCastState(CastState.CONNECTING);
        for (ISessionManagerListener listener : new ArrayList<ISessionManagerListener>(this.sessionManagerListeners)) {
            try {
                listener.onSessionStarting(session.getWrappedSession());
            } catch (RemoteException e) {
                Log.d(TAG, "Remote exception calling onSessionStarting: " + e.getMessage());
            }
        }
    }

    public void onSessionStartFailed(SessionImpl session, int error) {
        if (this.currentSession == session) {
            this.currentSession = null;
        }
        setCastState(idleCastState());
        for (ISessionManagerListener listener : new ArrayList<ISessionManagerListener>(this.sessionManagerListeners)) {
            try {
                listener.onSessionStartFailed(session.getWrappedSession(), error);
            } catch (RemoteException e) {
                Log.d(TAG, "Remote exception calling onSessionStartFailed: " + e.getMessage());
            }
        }
    }

    public void onSessionStarted(SessionImpl session, String sessionId) {
        this.currentSession = session;
        setCastState(CastState.CONNECTED);
        for (ISessionManagerListener listener : new ArrayList<ISessionManagerListener>(this.sessionManagerListeners)) {
            try {
                listener.onSessionStarted(session.getWrappedSession(), sessionId);
            } catch (RemoteException e) {
                Log.d(TAG, "Remote exception calling onSessionStarted: " + e.getMessage());
            }
        }
    }

    public void onSessionResumed(SessionImpl session, boolean wasSuspended) {
        this.currentSession = session;
        setCastState(CastState.CONNECTED);
        for (ISessionManagerListener listener : new ArrayList<ISessionManagerListener>(this.sessionManagerListeners)) {
            try {
                listener.onSessionResumed(session.getWrappedSession(), wasSuspended);
            } catch (RemoteException e) {
                Log.d(TAG, "Remote exception calling onSessionResumed: " + e.getMessage());
            }
        }
    }

    public void onSessionEnding(SessionImpl session) {
        for (ISessionManagerListener listener : new ArrayList<ISessionManagerListener>(this.sessionManagerListeners)) {
            try {
                listener.onSessionEnding(session.getWrappedSession());
            } catch (RemoteException e) {
                Log.d(TAG, "Remote exception calling onSessionEnding: " + e.getMessage());
            }
        }
    }

    public void onSessionEnded(SessionImpl session, int error) {
        if (this.currentSession == session) {
            this.currentSession = null;
        }
        setCastState(idleCastState());
        for (ISessionManagerListener listener : new ArrayList<ISessionManagerListener>(this.sessionManagerListeners)) {
            try {
                listener.onSessionEnded(session.getWrappedSession(), error);
            } catch (RemoteException e) {
                Log.d(TAG, "Remote exception calling onSessionEnded: " + e.getMessage());
            }
        }
    }

    public void onSessionResuming(SessionImpl session, String sessionId) {
        this.currentSession = session;
        setCastState(CastState.CONNECTING);
        for (ISessionManagerListener listener : new ArrayList<ISessionManagerListener>(this.sessionManagerListeners)) {
            try {
                listener.onSessionResuming(session.getWrappedSession(), sessionId);
            } catch (RemoteException e) {
                Log.d(TAG, "Remote exception calling onSessionResuming: " + e.getMessage());
            }
        }
    }

    public void onSessionResumeFailed(SessionImpl session, int error) {
        if (this.currentSession == session) {
            this.currentSession = null;
        }
        setCastState(idleCastState());
        for (ISessionManagerListener listener : new ArrayList<ISessionManagerListener>(this.sessionManagerListeners)) {
            try {
                listener.onSessionResumeFailed(session.getWrappedSession(), error);
            } catch (RemoteException e) {
                Log.d(TAG, "Remote exception calling onSessionResumeFailed: " + e.getMessage());
            }
        }
    }

    public void onSessionSuspended(SessionImpl session, int reason) {
        setCastState(idleCastState());
        for (ISessionManagerListener listener : new ArrayList<ISessionManagerListener>(this.sessionManagerListeners)) {
            try {
                listener.onSessionSuspended(session.getWrappedSession(), reason);
            } catch (RemoteException e) {
                Log.d(TAG, "Remote exception calling onSessionSuspended: " + e.getMessage());
            }
        }
    }
}
