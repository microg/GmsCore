/*
 * SPDX-FileCopyrightText: 2025 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing;

import com.google.android.gms.common.api.Api;

public class NearbySharing {
    public static final Api<Api.ApiOptions.NoOptions> API = new Api<>("NearbySharing.API", null, new Api.ClientKey<>());
}