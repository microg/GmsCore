/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing;

import android.content.Intent;

import androidx.annotation.NonNull;

import com.google.android.gms.common.api.HasApiKey;
import com.google.android.gms.tasks.Task;

import org.microg.gms.common.PublicApi;

import java.util.List;

@PublicApi
public interface SharingClient extends HasApiKey<SharingOptions> {
    int ACTIVITY_SHARE = 0;
    int ACTIVITY_RECEIVE = 1;

    @NonNull
    Task<Boolean> isEnabled();

    @NonNull
    Task<Void> setEnabled(boolean enabled);

    @NonNull
    Task<String> getDeviceName();

    @NonNull
    Task<Void> setDeviceName(@NonNull CharSequence deviceName);

    @NonNull
    Task<Integer> getVisibility();

    @NonNull
    Task<Void> setVisibility(@Visibility int visibility);

    @NonNull
    Task<Void> registerSendSurface(
            @NonNull TransferUpdateCallback transferCallback,
            @NonNull ShareTargetDiscoveredCallback discoveryCallback,
            int state
    );

    @NonNull
    Task<Void> registerSendSurface(
            @NonNull TransferUpdateCallback transferCallback,
            @NonNull ShareTargetDiscoveredCallback discoveryCallback,
            int state,
            @NonNull DiscoveryOptions options
    );

    @NonNull
    Task<Void> unregisterSendSurface(@NonNull TransferUpdateCallback transferCallback);

    @NonNull
    Task<Void> registerReceiveSurface(@NonNull TransferUpdateCallback transferCallback, int state);

    @NonNull
    Task<Void> unregisterReceiveSurface(@NonNull TransferUpdateCallback transferCallback);

    @NonNull
    Task<Void> sendPayload(@NonNull ShareTarget shareTarget, @NonNull List<Attachment> attachments);

    @NonNull
    Task<Void> accept(@NonNull ShareTarget shareTarget);

    @NonNull
    Task<Void> reject(@NonNull ShareTarget shareTarget);

    @NonNull
    Task<Void> cancel(@NonNull ShareTarget shareTarget);

    @NonNull
    Task<Intent> getSendSurfaceIntent();
}
