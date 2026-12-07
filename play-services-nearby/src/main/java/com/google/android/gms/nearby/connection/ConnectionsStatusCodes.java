/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import org.microg.gms.common.PublicApi;

@PublicApi
public final class ConnectionsStatusCodes {
    public static final int STATUS_OK = 0;
    public static final int STATUS_ERROR = 13;
    public static final int STATUS_ALREADY_ADVERTISING = 8001;
    public static final int STATUS_ALREADY_CONNECTED_TO_ENDPOINT = 8002;
    public static final int STATUS_ALREADY_DISCOVERING = 8003;
    public static final int STATUS_CONNECTION_REJECTED = 8004;
    public static final int STATUS_ENDPOINT_UNKNOWN = 8005;
    public static final int STATUS_OUT_OF_ORDER_API_CALL = 8006;
    public static final int STATUS_RADIO_ERROR = 8007;

    private ConnectionsStatusCodes() {
    }
}
