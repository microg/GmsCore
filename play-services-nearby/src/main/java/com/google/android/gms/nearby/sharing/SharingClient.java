/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing;

import android.content.Intent;

import androidx.annotation.NonNull;

import com.google.android.gms.common.api.Api;
import com.google.android.gms.common.api.HasApiKey;
import com.google.android.gms.tasks.Task;

import org.microg.gms.common.PublicApi;

@PublicApi
public interface SharingClient extends HasApiKey<Api.ApiOptions.NoOptions> {
    int SEND_SURFACE_BACKGROUND = 0;
    int SEND_SURFACE_FOREGROUND = 1;
    int RECEIVE_SURFACE_BACKGROUND = 0;
    int RECEIVE_SURFACE_FOREGROUND = 1;

    Task<Boolean> isEnabled();

    Task<Void> setEnabled(boolean enabled);

    Task<Integer> getVisibility();

    Task<Void> setVisibility(int visibility);

    Task<String> getDeviceName();

    Task<Void> setDeviceName(@NonNull String deviceName);

    Task<Void> registerSendSurface(
            @NonNull TransferUpdateCallback transferCallback,
            @NonNull ShareTargetDiscoveredCallback discoveryCallback,
            int state
    );

    Task<Void> unregisterSendSurface(@NonNull TransferUpdateCallback transferCallback);

    Task<Void> registerReceiveSurface(@NonNull TransferUpdateCallback transferCallback, int state);

    Task<Void> unregisterReceiveSurface(@NonNull TransferUpdateCallback transferCallback);

    Task<Void> send(@NonNull ShareTarget target, @NonNull Intent shareIntent);

    Task<Void> accept(@NonNull ShareTarget target);

    Task<Void> reject(@NonNull ShareTarget target);

    Task<Void> cancel(@NonNull ShareTarget target);

    Task<Void> open(@NonNull ShareTarget target);

    Task<Void> setQrCodeUrl(@NonNull String qrCodeUrl);

    Task<String> getQrCodeUrl();
}
