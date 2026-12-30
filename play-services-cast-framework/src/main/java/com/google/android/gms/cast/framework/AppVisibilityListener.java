/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework;

import org.microg.gms.common.PublicApi;

@PublicApi
public interface AppVisibilityListener {
    void onAppEnteredForeground();
    void onAppEnteredBackground();
}
