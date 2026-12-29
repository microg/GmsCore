/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.fitness.internal;

import com.google.android.gms.fitness.result.DataSourceChangesResult;

interface IDataSourceChangesCallback {
    void onResult(in DataSourceChangesResult result) = 0;
}
