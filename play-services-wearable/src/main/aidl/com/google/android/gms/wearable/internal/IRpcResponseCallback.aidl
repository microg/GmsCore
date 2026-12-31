package com.google.android.gms.wearable.internal;

oneway interface IRpcResponseCallback {
    void onResponse(boolean isSuccess, in byte[] response) = 0;
}
