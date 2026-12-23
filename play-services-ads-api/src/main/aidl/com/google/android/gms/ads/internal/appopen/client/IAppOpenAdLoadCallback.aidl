/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.ads.internal.appopen.client;

import com.google.android.gms.ads.internal.AdErrorParcel;

interface IAppOpenAdLoadCallback {
    void onAdLoaded(IBinder appOpenAd) = 0;
    void onAdFailedToLoad(int errorCode) = 1;
    void onAdFailedToLoadWithAdError(in AdErrorParcel error) = 2;
}
