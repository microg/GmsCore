/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.gms.ads.internal.signals;

interface ISignalCallback {
    void onFailure(String errorMessage) = 1;
    // query becomes QueryInfo.getQuery(), queryInfoJson holds request_id for QueryInfo.getRequestId(), queryBundle becomes QueryInfo.getQueryBundle()
    void onSuccess(String query, String queryInfoJson, in Bundle queryBundle) = 2;
}
