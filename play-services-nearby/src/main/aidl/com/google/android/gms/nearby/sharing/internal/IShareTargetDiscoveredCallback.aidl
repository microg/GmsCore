/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing.internal;

import com.google.android.gms.nearby.sharing.ShareTarget;

oneway interface IShareTargetDiscoveredCallback {
    void onShareTargetDiscovered(in ShareTarget shareTarget);
    void onShareTargetLost(in ShareTarget shareTarget);
    void onShareTargetUpdated(in ShareTarget shareTarget);
}
