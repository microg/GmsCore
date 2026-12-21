/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing;

import androidx.annotation.IntDef;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Retention(RetentionPolicy.SOURCE)
@IntDef({
        Visibility.VISIBILITY_UNKNOWN,
        Visibility.VISIBILITY_NO_ONE,
        Visibility.VISIBILITY_ALL_CONTACTS,
        Visibility.VISIBILITY_EVERYONE,
        Visibility.VISIBILITY_SELECTED_CONTACTS
})
public @interface Visibility {
    int VISIBILITY_UNKNOWN = 0;
    int VISIBILITY_NO_ONE = 1;
    int VISIBILITY_ALL_CONTACTS = 2;
    int VISIBILITY_EVERYONE = 3;
    int VISIBILITY_SELECTED_CONTACTS = 4;
}
