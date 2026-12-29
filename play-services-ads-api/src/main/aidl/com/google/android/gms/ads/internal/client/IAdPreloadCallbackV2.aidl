/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.ads.internal.client;

import com.google.android.gms.ads.internal.AdErrorParcel;
import com.google.android.gms.ads.internal.client.IResponseInfo;

/** Wraps PreloadCallbackV2, passed to IAdPreloader.start */
interface IAdPreloadCallbackV2 {
    void onAdPreloaded(String preloadId, IResponseInfo responseInfo) = 0;
    void onAdsExhausted(String preloadId) = 1;
    void onAdFailedToPreload(String preloadId, in AdErrorParcel error) = 2;
}
