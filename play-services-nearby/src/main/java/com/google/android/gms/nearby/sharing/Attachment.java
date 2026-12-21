/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing;

import org.microg.safeparcel.AutoSafeParcelable;

public abstract class Attachment extends AutoSafeParcelable {
    public @interface Family {
        int UNKNOWN = 0;
        int FILE = 1;
        int TEXT = 2;
        int WIFI_CREDENTIALS = 3;
    }

    public abstract long getId();

    public abstract long getSize();

    public abstract int getType();

    @Family
    public abstract int getFamily();
}
