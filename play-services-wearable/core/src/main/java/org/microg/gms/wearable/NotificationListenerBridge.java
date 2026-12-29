/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.wearable;

import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.app.Notification;
import android.text.TextUtils;
import android.util.Log;

import com.google.android.gms.wearable.DataMap;
import com.google.android.gms.wearable.internal.PutDataRequest;

import java.util.HashMap;
import java.util.Map;

/**
 * Bridges notifications posted on the phone to connected Wear OS nodes as data layer items,
 * so that watch apps with the {@code LISTEN_NOTIFICATIONS} listener can echo them.
 * <p>
 * Schema (a single data item per notification, keyed by {@code Notification.getKey()}):
 * <ul>
 * <li>path: {@code /notification/{key}}</li>
 * <li>{@code pkg}: the notifying package, {@code id}/{@code tag}: the notification identity,
 * {@code title}/{@code text}/{@code subText}/{@code bigText}: display strings,
 * {@code when}: post time millis, {@code priority}: the notification priority.</li>
 * </ul>
 * A removed notification is deleted by path. Updates within {@link #THROTTLE_MS} of a
 * previous post of the same key are dropped, which keeps update storms (e.g. chat apps
 * re-posting progress) from flooding the data layer.
 */
public class NotificationListenerBridge extends NotificationListenerService {
    private static final String TAG = "GmsNlBridge";
    private static final long THROTTLE_MS = 1000;

    private final Map<String, Long> lastPosted = new HashMap<>();
    private HandlerThread workerThread;
    private Handler worker;

    @Override
    public void onCreate() {
        super.onCreate();
        workerThread = new HandlerThread("GmsNlBridge");
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        workerThread.quitSafely();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        final Notification notification = sbn.getNotification();
        if (notification == null || sbn.getKey() == null) return;
        synchronized (lastPosted) {
            Long last = lastPosted.get(sbn.getKey());
            if (last != null && System.currentTimeMillis() - last < THROTTLE_MS) return;
            lastPosted.put(sbn.getKey(), System.currentTimeMillis());
        }
        final StatusBarNotification copy = sbn;
        worker.post(() -> {
            WearableService service = WearableService.getInstance();
            if (service == null) return;
            try {
                PutDataRequest request = PutDataRequest.create(notificationUri(copy))
                        .setData(buildDataMap(copy).toByteArray());
                service.getWearable().putData(request, getPackageName());
            } catch (Exception e) {
                Log.w(TAG, "Failed to put notification " + sbn.getKey(), e);
            }
        });
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn, RankingMap rankingMap) {
        onNotificationRemoved(sbn);
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn.getKey() == null) return;
        synchronized (lastPosted) {
            lastPosted.remove(sbn.getKey());
        }
        worker.post(() -> {
            WearableService service = WearableService.getInstance();
            if (service == null) return;
            try {
                service.getWearable().deleteDataItems(notificationUri(sbn), getPackageName());
            } catch (Exception e) {
                Log.w(TAG, "Failed to delete notification " + sbn.getKey(), e);
            }
        });
    }

    private static Uri notificationUri(StatusBarNotification sbn) {
        // No authority: fixHost() maps a null host to the local node ID for both put and delete.
        return new Uri.Builder().scheme("wear")
                .path("/notification/" + Uri.encode(sbn.getKey())).build();
    }

    private static DataMap buildDataMap(StatusBarNotification sbn) {
        Notification notification = sbn.getNotification();
        Bundle extras = notification.extras;
        DataMap dataMap = new DataMap();
        dataMap.putString("pkg", sbn.getPackageName());
        dataMap.putInt("id", sbn.getId());
        if (sbn.getTag() != null) dataMap.putString("tag", sbn.getTag());
        putIfNotNull(extras.getString(Notification.EXTRA_TITLE), dataMap, "title");
        putIfNotNull(extras.getString(Notification.EXTRA_SUB_TEXT), dataMap, "subText");
        String text = extras.getString(Notification.EXTRA_TEXT);
        String bigText = extras.getString(Notification.EXTRA_BIG_TEXT);
        if (bigText == null) bigText = extractLines(extras);
        if (bigText == null) bigText = text;
        if (text == null) text = bigText;
        putIfNotNull(text, dataMap, "text");
        putIfNotNull(bigText, dataMap, "bigText");
        dataMap.putLong("when", sbn.getPostTime());
        dataMap.putInt("priority", notification.priority);
        dataMap.putBoolean("ongoing", (notification.flags & Notification.FLAG_ONGOING_EVENT) != 0);
        return dataMap;
    }

    private static String extractLines(Bundle extras) {
        CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null && lines.length > 0) {
            StringBuilder builder = new StringBuilder();
            for (CharSequence line : lines) {
                if (builder.length() > 0) builder.append('\n');
                builder.append(line);
            }
            return builder.toString();
        }
        return null;
    }

    private static void putIfNotNull(String value, DataMap dataMap, String key) {
        if (!TextUtils.isEmpty(value)) dataMap.putString(key, value);
    }
}