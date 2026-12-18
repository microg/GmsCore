/*
 * SPDX-FileCopyrightText: 2025 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing.internal;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;

public interface INearbySharingService extends IInterface {
    void registerSharingCallback(INearbySharingCallback callback) throws RemoteException;
    void unregisterSharingCallback(INearbySharingCallback callback) throws RemoteException;
    void startDiscovery(IDiscoveryCallback callback) throws RemoteException;
    void stopDiscovery() throws RemoteException;

    abstract class Stub extends Binder implements INearbySharingService {
        public Stub() {
            attachInterface(this, "com.google.android.gms.nearby.sharing.internal.INearbySharingService");
        }

        @Override
        public IBinder asBinder() {
            return this;
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code >= IBinder.FIRST_CALL_TRANSACTION && code <= IBinder.LAST_CALL_TRANSACTION) {
                data.enforceInterface("com.google.android.gms.nearby.sharing.internal.INearbySharingService");
            }
            switch (code) {
                case INTERFACE_TRANSACTION:
                    reply.writeString("com.google.android.gms.nearby.sharing.internal.INearbySharingService");
                    return true;
                case 1:
                    registerSharingCallback(INearbySharingCallback.Stub.asInterface(data.readStrongBinder()));
                    reply.writeNoException();
                    return true;
                case 2:
                    unregisterSharingCallback(INearbySharingCallback.Stub.asInterface(data.readStrongBinder()));
                    reply.writeNoException();
                    return true;
                case 3:
                    startDiscovery(IDiscoveryCallback.Stub.asInterface(data.readStrongBinder()));
                    reply.writeNoException();
                    return true;
                case 4:
                    stopDiscovery();
                    reply.writeNoException();
                    return true;
            }
            return super.onTransact(code, data, reply, flags);
        }
    }
}