/* SPDX-License-Identifier: Apache-2.0 */
package com.google.android.gms.smartdevice.directtransfer.internal;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import com.google.android.gms.common.api.ApiMetadata;
import com.google.android.gms.smartdevice.directtransfer.DirectTransferConfigurations;
import com.google.android.gms.smartdevice.d2d.internal.IDirectTransferListener;

/** Broker 210. The modern API deliberately retains the legacy d2d listener wire contract. */
public interface ISourceDirectTransferService extends IInterface {
    void start(IDirectTransferCallback callback, DirectTransferConfigurations configurations,
               ParcelFileDescriptor[] pipes, IDirectTransferListener listener) throws RemoteException;
    void stop(IDirectTransferCallback callback) throws RemoteException;

    abstract class Stub extends Binder implements ISourceDirectTransferService {
        public static final String DESCRIPTOR = "com.google.android.gms.smartdevice.directtransfer.internal.ISourceDirectTransferService";
        public static final int TRANSACTION_start = 1;
        public static final int TRANSACTION_stop = 2;
        public Stub() { attachInterface(this, DESCRIPTOR); }
        public static ISourceDirectTransferService asInterface(IBinder binder) {
            if (binder == null) return null;
            IInterface local = binder.queryLocalInterface(DESCRIPTOR);
            return local instanceof ISourceDirectTransferService ? (ISourceDirectTransferService) local : new Proxy(binder);
        }
        @Override public IBinder asBinder() { return this; }
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) { reply.writeString(DESCRIPTOR); return true; }
            switch (code) {
                case TRANSACTION_start: {
                    data.enforceInterface(DESCRIPTOR);
                    IDirectTransferCallback callback = IDirectTransferCallback.Stub.asInterface(data.readStrongBinder());
                    DirectTransferConfigurations configurations = data.readInt() != 0
                            ? DirectTransferConfigurations.CREATOR.createFromParcel(data) : null;
                    ParcelFileDescriptor[] pipes = data.createTypedArray(ParcelFileDescriptor.CREATOR);
                    IDirectTransferListener listener = IDirectTransferListener.Stub.asInterface(data.readStrongBinder());
                    if (data.readInt() != 0) ApiMetadata.CREATOR.createFromParcel(data);
                    if (data.dataAvail() != 0) throw new android.os.BadParcelableException("Trailing start data");
                    start(callback, configurations, pipes, listener);
                    return true;
                }
                case TRANSACTION_stop: {
                    data.enforceInterface(DESCRIPTOR);
                    IDirectTransferCallback callback = IDirectTransferCallback.Stub.asInterface(data.readStrongBinder());
                    if (data.readInt() != 0) ApiMetadata.CREATOR.createFromParcel(data);
                    if (data.dataAvail() != 0) throw new android.os.BadParcelableException("Trailing stop data");
                    stop(callback);
                    return true;
                }
                default: return super.onTransact(code, data, reply, flags);
            }
        }
        private static final class Proxy implements ISourceDirectTransferService {
            private final IBinder remote;
            Proxy(IBinder remote) { this.remote = remote; }
            @Override public IBinder asBinder() { return remote; }
            @Override public void start(IDirectTransferCallback callback, DirectTransferConfigurations configurations,
                                        ParcelFileDescriptor[] pipes, IDirectTransferListener listener) throws RemoteException {
                Parcel data = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    data.writeStrongBinder(callback == null ? null : callback.asBinder());
                    if (configurations == null) data.writeInt(0);
                    else { data.writeInt(1); configurations.writeToParcel(data, 0); }
                    data.writeTypedArray(pipes, 0);
                    data.writeStrongBinder(listener == null ? null : listener.asBinder());
                    if (!remote.transact(TRANSACTION_start, data, null, IBinder.FLAG_ONEWAY))
                        throw new RemoteException("Unsupported ISourceDirectTransferService transaction 1");
                } finally { data.recycle(); }
            }
            @Override public void stop(IDirectTransferCallback callback) throws RemoteException {
                Parcel data = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    data.writeStrongBinder(callback == null ? null : callback.asBinder());
                    if (!remote.transact(TRANSACTION_stop, data, null, IBinder.FLAG_ONEWAY))
                        throw new RemoteException("Unsupported ISourceDirectTransferService transaction 2");
                } finally { data.recycle(); }
            }
        }
    }
}
