/*
 * SPDX-FileCopyrightText: 2022 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework;

import android.content.Context;
import android.os.RemoteException;

import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

public class DiscoveryManager {
    private final Context context;
    private final IDiscoveryManager delegate;

    public DiscoveryManager(Context context, IDiscoveryManager delegate) {
        this.context = context;
        this.delegate = delegate;
    }

    public void startDiscovery() {
        try {
            delegate.startDiscovery();
        } catch (RemoteException ignored) {
        }
    }

    public void stopDiscovery() {
        try {
            delegate.stopDiscovery();
        } catch (RemoteException ignored) {
        }
    }

    public void addDiscoveryManagerListener(DiscoveryManagerListener listener) {
        if (listener == null) return;
        try {
            delegate.addDiscoveryManagerListener(new ListenerStub(listener));
        } catch (RemoteException ignored) {
        }
    }

    public void removeDiscoveryManagerListener(DiscoveryManagerListener listener) {
        if (listener == null) return;
        try {
            delegate.removeDiscoveryManagerListener(new ListenerStub(listener));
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

    private static final class ListenerStub extends IDiscoveryManagerListener.Stub {
        private final DiscoveryManagerListener listener;

        ListenerStub(DiscoveryManagerListener listener) {
            this.listener = listener;
        }

        @Override
        public IObjectWrapper getWrappedThis() {
            return ObjectWrapper.wrap(listener);
        }

        @Override
        public void onDeviceAvailabilityChanged(boolean deviceAvailable) {
            listener.onDeviceAvailabilityChanged(deviceAvailable);
        }
    }
}
