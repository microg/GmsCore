/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing;

import androidx.annotation.NonNull;

import org.microg.gms.common.PublicApi;

@PublicApi
public interface ShareTargetDiscoveredCallback {
    void onShareTargetDiscovered(@NonNull ShareTarget target);

    void onShareTargetUpdated(@NonNull ShareTarget target);

    void onShareTargetLost(@NonNull ShareTarget target);
}
