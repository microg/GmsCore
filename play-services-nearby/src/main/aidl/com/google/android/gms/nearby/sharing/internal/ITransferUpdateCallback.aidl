/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing.internal;

import com.google.android.gms.nearby.sharing.ShareTarget;
import com.google.android.gms.nearby.sharing.TransferMetadata;

oneway interface ITransferUpdateCallback {
    void onTransferUpdate(in ShareTarget shareTarget, in TransferMetadata transferMetadata);
}
