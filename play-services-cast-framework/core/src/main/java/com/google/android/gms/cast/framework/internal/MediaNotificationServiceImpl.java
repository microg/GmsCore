/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework.internal;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;

import com.google.android.gms.cast.framework.media.CastMediaOptions;
import com.google.android.gms.cast.framework.media.IMediaNotificationService;
import com.google.android.gms.cast.framework.media.MediaIntentReceiver;
import com.google.android.gms.cast.framework.media.NotificationOptions;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.dynamic.ObjectWrapper;

public class MediaNotificationServiceImpl extends IMediaNotificationService.Stub {
    private static final String CHANNEL_ID = "cast_media_notification";
    private static final int NOTIFICATION_ID = 1;

    private final Service clientService;
    private final CastMediaOptions mediaOptions;
    private NotificationManager notificationManager;

    public MediaNotificationServiceImpl(
            IObjectWrapper serviceWrapper,
            IObjectWrapper castContextWrapper,
            IObjectWrapper resourcesWrapper,
            CastMediaOptions options) {
        Object svc = serviceWrapper != null ? ObjectWrapper.unwrap(serviceWrapper) : null;
        this.clientService = svc instanceof Service ? (Service) svc : null;
        this.mediaOptions = options;
    }

    @Override
    public void onCreate() {
        if (clientService == null) return;
        notificationManager = (NotificationManager) clientService.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && notificationManager != null) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Cast Media Controls",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setShowBadge(false);
            notificationManager.createNotificationChannel(channel);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (clientService == null) {
            return Service.START_NOT_STICKY;
        }
        if (intent == null) {
            stopNotification();
            return Service.START_NOT_STICKY;
        }

        String title = intent.getStringExtra("extra_media_notification_title");
        if (title == null || title.isEmpty()) {
            title = "Casting media";
        }
        String subtitle = intent.getStringExtra("extra_media_notification_subtitle");
        if (subtitle == null) {
            subtitle = "";
        }

        NotificationOptions notifOpts = mediaOptions != null ? mediaOptions.getNotificationOptions() : null;
        int smallIcon = (notifOpts != null && notifOpts.getSmallIconDrawableResId() != 0)
                ? notifOpts.getSmallIconDrawableResId()
                : android.R.drawable.ic_media_play;

        int pendingFlags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                ? (PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
                : PendingIntent.FLAG_UPDATE_CURRENT;

        Intent toggleIntent = new Intent(MediaIntentReceiver.ACTION_TOGGLE_PLAYBACK)
                .setPackage(clientService.getPackageName());
        PendingIntent togglePending = PendingIntent.getBroadcast(clientService, 1, toggleIntent, pendingFlags);

        Intent stopIntent = new Intent(MediaIntentReceiver.ACTION_STOP_CASTING)
                .setPackage(clientService.getPackageName());
        PendingIntent stopPending = PendingIntent.getBroadcast(clientService, 2, stopIntent, pendingFlags);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(clientService, CHANNEL_ID)
                .setSmallIcon(smallIcon)
                .setContentTitle(title)
                .setContentText(subtitle)
                .setOngoing(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .addAction(android.R.drawable.ic_media_pause, "Play/Pause", togglePending)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending);

        if (notifOpts != null && notifOpts.getTargetActivityClassName() != null) {
            Intent contentIntent = new Intent()
                    .setClassName(clientService.getPackageName(), notifOpts.getTargetActivityClassName())
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            builder.setContentIntent(PendingIntent.getActivity(clientService, 0, contentIntent, pendingFlags));
        }

        Notification notification = builder.build();
        try {
            clientService.startForeground(NOTIFICATION_ID, notification);
        } catch (Exception e) {
            if (notificationManager != null) {
                notificationManager.notify(NOTIFICATION_ID, notification);
            }
        }
        return Service.START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        stopNotification();
    }

    private void stopNotification() {
        if (clientService != null) {
            try {
                clientService.stopForeground(true);
            } catch (Exception ignored) {
            }
        }
        if (notificationManager != null) {
            notificationManager.cancel(NOTIFICATION_ID);
        }
    }
}
