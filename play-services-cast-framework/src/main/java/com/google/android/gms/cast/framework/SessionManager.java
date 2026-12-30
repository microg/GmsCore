/*
 * SPDX-FileCopyrightText: 2022 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 * Notice: Portions of this file are reproduced from work created and shared by Google and used
 *         according to terms described in the Creative Commons 4.0 Attribution License.
 *         See https://developers.google.com/readme/policies for details.
 */

package com.google.android.gms.cast.framework;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.RemoteException;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

import org.microg.gms.common.Constants;
import org.microg.gms.common.PublicApi;

@PublicApi
public class SessionManager {
    private final Context context;
    private final ISessionManager delegate;

    SessionManager(Context context, ISessionManager delegate) {
        this.context = context;
        this.delegate = delegate;
    }

    public void startSession(@NonNull Intent intent) {
        if (intent == null || intent.getExtras() == null) return;
        try {
            delegate.startSession(intent.getExtras());
        } catch (RemoteException ignored) {
        }
    }

    public void endCurrentSession(boolean stopCasting) {
        try {
            delegate.endCurrentSession(true, stopCasting);
        } catch (RemoteException ignored) {
        }
    }

    @Nullable
    public CastSession getCurrentCastSession() {
        Session currentSession = getCurrentSession();
        if (currentSession instanceof CastSession) {
            return (CastSession) currentSession;
        }
        return null;
    }

    @Nullable
    public Session getCurrentSession() {
        try {
            Object unwrapped = ObjectWrapper.unwrap(delegate.getWrappedCurrentSession());
            if (unwrapped instanceof Session) {
                return (Session) unwrapped;
            }
        } catch (RemoteException ignored) {
        }
        return null;
    }

    public int getCastState() {
        try {
            return delegate.getCastState();
        } catch (RemoteException e) {
            return CastState.NO_DEVICES_AVAILABLE;
        }
    }

    public void addSessionManagerListener(@NonNull SessionManagerListener<Session> listener) throws NullPointerException {
        addSessionManagerListener(listener, Session.class);
    }

    public <T extends Session> void addSessionManagerListener(
            @NonNull SessionManagerListener<T> listener,
            @NonNull Class<T> sessionClass) throws NullPointerException {
        if (listener == null || sessionClass == null) {
            throw new NullPointerException("Listener and Session class must not be null");
        }
        try {
            delegate.addSessionManagerListener(new SessionManagerListenerStub<>(listener, sessionClass));
        } catch (RemoteException ignored) {
        }
    }

    public void removeSessionManagerListener(@NonNull SessionManagerListener<Session> listener) {
        removeSessionManagerListener(listener, Session.class);
    }

    public <T extends Session> void removeSessionManagerListener(
            @NonNull SessionManagerListener<T> listener,
            @NonNull Class<T> sessionClass) {
        if (listener == null || sessionClass == null) return;
        try {
            delegate.removeSessionManagerListener(new SessionManagerListenerStub<>(listener, sessionClass));
        } catch (RemoteException ignored) {
        }
    }

    public void addCastStateListener(@NonNull CastStateListener listener) throws NullPointerException {
        if (listener == null) throw new NullPointerException("CastStateListener must not be null");
        try {
            delegate.addCastStateListener(new CastStateListenerStub(listener));
        } catch (RemoteException ignored) {
        }
    }

    public void removeCastStateListener(@NonNull CastStateListener listener) {
        if (listener == null) return;
        try {
            delegate.removeCastStateListener(new CastStateListenerStub(listener));
        } catch (RemoteException ignored) {
        }
    }

    public IObjectWrapper getWrappedThis() {
        try {
            return delegate.getWrappedThis();
        } catch (RemoteException e) {
            return null;
        }
    }

    private static final class CastStateListenerStub extends ICastStateListener.Stub {
        private final CastStateListener listener;

        CastStateListenerStub(CastStateListener listener) {
            this.listener = listener;
        }

        @Override
        public IObjectWrapper getWrappedThis() {
            return ObjectWrapper.wrap(listener);
        }

        @Override
        public void onCastStateChanged(int newState) {
            listener.onCastStateChanged(newState);
        }

        @Override
        public int getSupportedVersion() {
            return Constants.GMS_VERSION_CODE;
        }
    }

    private static final class SessionManagerListenerStub<T extends Session> extends ISessionManagerListener.Stub {
        private final SessionManagerListener<T> listener;
        private final Class<T> sessionClass;

        SessionManagerListenerStub(SessionManagerListener<T> listener, Class<T> sessionClass) {
            this.listener = listener;
            this.sessionClass = sessionClass;
        }

        private T unwrapSession(IObjectWrapper wrapper) {
            Object raw = ObjectWrapper.unwrap(wrapper);
            if (raw != null && sessionClass.isInstance(raw)) {
                return sessionClass.cast(raw);
            }
            return null;
        }

        @Override
        public IObjectWrapper getWrappedThis() {
            return ObjectWrapper.wrap(listener);
        }

        @Override
        public void onSessionStarting(IObjectWrapper session) {
            T typed = unwrapSession(session);
            if (typed != null) listener.onSessionStarting(typed);
        }

        @Override
        public void onSessionStarted(IObjectWrapper session, String sessionId) {
            T typed = unwrapSession(session);
            if (typed != null) listener.onSessionStarted(typed, sessionId != null ? sessionId : "");
        }

        @Override
        public void onSessionStartFailed(IObjectWrapper session, int error) {
            T typed = unwrapSession(session);
            if (typed != null) listener.onSessionStartFailed(typed, error);
        }

        @Override
        public void onSessionEnding(IObjectWrapper session) {
            T typed = unwrapSession(session);
            if (typed != null) listener.onSessionEnding(typed);
        }

        @Override
        public void onSessionEnded(IObjectWrapper session, int error) {
            T typed = unwrapSession(session);
            if (typed != null) listener.onSessionEnded(typed, error);
        }

        @Override
        public void onSessionResuming(IObjectWrapper session, String sessionId) {
            T typed = unwrapSession(session);
            if (typed != null) listener.onSessionResuming(typed, sessionId != null ? sessionId : "");
        }

        @Override
        public void onSessionResumed(IObjectWrapper session, boolean wasSuspended) {
            T typed = unwrapSession(session);
            if (typed != null) listener.onSessionResumed(typed, wasSuspended);
        }

        @Override
        public void onSessionResumeFailed(IObjectWrapper session, int error) {
            T typed = unwrapSession(session);
            if (typed != null) listener.onSessionResumeFailed(typed, error);
        }

        @Override
        public void onSessionSuspended(IObjectWrapper session, int reason) {
            T typed = unwrapSession(session);
            if (typed != null) listener.onSessionSuspended(typed, reason);
        }

        @Override
        public int getSupportedVersion() {
            return Constants.GMS_VERSION_CODE;
        }
    }
}
