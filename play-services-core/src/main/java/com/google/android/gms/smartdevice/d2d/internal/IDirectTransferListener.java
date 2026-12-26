/* SPDX-License-Identifier: Apache-2.0 */
package com.google.android.gms.smartdevice.d2d.internal;

import android.app.PendingIntent;
import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.common.api.ApiMetadata;
import com.google.android.gms.smartdevice.d2d.AccountTransferResult;
import com.google.android.gms.smartdevice.d2d.BootstrapAccount;
import com.google.android.gms.smartdevice.d2d.BootstrapConfigurations;
import java.util.List;

public interface IDirectTransferListener extends IInterface {
    void onCompleted(AccountTransferResult[] results) throws RemoteException;
    void onShowUi(PendingIntent pendingIntent) throws RemoteException;
    void onError(int errorCode, String description) throws RemoteException;

    abstract class Stub extends Binder implements IDirectTransferListener {
        public static final String DESCRIPTOR = "com.google.android.gms.smartdevice.d2d.internal.IDirectTransferListener";
        public static final int TRANSACTION_onCompleted = 1;
        public static final int TRANSACTION_onShowUi = 2;
        public static final int TRANSACTION_onError = 3;

        public Stub() { attachInterface(this, DESCRIPTOR); }

        public static IDirectTransferListener asInterface(IBinder binder) {
            if (binder == null) return null;
            IInterface local = binder.queryLocalInterface(DESCRIPTOR);
            return local instanceof IDirectTransferListener ? (IDirectTransferListener) local : new Proxy(binder);
        }

        @Override
        public IBinder asBinder() { return this; }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) { reply.writeString(DESCRIPTOR); return true; }
            switch (code) {
                case 1: {
                    data.enforceInterface(DESCRIPTOR);
                    AccountTransferResult[] results = data.createTypedArray(AccountTransferResult.CREATOR);
                    onCompleted(results);
                    reply.writeNoException();
                    return true;
                }
                case 2: {
                    data.enforceInterface(DESCRIPTOR);
                    PendingIntent pendingIntent = (data.readInt() != 0 ? PendingIntent.CREATOR.createFromParcel(data) : null);
                    onShowUi(pendingIntent);
                    reply.writeNoException();
                    return true;
                }
                case 3: {
                    data.enforceInterface(DESCRIPTOR);
                    int errorCode = data.readInt();
                    String description = data.readString();
                    onError(errorCode, description);
                    reply.writeNoException();
                    return true;
                }
                default: return super.onTransact(code, data, reply, flags);
            }
        }

        private static final class Proxy implements IDirectTransferListener {
            private final IBinder remote;
            Proxy(IBinder remote) { this.remote = remote; }
            @Override
            public IBinder asBinder() { return remote; }

            @Override
            public void onCompleted(AccountTransferResult[] results) throws RemoteException {
                Parcel data = Parcel.obtain();
                Parcel reply = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    data.writeTypedArray(results, 0);
                    if (!remote.transact(1, data, reply, 0)) {
                        throw new RemoteException("Unsupported IDirectTransferListener transaction 1");
                    }
                    reply.readException();
                } finally {
                    data.recycle();
                    reply.recycle();
                }
            }

            @Override
            public void onShowUi(PendingIntent pendingIntent) throws RemoteException {
                Parcel data = Parcel.obtain();
                Parcel reply = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    if (pendingIntent == null) { data.writeInt(0); } else { data.writeInt(1); pendingIntent.writeToParcel(data, 0); }
                    if (!remote.transact(2, data, reply, 0)) {
                        throw new RemoteException("Unsupported IDirectTransferListener transaction 2");
                    }
                    reply.readException();
                } finally {
                    data.recycle();
                    reply.recycle();
                }
            }

            @Override
            public void onError(int errorCode, String description) throws RemoteException {
                Parcel data = Parcel.obtain();
                Parcel reply = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    data.writeInt(errorCode);
                    data.writeString(description);
                    if (!remote.transact(3, data, reply, 0)) {
                        throw new RemoteException("Unsupported IDirectTransferListener transaction 3");
                    }
                    reply.readException();
                } finally {
                    data.recycle();
                    reply.recycle();
                }
            }
        }
    }
}
