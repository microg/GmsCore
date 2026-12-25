/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.constellation;

import org.microg.safeparcel.AutoSafeParcelable;

public class IdTokenRequest extends AutoSafeParcelable {
    @Field(1)
    public String policyId;
    @Field(2)
    public String nonce;

    public static final Creator<IdTokenRequest> CREATOR = new AutoCreator<>(IdTokenRequest.class);
}
