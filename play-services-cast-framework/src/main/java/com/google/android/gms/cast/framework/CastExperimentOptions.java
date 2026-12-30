/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.framework;

import org.microg.safeparcel.AutoSafeParcelable;

public class CastExperimentOptions extends AutoSafeParcelable {
    @Field(2)
    public boolean enabled;

    public CastExperimentOptions() {
    }

    public CastExperimentOptions(boolean enabled) {
        this.enabled = enabled;
    }

    public static final Creator<CastExperimentOptions> CREATOR = new AutoCreator<>(CastExperimentOptions.class);
}
