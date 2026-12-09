/*
 * Copyright (C) 2026 microG Project Team
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.microg.gms.wearable.notification;

import android.app.PendingIntent;
import android.app.Notification;
import android.content.Intent;
import android.os.Build;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.util.Log;

import java.lang.ref.WeakReference;

/**
 * Listens to the notifications of this device and hands them to {@link NotificationBridge}.
 * <p>
 * The service is only active once the user granted notification access to microG in the system
 * settings, so it stays out of the way on devices that never pair a watch.
 */
public class WearNotificationListener extends NotificationListenerService {
    private static final String TAG = "GmsWearNotifySvc";

    private static volatile WeakReference<WearNotificationListener> instance = new WeakReference<WearNotificationListener>(null);

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        instance = new WeakReference<WearNotificationListener>(this);
        Log.d(TAG, "Notification access granted");
    }

    @Override
    public void onListenerDisconnected() {
        instance = new WeakReference<WearNotificationListener>(null);
        super.onListenerDisconnected();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        if (getPackageName().equals(sbn.getPackageName())) return;
        NotificationSnapshot snapshot = NotificationSnapshot.from(sbn);
        if (snapshot == null) return;
        Log.d(TAG, "Mirroring " + snapshot.summary());
        NotificationBridge.post(snapshot);
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null) return;
        if (getPackageName().equals(sbn.getPackageName())) return;
        NotificationBridge.dismiss(sbn.getKey());
    }

    static void dismiss(String key) {
        WearNotificationListener listener = instance.get();
        if (listener == null) {
            Log.d(TAG, "No listener for dismissal of " + key);
            return;
        }
        try {
            listener.cancelNotification(key);
        } catch (Exception e) {
            Log.w(TAG, "Could not dismiss " + key, e);
        }
    }

    /**
     * Runs the {@code actionId}-th action of the notification {@code key}, as if it was tapped on
     * the phone.
     */
    static void invokeAction(String key, int actionId) {
        WearNotificationListener listener = instance.get();
        if (listener == null || actionId < 0) return;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        StatusBarNotification match = null;
        try {
            StatusBarNotification[] active = listener.getActiveNotifications();
            if (active != null) {
                for (StatusBarNotification sbn : active) {
                    if (TextUtils.equals(key, sbn.getKey())) {
                        match = sbn;
                        break;
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Could not read active notifications", e);
            return;
        }
        if (match == null || match.getNotification().actions == null) return;
        Notification.Action[] actions = match.getNotification().actions;
        if (actionId >= actions.length) return;
        PendingIntent intent = actions[actionId].actionIntent;
        if (intent == null) return;
        try {
            intent.send();
        } catch (PendingIntent.CanceledException e) {
            Log.w(TAG, "Could not run action " + actionId + " of " + key, e);
        }
    }

    /**
     * Opens the system notification access screen. Callers are on an activity, the listener itself
     * is not exposed outside of the package.
     */
    public static Intent accessSettingsIntent() {
        return new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS");
    }
}
