package com.google.android.gms.wearable.internal;

interface IChannelStreamCallbacks {
    void onChannelUnexpectedlyClosed(int errorCode, int appSpecificErrorCode) = 1;
}
