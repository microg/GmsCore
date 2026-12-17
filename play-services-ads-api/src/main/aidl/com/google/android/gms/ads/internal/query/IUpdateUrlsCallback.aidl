/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.gms.ads.internal.query;

import android.net.Uri;

interface IUpdateUrlsCallback {
    void onSuccess(in List<Uri> urls) = 0;
    void onFailure(String errorMessage) = 1;
}
