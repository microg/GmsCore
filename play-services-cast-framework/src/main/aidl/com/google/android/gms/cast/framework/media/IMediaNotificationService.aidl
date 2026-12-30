package com.google.android.gms.cast.framework.media;

import android.content.Intent;
import android.os.IBinder;

interface IMediaNotificationService {
    void onCreate() = 0;
    int onStartCommand(in Intent intent, int flags, int startId) = 1;
    IBinder onBind(in Intent intent) = 2;
    void onDestroy() = 3;
}