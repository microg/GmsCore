/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing.internal;

import com.google.android.gms.common.api.Status;

interface IBooleanStatusCallback {
    void onResult(in Status status, boolean value);
}
