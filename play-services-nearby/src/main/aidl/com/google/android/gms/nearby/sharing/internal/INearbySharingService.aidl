/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing.internal;

import com.google.android.gms.common.api.internal.IStatusCallback;
import com.google.android.gms.nearby.sharing.DiscoveryOptions;
import com.google.android.gms.nearby.sharing.FileAttachment;
import com.google.android.gms.nearby.sharing.ShareTarget;
import com.google.android.gms.nearby.sharing.TextAttachment;
import com.google.android.gms.nearby.sharing.WifiCredentialsAttachment;
import com.google.android.gms.nearby.sharing.internal.IIntegerCallback;
import com.google.android.gms.nearby.sharing.internal.IIsEnabledCallback;
import com.google.android.gms.nearby.sharing.internal.IShareTargetDiscoveredCallback;
import com.google.android.gms.nearby.sharing.internal.IStringCallback;
import com.google.android.gms.nearby.sharing.internal.ITransferUpdateCallback;

interface INearbySharingService {
    void isEnabled(in IIsEnabledCallback callback);
    void setEnabled(boolean enabled, in IStatusCallback callback);
    void getDeviceName(in IStringCallback callback);
    void setDeviceName(String deviceName, in IStatusCallback callback);
    void getVisibility(in IIntegerCallback callback);
    void setVisibility(int visibility, in IStatusCallback callback);
    void registerSendSurface(
        in ITransferUpdateCallback transferCallback,
        in IShareTargetDiscoveredCallback discoveryCallback,
        int state,
        in DiscoveryOptions options,
        in IStatusCallback callback
    );
    void unregisterSendSurface(in ITransferUpdateCallback transferCallback, in IStatusCallback callback);
    void registerReceiveSurface(in ITransferUpdateCallback transferCallback, int state, in IStatusCallback callback);
    void unregisterReceiveSurface(in ITransferUpdateCallback transferCallback, in IStatusCallback callback);
    void sendPayload(
        in ShareTarget shareTarget,
        in List<FileAttachment> files,
        in List<TextAttachment> texts,
        in List<WifiCredentialsAttachment> wifiCredentials,
        in IStatusCallback callback
    );
    void accept(in ShareTarget shareTarget, in IStatusCallback callback);
    void reject(in ShareTarget shareTarget, in IStatusCallback callback);
    void cancel(in ShareTarget shareTarget, in IStatusCallback callback);
    void getQrCodeUrl(in IStringCallback callback);
    void setScannedQrCodeUrl(String qrUrl, in IStatusCallback callback);
}
