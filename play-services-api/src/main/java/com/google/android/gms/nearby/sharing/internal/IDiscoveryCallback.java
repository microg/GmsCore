/*
 * SPDX-FileCopyrightText: 2025 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing.internal;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;

public interface IDiscoveryCallback extends IInterface {
    abstract class Stub extends Binder implements IDiscoveryCallback {
        public static IDiscoveryCallback asInterface(IBinder binder) {
            if (binder == null) return null;
            return new IDiscoveryCallback() {
                @Override
                public IBinder asBinder() {
                    return binder;
                }
            };
        }
    }
}