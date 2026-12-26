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

/** Legacy source-device API. pipes[0] reads from the client; pipes[1] writes to it. */
public interface ISourceDeviceService extends IInterface {
    void getBootstrappableAccounts(ISourceDeviceCallbacks callbacks) throws RemoteException;
    void startDirectTransfer(ISourceDeviceCallbacks callbacks, BootstrapConfigurations configurations, ParcelFileDescriptor[] pipes, IDirectTransferListener listener) throws RemoteException;
    void abortDirectTransfer(ISourceDeviceCallbacks callbacks) throws RemoteException;

    abstract class Stub extends Binder implements ISourceDeviceService {
        public static final String DESCRIPTOR = "com.google.android.gms.smartdevice.d2d.internal.ISourceDeviceService";
        public static final int TRANSACTION_getBootstrappableAccounts = 9;
        public static final int TRANSACTION_startDirectTransfer = 10;
        public static final int TRANSACTION_abortDirectTransfer = 11;

        public Stub() { attachInterface(this, DESCRIPTOR); }

        public static ISourceDeviceService asInterface(IBinder binder) {
            if (binder == null) return null;
            IInterface local = binder.queryLocalInterface(DESCRIPTOR);
            return local instanceof ISourceDeviceService ? (ISourceDeviceService) local : new Proxy(binder);
        }

        @Override
        public IBinder asBinder() { return this; }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) { reply.writeString(DESCRIPTOR); return true; }
            switch (code) {
                case 9: {
                    data.enforceInterface(DESCRIPTOR);
                    ISourceDeviceCallbacks callbacks = ISourceDeviceCallbacks.Stub.asInterface(data.readStrongBinder());
                    // Old companions omit metadata entirely; modern callers append it.
                    if (data.dataAvail() > 0 && data.readInt() != 0) {
                        ApiMetadata.CREATOR.createFromParcel(data);
                    }
                    getBootstrappableAccounts(callbacks);
                    return true;
                }
                case 10: {
                    data.enforceInterface(DESCRIPTOR);
                    ISourceDeviceCallbacks callbacks = ISourceDeviceCallbacks.Stub.asInterface(data.readStrongBinder());
                    BootstrapConfigurations configurations = (data.readInt() != 0 ? BootstrapConfigurations.CREATOR.createFromParcel(data) : null);
                    ParcelFileDescriptor[] pipes = data.createTypedArray(ParcelFileDescriptor.CREATOR);
                    IDirectTransferListener listener = IDirectTransferListener.Stub.asInterface(data.readStrongBinder());
                    // Old companions omit metadata entirely; modern callers append it.
                    if (data.dataAvail() > 0 && data.readInt() != 0) {
                        ApiMetadata.CREATOR.createFromParcel(data);
                    }
                    startDirectTransfer(callbacks, configurations, pipes, listener);
                    return true;
                }
                case 11: {
                    data.enforceInterface(DESCRIPTOR);
                    ISourceDeviceCallbacks callbacks = ISourceDeviceCallbacks.Stub.asInterface(data.readStrongBinder());
                    // Old companions omit metadata entirely; modern callers append it.
                    if (data.dataAvail() > 0 && data.readInt() != 0) {
                        ApiMetadata.CREATOR.createFromParcel(data);
                    }
                    abortDirectTransfer(callbacks);
                    return true;
                }
                default: return super.onTransact(code, data, reply, flags);
            }
        }

        private static final class Proxy implements ISourceDeviceService {
            private final IBinder remote;
            Proxy(IBinder remote) { this.remote = remote; }
            @Override
            public IBinder asBinder() { return remote; }

            @Override
            public void getBootstrappableAccounts(ISourceDeviceCallbacks callbacks) throws RemoteException {
                Parcel data = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    data.writeStrongBinder(callbacks == null ? null : callbacks.asBinder());
                    if (!remote.transact(9, data, null, IBinder.FLAG_ONEWAY)) {
                        throw new RemoteException("Unsupported ISourceDeviceService transaction 9");
                    }
                } finally {
                    data.recycle();
                }
            }

            @Override
            public void startDirectTransfer(ISourceDeviceCallbacks callbacks, BootstrapConfigurations configurations, ParcelFileDescriptor[] pipes, IDirectTransferListener listener) throws RemoteException {
                Parcel data = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    data.writeStrongBinder(callbacks == null ? null : callbacks.asBinder());
                    if (configurations == null) { data.writeInt(0); } else { data.writeInt(1); configurations.writeToParcel(data, 0); }
                    data.writeTypedArray(pipes, 0);
                    data.writeStrongBinder(listener == null ? null : listener.asBinder());
                    if (!remote.transact(10, data, null, IBinder.FLAG_ONEWAY)) {
                        throw new RemoteException("Unsupported ISourceDeviceService transaction 10");
                    }
                } finally {
                    data.recycle();
                }
            }

            @Override
            public void abortDirectTransfer(ISourceDeviceCallbacks callbacks) throws RemoteException {
                Parcel data = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DESCRIPTOR);
                    data.writeStrongBinder(callbacks == null ? null : callbacks.asBinder());
                    if (!remote.transact(11, data, null, IBinder.FLAG_ONEWAY)) {
                        throw new RemoteException("Unsupported ISourceDeviceService transaction 11");
                    }
                } finally {
                    data.recycle();
                }
            }
        }
    }
}
