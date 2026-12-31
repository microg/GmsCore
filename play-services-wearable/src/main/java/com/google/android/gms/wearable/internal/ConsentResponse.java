/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package com.google.android.gms.wearable.internal;

import org.microg.safeparcel.AutoSafeParcelable;
import org.microg.safeparcel.SafeParceled;

/** Wearable OEM ConsentResponse fields; absent optional records/node/time remain absent. */
public class ConsentResponse extends AutoSafeParcelable {
    @SafeParceled(1) public int statusCode;
    @SafeParceled(2) public boolean hasTosConsent;
    @SafeParceled(3) public boolean hasLoggingConsent;
    @SafeParceled(4) public boolean hasCloudSyncConsent;
    @SafeParceled(5) public boolean hasLocationConsent;
    public ConsentResponse() { }
    public ConsentResponse(int statusCode, boolean accepted) {
        this.statusCode = statusCode;
        this.hasTosConsent = accepted;
    }
    public static final Creator<ConsentResponse> CREATOR = new AutoCreator<ConsentResponse>(ConsentResponse.class);
}
