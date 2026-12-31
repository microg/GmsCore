/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.asterism.internal;

import com.google.android.gms.asterism.GetAsterismConsentRequest;
import com.google.android.gms.asterism.SetAsterismConsentRequest;
import com.google.android.gms.asterism.internal.IAsterismCallbacks;

interface IAsterismApiService {
    void getAsterismConsent(
        IAsterismCallbacks callbacks,
        in GetAsterismConsentRequest request
    ) = 0;

    void setAsterismConsent(
        IAsterismCallbacks callbacks,
        in SetAsterismConsentRequest request
    ) = 1;

    void getIsPnvrConstellationDevice(
        IAsterismCallbacks callbacks
    ) = 2;
}
