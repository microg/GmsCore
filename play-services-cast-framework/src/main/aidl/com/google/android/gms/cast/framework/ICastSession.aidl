package com.google.android.gms.cast.framework;

import android.os.Bundle;

import com.google.android.gms.cast.ApplicationMetadata;
import com.google.android.gms.common.ConnectionResult;

interface ICastSession {
    void onConnected(in Bundle connectionHint) = 0;
    void onConnectionSuspended(int cause) = 1;
    void onConnectionFailed(in ConnectionResult result) = 2;
    void onApplicationConnectionSuccess(in ApplicationMetadata applicationMetadata, String applicationStatus, String sessionId, boolean wasLaunched) = 3;
    void onApplicationConnectionFailure(int statusCode) = 4;
    void disconnectFromDevice(boolean stopCasting, int statusCode) = 5;
}
