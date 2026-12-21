/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.vending.licensing;

interface IBackgroundLicensingService {
    void reportAutoVerifiedLicense(String packageName, in Bundle extras) = 2;
}
