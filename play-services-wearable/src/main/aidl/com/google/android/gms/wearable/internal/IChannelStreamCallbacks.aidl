package com.google.android.gms.wearable.internal;

interface IChannelStreamCallbacks {
    void onChannelUnexpectedlyClosed(int closeReason, int appSpecificErrorCode) = 1;
}
