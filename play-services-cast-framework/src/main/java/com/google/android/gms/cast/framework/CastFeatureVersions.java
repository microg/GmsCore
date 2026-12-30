/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework;

import org.microg.safeparcel.AutoSafeParcelable;

public class CastFeatureVersions extends AutoSafeParcelable {
    @Field(2)
    public int version;

    public CastFeatureVersions() {
    }

    public CastFeatureVersions(int version) {
        this.version = version;
    }

    public static final Creator<CastFeatureVersions> CREATOR = new AutoCreator<>(CastFeatureVersions.class);
}
