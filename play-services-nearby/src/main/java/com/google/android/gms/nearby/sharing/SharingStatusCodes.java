/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing;

import com.google.android.gms.common.api.CommonStatusCodes;

import org.microg.gms.common.PublicApi;

@PublicApi
public final class SharingStatusCodes extends CommonStatusCodes {
    public static final int SHARING_DISABLED = 35500;
    public static final int SHARING_UNSUPPORTED = 35501;
    public static final int SHARING_PERMISSION_DENIED = 35502;
    public static final int SHARING_TARGET_NOT_FOUND = 35503;
    public static final int SHARING_TRANSFER_FAILED = 35504;
    public static final int SHARING_INVALID_QR_CODE = 35505;

    private SharingStatusCodes() {
    }
}
