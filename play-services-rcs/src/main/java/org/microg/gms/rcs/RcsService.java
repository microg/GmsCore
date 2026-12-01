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

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class RcsService extends Service {

    private static final String TAG = "RcsService";

    private final IRcsService.Stub binder = new IRcsService.Stub() {
        @Override
        public boolean isRcsServiceAvailable() throws RemoteException {
            Log.d(TAG, "isRcsServiceAvailable called");
            return true;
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

        @Override
        public String getRegistrationId() throws RemoteException {
            Log.d(TAG, "getRegistrationId called");
            return null;
        }

        @Override
        public int getProvisioningStatus() throws RemoteException {
            Log.d(TAG, "getProvisioningStatus called");
            return 0; // PROVISIONING_STATUS_UNKNOWN
        }

        @Override
        public void registerProvisioningCallback(IRcsServiceCallback callback) throws RemoteException {
            Log.d(TAG, "registerProvisioningCallback called");
            if (callback != null) {
                provisioningCallbacks.put(callback.asBinder(), callback);
            }
        }

        @Override
        public void unregisterProvisioningCallback(IRcsServiceCallback callback) throws RemoteException {
            Log.d(TAG, "unregisterProvisioningCallback called");
            if (callback != null) {
                provisioningCallbacks.remove(callback.asBinder());
            }
        }

        @Override
        public boolean isRcsCapable() throws RemoteException {
            Log.d(TAG, "isRcsCapable called");
            return true;
        }

        @Override
        public void sendMessage(int threadId, String message) throws RemoteException {
            Log.d(TAG, "sendMessage called: threadId=" + threadId + " message=" + message);
        }

        @Override
        public void markMessageAsRead(int messageId) throws RemoteException {
            Log.d(TAG, "markMessageAsRead called: " + messageId);
        }

        @Override
        public void startTyping(int threadId) throws RemoteException {
            Log.d(TAG, "startTyping called: " + threadId);
        }

        @Override
        public void stopTyping(int threadId) throws RemoteException {
            Log.d(TAG, "stopTyping called: " + threadId);
        }

        @Override
        public void fetchMessageHistory(int threadId, int limit) throws RemoteException {
            Log.d(TAG, "fetchMessageHistory called: threadId=" + threadId + " limit=" + limit);
        }

        @Override
        public void createGroup(String name, List<String> participants) throws RemoteException {
            Log.d(TAG, "createGroup called: name=" + name + " participants=" + participants);
        }

        @Override
        public void addParticipant(int groupId, String participant) throws RemoteException {
            Log.d(TAG, "addParticipant called: groupId=" + groupId + " participant=" + participant);
        }

        @Override
        public void removeParticipant(int groupId, String participant) throws RemoteException {
            Log.d(TAG, "removeParticipant called: groupId=" + groupId + " participant=" + participant);
        }

        @Override
        public void setGroupName(int groupId, String name) throws RemoteException {
            Log.d(TAG, "setGroupName called: groupId=" + groupId + " name=" + name);
        }

        @Override
        public void leaveGroup(int groupId) throws RemoteException {
            Log.d(TAG, "leaveGroup called: " + groupId);
        }

        @Override
        public void downloadAttachment(String attachmentUrl) throws RemoteException {
            Log.d(TAG, "downloadAttachment called: " + attachmentUrl);
        }

        @Override
        public void sendAttachment(int threadId, String filePath) throws RemoteException {
            Log.d(TAG, "sendAttachment called: threadId=" + threadId + " filePath=" + filePath);
        }
    };

    private final Map<android.os.IBinder, IRcsServiceCallback> provisioningCallbacks = new ConcurrentHashMap<>();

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
        provisioningCallbacks.clear();
    }
}
