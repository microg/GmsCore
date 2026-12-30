package com.google.android.gms.cast.framework.media.internal;

interface IFetchBitmapTaskProgressPublisher {
    void publishProgress(long downloadedBytes, long totalBytes) = 0;
    int getSupportedVersion() = 1;
}