/* SPDX-License-Identifier: Apache-2.0 */
package com.google.android.gms.smartdevice.directtransfer.internal;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;
import com.google.android.gms.common.api.Status;

public interface IDirectTransferCallback extends IInterface {
    void onResult(Status status) throws RemoteException;

    abstract class Stub extends Binder implements IDirectTransferCallback {
        public static final String DESCRIPTOR = "com.google.android.gms.smartdevice.directtransfer.internal.IDirectTransferCallback";
        public static final int TRANSACTION_onResult = 1;
        public Stub() { attachInterface(this, DESCRIPTOR); }
        public static IDirectTransferCallback asInterface(IBinder binder) {
            if (binder == null) return null;
            IInterface local = binder.queryLocalInterface(DESCRIPTOR);
            return local instanceof IDirectTransferCallback ? (IDirectTransferCallback) local : new Proxy(binder);
        }
        @Override public IBinder asBinder() { return this; }
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) { reply.writeString(DESCRIPTOR); return true; }
            if (code != TRANSACTION_onResult) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(DESCRIPTOR);
            Status status = data.readInt() != 0 ? Status.CREATOR.createFromParcel(data) : null;
            if (data.dataAvail() != 0) throw new android.os.BadParcelableException("Trailing callback data");
            onResult(status);
            return true;
        }
        private static final class Proxy implements IDirectTransferCallback {
            private final IBinder remote;
            Proxy(IBinder remote) { this.remote = remote; }
            @Override public IBinder asBinder() { return remote; }
            @Override public void onResult(Status status) throws RemoteException {
                Parcel data = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    if (status == null) data.writeInt(0);
                    else { data.writeInt(1); status.writeToParcel(data, 0); }
                    if (!remote.transact(TRANSACTION_onResult, data, null, IBinder.FLAG_ONEWAY))
                        throw new RemoteException("Unsupported IDirectTransferCallback transaction 1");
                } finally { data.recycle(); }
            }
        }
    }
}
