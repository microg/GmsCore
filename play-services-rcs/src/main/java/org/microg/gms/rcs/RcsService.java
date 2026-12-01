/*
 * SPDX-FileCopyrightText: 2025 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.rcs;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.RemoteException;
import android.util.Log;

import androidx.annotation.Nullable;

public class RcsService extends Service {

    private static final String TAG = "RcsService";

    private final IRcsService.Stub binder = new IRcsService.Stub() {
        @Override
        public boolean isRcsServiceAvailable() throws RemoteException {
            Log.d(TAG, "isRcsServiceAvailable called");
            return false;
        }

        @Override
        public void deleteThread(int threadId) throws RemoteException {
            Log.d(TAG, "deleteThread called: " + threadId);
        }

        @Override
        public int getMessageCount(int rcsThreadId) throws RemoteException {
            Log.d(TAG, "getMessageCount called: " + rcsThreadId);
            return 0;
        }
    };

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        if (intent == null || "com.google.android.gms.rcs.START".equals(intent.getAction()) == false) {
            return null;
        }
        Log.d(TAG, "RCS service bound");
        return binder;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Log.d(TAG, "RCS service created");
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        Log.d(TAG, "RCS service destroyed");
    }
}
