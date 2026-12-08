/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.wearable.internal;

import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;

public class ConsentResponse extends AutoSafeParcelable {
    @SafeParceled(1)
    public int statusCode;
    @SafeParceled(2)
    public boolean hasTosConsent;
    @SafeParceled(3)
    public boolean hasLoggingConsent;
    @SafeParceled(4)
    public boolean hasCloudSyncConsent;
    @SafeParceled(5)
    public boolean hasLocationConsent;
    @SafeParceled(7)
    public String nodeId;
    @SafeParceled(8)
    public Long lastUpdateRequestedTime;

    private ConsentResponse() {
    }

    public ConsentResponse(int statusCode, boolean hasTosConsent, boolean hasLoggingConsent,
                           boolean hasCloudSyncConsent, boolean hasLocationConsent,
                           String nodeId, Long lastUpdateRequestedTime) {
        this.statusCode = statusCode;
        this.hasTosConsent = hasTosConsent;
        this.hasLoggingConsent = hasLoggingConsent;
        this.hasCloudSyncConsent = hasCloudSyncConsent;
        this.hasLocationConsent = hasLocationConsent;
        this.nodeId = nodeId;
        this.lastUpdateRequestedTime = lastUpdateRequestedTime;
    }

    public static final Creator<ConsentResponse> CREATOR =
            new AutoCreator<ConsentResponse>(ConsentResponse.class);
}
