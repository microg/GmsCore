/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing.internal;

import android.content.Intent;
import com.google.android.gms.common.api.internal.IStatusCallback;
import com.google.android.gms.nearby.sharing.ShareTarget;
import com.google.android.gms.nearby.sharing.internal.IBooleanStatusCallback;
import com.google.android.gms.nearby.sharing.internal.IIntStatusCallback;
import com.google.android.gms.nearby.sharing.internal.IShareTargetDiscoveredCallback;
import com.google.android.gms.nearby.sharing.internal.IStringStatusCallback;
import com.google.android.gms.nearby.sharing.internal.ITransferUpdateCallback;

interface INearbySharingService {
    void isEnabled(IBooleanStatusCallback callback);
    void setEnabled(boolean enabled, IStatusCallback callback);
    void getVisibility(IIntStatusCallback callback);
    void setVisibility(int visibility, IStatusCallback callback);
    void getDeviceName(IStringStatusCallback callback);
    void setDeviceName(String deviceName, IStatusCallback callback);
    void registerSendSurface(
        ITransferUpdateCallback transferCallback,
        IShareTargetDiscoveredCallback discoveryCallback,
        int state,
        IStatusCallback callback
    );
    void unregisterSendSurface(ITransferUpdateCallback transferCallback, IStatusCallback callback);
    void registerReceiveSurface(
        ITransferUpdateCallback transferCallback,
        int state,
        IStatusCallback callback
    );
    void unregisterReceiveSurface(ITransferUpdateCallback transferCallback, IStatusCallback callback);
    void send(in ShareTarget target, in Intent shareIntent, IStatusCallback callback);
    void accept(in ShareTarget target, IStatusCallback callback);
    void reject(in ShareTarget target, IStatusCallback callback);
    void cancel(in ShareTarget target, IStatusCallback callback);
    void open(in ShareTarget target, IStatusCallback callback);
    void setQrCodeUrl(String qrCodeUrl, IStatusCallback callback);
    void getQrCodeUrl(IStringStatusCallback callback);
}
