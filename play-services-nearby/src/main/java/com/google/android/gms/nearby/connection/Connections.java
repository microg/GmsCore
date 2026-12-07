/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

public final class Connections {
    public static final long DURATION_INDEFINITE = 0L;
    public static final int MAX_BYTES_DATA_SIZE = ConnectionsClient.MAX_BYTES_DATA_SIZE;
    public static final int MAX_RELIABLE_MESSAGE_LEN = ConnectionsClient.MAX_BYTES_DATA_SIZE;
    public static final int MAX_UNRELIABLE_MESSAGE_LEN = 1168;

    private Connections() {
    }
}
