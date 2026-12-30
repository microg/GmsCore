/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework;

import androidx.annotation.NonNull;

import org.microg.gms.common.PublicApi;

@PublicApi
public interface SessionManagerListener<T extends Session> {
    void onSessionStarting(@NonNull T session);
    void onSessionStarted(@NonNull T session, @NonNull String sessionId);
    void onSessionStartFailed(@NonNull T session, int error);
    void onSessionEnding(@NonNull T session);
    void onSessionEnded(@NonNull T session, int error);
    void onSessionResuming(@NonNull T session, @NonNull String sessionId);
    void onSessionResumed(@NonNull T session, boolean wasSuspended);
    void onSessionResumeFailed(@NonNull T session, int error);
    void onSessionSuspended(@NonNull T session, int reason);
}
