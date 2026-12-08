package com.google.android.gms.wearable.internal;

interface IRpcResponseCallback {
    oneway void onResponse(boolean success, in byte[] responseData) = 0;
}
