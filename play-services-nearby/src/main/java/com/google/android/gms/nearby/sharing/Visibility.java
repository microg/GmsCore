/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing;

import org.microg.gms.common.PublicApi;

@PublicApi
public final class Visibility {
    public static final int VISIBILITY_HIDDEN = 0;
    public static final int VISIBILITY_ALL_CONTACTS = 1;
    public static final int VISIBILITY_SELECTED_CONTACTS = 2;
    public static final int VISIBILITY_EVERYONE = 3;
    public static final int VISIBILITY_YOUR_DEVICES = 4;

    private Visibility() {
    }
}
