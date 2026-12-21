/*
 * SPDX-FileCopyrightText: 2025 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing.internal;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

public interface INearbySharingCallback extends IInterface {
    abstract class Stub extends Binder implements INearbySharingCallback {
        public static INearbySharingCallback asInterface(IBinder binder) {
            if (binder == null) return null;
            return new INearbySharingCallback() {
                @Override
                public IBinder asBinder() {
                    return binder;
                }
            };
        }
    }
}