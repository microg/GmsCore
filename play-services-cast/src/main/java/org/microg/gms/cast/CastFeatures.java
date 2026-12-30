/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.cast;

import com.google.android.gms.common.Feature;

public final class CastFeatures {
    public static final Feature CLIENT_SIDE_LOGGING = new Feature("client_side_logging", 1L);
    public static final Feature CXLESS_CLIENT_MINIMAL = new Feature("cxless_client_minimal", 1L);
    public static final Feature CXLESS_CAF_CONTROL = new Feature("cxless_caf_control", 1L);
    public static final Feature MODULE_FLAG_CONTROL = new Feature("module_flag_control", 1L);
    public static final Feature DISCOVERY_HINT_SUPPLY = new Feature("discovery_hint_supply", 1L);
    public static final Feature RELAY_CASTING_SET_ACTIVE_ACCOUNT = new Feature("relay_casting_set_active_account", 1L);
    public static final Feature ANALYTICS_PROTO_ENUM_TRANSLATION = new Feature("analytics_proto_enum_translation", 1L);
    public static final Feature INTEGER_TO_INTEGER_MAP = new Feature("integer_to_integer_map", 1L);
    public static final Feature RELAY_CASTING_SET_REMOTE_CASTING_MODE = new Feature("relay_casting_set_remote_casting_mode", 1L);
    public static final Feature GET_RELAY_ACCESS_TOKEN = new Feature("get_relay_access_token", 1L);
    public static final Feature GET_CAST_SETTINGS = new Feature("get_cast_settings", 1L);
    public static final Feature SET_BUNDLE_SETTING = new Feature("set_bundle_setting", 1L);
    public static final Feature GET_CLIENT_UPDATED_INFO = new Feature("get_client_updated_info", 1L);

    public static final Feature[] ALL_FEATURES = new Feature[]{
            CLIENT_SIDE_LOGGING,
            CXLESS_CLIENT_MINIMAL,
            CXLESS_CAF_CONTROL,
            MODULE_FLAG_CONTROL,
            DISCOVERY_HINT_SUPPLY,
            RELAY_CASTING_SET_ACTIVE_ACCOUNT,
            ANALYTICS_PROTO_ENUM_TRANSLATION,
            INTEGER_TO_INTEGER_MAP,
            RELAY_CASTING_SET_REMOTE_CASTING_MODE,
            GET_RELAY_ACCESS_TOKEN,
            GET_CAST_SETTINGS,
            SET_BUNDLE_SETTING,
            GET_CLIENT_UPDATED_INFO
    };

    private CastFeatures() {
    }
}
