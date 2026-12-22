/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import org.microg.gms.common.PublicApi;

@PublicApi
public final class PayloadTransferUpdate {
    public @interface Status {
        int SUCCESS = 1;
        int FAILURE = 2;
        int IN_PROGRESS = 3;
        int CANCELED = 4;
    }

    private final long payloadId;
    private final int status;
    private final long bytesTransferred;
    private final long totalBytes;

    public PayloadTransferUpdate(long payloadId, int status, long bytesTransferred, long totalBytes) {
        this.payloadId = payloadId;
        this.status = status;
        this.bytesTransferred = bytesTransferred;
        this.totalBytes = totalBytes;
    }

    public long getPayloadId() {
        return payloadId;
    }

    public int getStatus() {
        return status;
    }

    public long getBytesTransferred() {
        return bytesTransferred;
    }

    public long getTotalBytes() {
        return totalBytes;
    }
}
