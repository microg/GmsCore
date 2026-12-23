/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.ads.internal.client;

import com.google.android.gms.ads.internal.client.PreloadConfigurationParcel;

/** Wraps PreloadCallback, passed to IAdPreloader.startPreloading */
interface IAdPreloadCallback {
    void onAdsAvailable(in PreloadConfigurationParcel configuration) = 0;
    void onAdsExhausted(in PreloadConfigurationParcel configuration) = 1;
}
