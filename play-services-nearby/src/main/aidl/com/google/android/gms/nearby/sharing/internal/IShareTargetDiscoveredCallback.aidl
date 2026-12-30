/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing.internal;

import com.google.android.gms.nearby.sharing.ShareTarget;

interface IShareTargetDiscoveredCallback {
    void onShareTargetDiscovered(in ShareTarget target);
    void onShareTargetUpdated(in ShareTarget target);
    void onShareTargetLost(in ShareTarget target);
}
