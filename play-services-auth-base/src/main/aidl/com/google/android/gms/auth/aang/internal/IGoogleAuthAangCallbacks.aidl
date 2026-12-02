/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.auth.aang.internal;

import android.app.PendingIntent;
import com.google.android.gms.auth.aang.AppRestriction;
import com.google.android.gms.auth.aang.ErrorDetails;
import com.google.android.gms.auth.aang.GetAccountsResponse;
import com.google.android.gms.auth.aang.GetTokenResponse;
import com.google.android.gms.common.api.Status;

interface IGoogleAuthAangCallbacks {
    oneway void onGetAccounts(in Status status, in GetAccountsResponse response) = 0;
    oneway void onGetToken(in Status status, in GetTokenResponse response) = 1;
    oneway void onHasCapabilities(in Status status, int result) = 2;
    oneway void onFetchAppRestriction(in Status status, in AppRestriction appRestriction) = 3;
    oneway void onSyncAccountState(in Status status) = 4;
    oneway void onReauthenticateAccount(in Status status, in PendingIntent pendingIntent) = 5;
    oneway void onGetTokenWithErrorDetails(in Status status, in GetTokenResponse response, in ErrorDetails errorDetails) = 6;
    oneway void onAuthorizeAccountForProductFeatureAccess(in Status status, in PendingIntent pendingIntent) = 7;
}
