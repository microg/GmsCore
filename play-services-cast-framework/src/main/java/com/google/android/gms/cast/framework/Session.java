/*
 * SPDX-FileCopyrightText: 2022 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework;

import android.content.Context;
import android.os.Bundle;
import android.os.RemoteException;

import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

import org.microg.gms.cast.CastDynamiteModule;
import org.microg.gms.common.Constants;
import org.microg.gms.common.PublicApi;

@PublicApi
public abstract class Session {
    private final ISession delegate;
    private final ISessionProxy proxy = new ISessionProxy.Stub() {
        @Override
        public IObjectWrapper getWrappedSession() {
            return ObjectWrapper.wrap(Session.this);
        }

        @Override
        public void start(Bundle extras) {
            Session.this.start(extras != null ? extras : new Bundle());
        }

        @Override
        public void resume(Bundle extras) {
            Session.this.resume(extras != null ? extras : new Bundle());
        }

        @Override
        public void end(boolean stopCasting) {
            Session.this.end(stopCasting);
        }

        @Override
        public long getSessionRemainingTimeMs() {
            return Session.this.getSessionRemainingTimeMs();
        }

        @Override
        public int getSupportedVersion() {
            return Constants.GMS_VERSION_CODE;
        }

        @Override
        public void onStarting(Bundle routeInfoExtra) {
            Session.this.onStarting(routeInfoExtra != null ? routeInfoExtra : new Bundle());
        }

        @Override
        public void onResuming(Bundle routeInfoExtra) {
            Session.this.onResuming(routeInfoExtra != null ? routeInfoExtra : new Bundle());
        }

        @Override
        public void onRouteChanged(Bundle routeInfoExtra) {
            Session.this.onRouteChanged(routeInfoExtra != null ? routeInfoExtra : new Bundle());
        }
    };

    protected Session(Context context, String category, String sessionId) {
        this.delegate = CastDynamiteModule.newSession(context, category, sessionId, proxy);
    }

    protected abstract void start(Bundle routeInfoExtra);

    protected abstract void resume(Bundle routeInfoExtra);

    protected abstract void end(boolean stopCasting);

    protected void onStarting(Bundle routeInfoExtra) {
    }

    protected void onResuming(Bundle routeInfoExtra) {
    }

    protected void onRouteChanged(Bundle routeInfoExtra) {
    }

    public long getSessionRemainingTimeMs() {
        return 0L;
    }

    public final String getCategory() {
        if (delegate == null) return null;
        try {
            return delegate.getCategory();
        } catch (RemoteException e) {
            return null;
        }
    }

    public final String getSessionId() {
        if (delegate == null) return null;
        try {
            return delegate.getSessionId();
        } catch (RemoteException e) {
            return null;
        }
    }

    public boolean isConnected() {
        if (delegate == null) return false;
        try {
            return delegate.isConnected();
        } catch (RemoteException e) {
            return false;
        }
    }

    public boolean isConnecting() {
        if (delegate == null) return false;
        try {
            return delegate.isConnecting();
        } catch (RemoteException e) {
            return false;
        }
    }

    public boolean isDisconnecting() {
        if (delegate == null) return false;
        try {
            return delegate.isDisconnecting();
        } catch (RemoteException e) {
            return false;
        }
    }

    public boolean isDisconnected() {
        if (delegate == null) return true;
        try {
            return delegate.isDisconnected();
        } catch (RemoteException e) {
            return true;
        }
    }

    public boolean isResuming() {
        if (delegate == null) return false;
        try {
            return delegate.isResuming();
        } catch (RemoteException e) {
            return false;
        }
    }

    public boolean isSuspended() {
        if (delegate == null) return false;
        try {
            return delegate.isSuspended();
        } catch (RemoteException e) {
            return false;
        }
    }

    protected final void notifySessionStarted(String sessionId) {
        if (delegate == null) return;
        try {
            delegate.notifySessionStarted(sessionId);
        } catch (RemoteException ignored) {
        }
    }

    protected final void notifyFailedToStartSession(int error) {
        if (delegate == null) return;
        try {
            delegate.notifyFailedToStartSession(error);
        } catch (RemoteException ignored) {
        }
    }

    protected final void notifySessionEnded(int error) {
        if (delegate == null) return;
        try {
            delegate.notifySessionEnded(error);
        } catch (RemoteException ignored) {
        }
    }

    protected final void notifySessionResumed(boolean wasSuspended) {
        if (delegate == null) return;
        try {
            delegate.notifySessionResumed(wasSuspended);
        } catch (RemoteException ignored) {
        }
    }

    protected final void notifyFailedToResumeSession(int error) {
        if (delegate == null) return;
        try {
            delegate.notifyFailedToResumeSession(error);
        } catch (RemoteException ignored) {
        }
    }

    protected final void notifySessionSuspended(int reason) {
        if (delegate == null) return;
        try {
            delegate.notifySessionSuspended(reason);
        } catch (RemoteException ignored) {
        }
    }

    public final IObjectWrapper getWrappedObject() {
        if (delegate == null) return null;
        try {
            return delegate.getWrappedObject();
        } catch (RemoteException e) {
            return null;
        }
    }
}
