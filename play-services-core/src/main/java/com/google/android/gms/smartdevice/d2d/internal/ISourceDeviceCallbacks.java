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

public interface ISourceDeviceCallbacks extends IInterface {
    void onBootstrappableAccountsResult(Status status, List<BootstrapAccount> accounts) throws RemoteException;
    void onStartDirectTransferResult(Status status) throws RemoteException;
    void onAbortDirectTransferResult(Status status) throws RemoteException;

    abstract class Stub extends Binder implements ISourceDeviceCallbacks {
        public static final String DESCRIPTOR = "com.google.android.gms.smartdevice.d2d.internal.ISourceDeviceCallbacks";
        public static final int TRANSACTION_onBootstrappableAccountsResult = 9;
        public static final int TRANSACTION_onStartDirectTransferResult = 10;
        public static final int TRANSACTION_onAbortDirectTransferResult = 11;

        public Stub() { attachInterface(this, DESCRIPTOR); }

        public static ISourceDeviceCallbacks asInterface(IBinder binder) {
            if (binder == null) return null;
            IInterface local = binder.queryLocalInterface(DESCRIPTOR);
            return local instanceof ISourceDeviceCallbacks ? (ISourceDeviceCallbacks) local : new Proxy(binder);
        }

        @Override
        public IBinder asBinder() { return this; }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) { reply.writeString(DESCRIPTOR); return true; }
            switch (code) {
                case 9: {
                    data.enforceInterface(DESCRIPTOR);
                    Status status = (data.readInt() != 0 ? Status.CREATOR.createFromParcel(data) : null);
                    List<BootstrapAccount> accounts = data.createTypedArrayList(BootstrapAccount.CREATOR);
                    onBootstrappableAccountsResult(status, accounts);
                    return true;
                }
                case 10: {
                    data.enforceInterface(DESCRIPTOR);
                    Status status = (data.readInt() != 0 ? Status.CREATOR.createFromParcel(data) : null);
                    onStartDirectTransferResult(status);
                    return true;
                }
                case 11: {
                    data.enforceInterface(DESCRIPTOR);
                    Status status = (data.readInt() != 0 ? Status.CREATOR.createFromParcel(data) : null);
                    onAbortDirectTransferResult(status);
                    return true;
                }
                default: return super.onTransact(code, data, reply, flags);
            }
        }

        private static final class Proxy implements ISourceDeviceCallbacks {
            private final IBinder remote;
            Proxy(IBinder remote) { this.remote = remote; }
            @Override
            public IBinder asBinder() { return remote; }

            @Override
            public void onBootstrappableAccountsResult(Status status, List<BootstrapAccount> accounts) throws RemoteException {
                Parcel data = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    if (status == null) { data.writeInt(0); } else { data.writeInt(1); status.writeToParcel(data, 0); }
                    data.writeTypedList(accounts);
                    if (!remote.transact(9, data, null, IBinder.FLAG_ONEWAY)) {
                        throw new RemoteException("Unsupported ISourceDeviceCallbacks transaction 9");
                    }
                } finally {
                    data.recycle();
                }
            }

            @Override
            public void onStartDirectTransferResult(Status status) throws RemoteException {
                Parcel data = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    if (status == null) { data.writeInt(0); } else { data.writeInt(1); status.writeToParcel(data, 0); }
                    if (!remote.transact(10, data, null, IBinder.FLAG_ONEWAY)) {
                        throw new RemoteException("Unsupported ISourceDeviceCallbacks transaction 10");
                    }
                } finally {
                    data.recycle();
                }
            }

            @Override
            public void onAbortDirectTransferResult(Status status) throws RemoteException {
                Parcel data = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    if (status == null) { data.writeInt(0); } else { data.writeInt(1); status.writeToParcel(data, 0); }
                    if (!remote.transact(11, data, null, IBinder.FLAG_ONEWAY)) {
                        throw new RemoteException("Unsupported ISourceDeviceCallbacks transaction 11");
                    }
                } finally {
                    data.recycle();
                }
            }
        }
    }
}
