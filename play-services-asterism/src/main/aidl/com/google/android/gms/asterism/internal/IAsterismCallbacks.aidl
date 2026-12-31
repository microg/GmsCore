/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.asterism.internal;

import com.google.android.gms.asterism.GetAsterismConsentResponse;
import com.google.android.gms.asterism.SetAsterismConsentResponse;
import com.google.android.gms.common.api.Status;

interface IAsterismCallbacks {
    void onConsentFetched(in Status status, in GetAsterismConsentResponse response) = 0;
    void onConsentRegistered(in Status status, in SetAsterismConsentResponse response) = 1;
    void onIsPnvrConstellationDevice(in Status status, boolean isPnvrDevice) = 2;
}
