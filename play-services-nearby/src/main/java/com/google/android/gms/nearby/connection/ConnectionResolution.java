/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import androidx.annotation.NonNull;

import com.google.android.gms.common.api.Status;

public final class ConnectionResolution {
    private final Status status;

    public ConnectionResolution(@NonNull Status status) {
        this.status = status;
    }

    @NonNull
    public Status getStatus() {
        return status;
    }
}
