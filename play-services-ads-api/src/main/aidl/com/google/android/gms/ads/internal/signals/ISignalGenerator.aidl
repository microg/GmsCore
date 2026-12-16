/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.gms.ads.internal.signals;

import android.net.Uri;
import com.google.android.gms.dynamic.IObjectWrapper;
import com.google.android.gms.ads.internal.query.IUpdateUrlsCallback;
import com.google.android.gms.ads.internal.signals.ISignalCallback;
import com.google.android.gms.ads.internal.signals.ReportingInfoParcel;
import com.google.android.gms.ads.internal.signals.SignalConfigurationParcel;

interface ISignalGenerator {
    void generateSignals(IObjectWrapper context, in SignalConfigurationParcel configuration, ISignalCallback callback) = 0;
    void reportTouchEvent(IObjectWrapper motionEvent) = 1;
    //IObjectWrapper unused2(IObjectWrapper arg1, IObjectWrapper arg2) = 2;
    //IObjectWrapper unused3(IObjectWrapper arg1) = 3;
    void updateImpressionUrls(in List<Uri> urls, IObjectWrapper adView, IUpdateUrlsCallback callback) = 4;
    void updateClickUrl(in List<Uri> urls, IObjectWrapper adView, IUpdateUrlsCallback callback) = 5;
    void setReportingInfo(in ReportingInfoParcel reportingInfo) = 6;
    void registerWebView(IObjectWrapper webView) = 7;
    void recordImpression(in List<Uri> urls, IObjectWrapper adView, IUpdateUrlsCallback callback) = 8;
    void recordClick(in List<Uri> urls, IObjectWrapper adView, IUpdateUrlsCallback callback) = 9;
    IObjectWrapper registerCustomTabsSession(IObjectWrapper context, IObjectWrapper client, String origin, IObjectWrapper callback) = 10;
}
