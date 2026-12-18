/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing;

import androidx.annotation.IntDef;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Retention(RetentionPolicy.SOURCE)
@IntDef({DeviceType.UNKNOWN, DeviceType.PHONE, DeviceType.TABLET, DeviceType.LAPTOP})
public @interface DeviceType {
    int UNKNOWN = 0;
    int PHONE = 1;
    int TABLET = 2;
    int LAPTOP = 3;
}
