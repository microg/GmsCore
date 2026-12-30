package com.google.android.gms.cast.framework.media;

import com.google.android.gms.cast.framework.media.NotificationAction;
import com.google.android.gms.dynamic.IObjectWrapper;

interface INotificationActionsProvider {
    int getSupportedVersion() = 0;
    IObjectWrapper getWrappedObject() = 1;
    List<NotificationAction> getNotificationActions() = 2;
    int[] getCompactViewActionIndices() = 3;
}
