/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.constellation;

import com.google.android.gms.common.Feature;

public final class ConstellationFeatures {
    public static final Feature ASTERISM_CONSENT = new Feature("asterism_consent", 3L);
    public static final Feature ONE_TIME_VERIFICATION = new Feature("one_time_verification", 1L);
    public static final Feature CARRIER_AUTH = new Feature("carrier_auth", 1L);
    public static final Feature VERIFY_PHONE_NUMBER = new Feature("verify_phone_number", 2L);
    public static final Feature GET_IID_TOKEN = new Feature("get_iid_token", 1L);
    public static final Feature GET_PNV_CAPABILITIES = new Feature("get_pnv_capabilities", 1L);
    public static final Feature TS43 = new Feature("ts43", 1L);
    public static final Feature VERIFY_PHONE_NUMBER_LOCAL_READ = new Feature("verify_phone_number_local_read", 1L);

    public static final Feature[] ALL_FEATURES = new Feature[]{
            ASTERISM_CONSENT,
            ONE_TIME_VERIFICATION,
            CARRIER_AUTH,
            VERIFY_PHONE_NUMBER,
            GET_IID_TOKEN,
            GET_PNV_CAPABILITIES,
            TS43,
            VERIFY_PHONE_NUMBER_LOCAL_READ
    };

    private ConstellationFeatures() {
    }
}
