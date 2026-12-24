/*
 * SPDX-FileCopyrightText: 2025 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.auth.blockstore.internal;

import com.google.android.gms.common.api.Status;
import com.google.android.gms.auth.blockstore.RetrieveBytesResponse;

interface IRetrieveBytesCallback {
    oneway void onBytesResult(in Status status, in byte[] data);
    oneway void onResponseResult(in Status status, in RetrieveBytesResponse response);
}