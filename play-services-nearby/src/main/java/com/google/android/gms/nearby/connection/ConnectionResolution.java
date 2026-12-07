/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import com.google.android.gms.common.api.Status;

import org.microg.gms.common.PublicApi;

@PublicApi
public final class ConnectionResolution {
    private final Status status;

    public ConnectionResolution(Status status) {
        this.status = status;
    }

    public Status getStatus() {
        return status;
    }
}
