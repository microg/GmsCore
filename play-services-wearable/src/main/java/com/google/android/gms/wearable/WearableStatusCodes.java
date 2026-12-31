/*
 * Copyright (C) 2013-2017 microG Project Team
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.android.gms.wearable;

import com.google.android.gms.common.api.CommonStatusCodes;

import org.microg.gms.common.PublicApi;

/**
 * Error codes for wearable API failures.
 */
@PublicApi
public final class WearableStatusCodes extends CommonStatusCodes {
    public static final int TARGET_NODE_NOT_CONNECTED = 4000;
    public static final int DUPLICATE_LISTENER = 4001;
    public static final int UNKNOWN_LISTENER = 4002;
    public static final int DATA_ITEM_TOO_LARGE = 4003;
    public static final int INVALID_TARGET_NODE = 4004;
    public static final int ASSET_UNAVAILABLE = 4005;
    public static final int DUPLICATE_CAPABILITY = 4006;
    public static final int UNKNOWN_CAPABILITY = 4007;
    public static final int WIFI_CREDENTIAL_SYNC_NO_CREDENTIAL_FETCHED = 4008;
    public static final int UNSUPPORTED_BY_TARGET_NODE = 4009;
    public static final int ACCOUNT_KEY_CREATION_FAILED = 4010;
    public static final int MODEL_ID_UNAVAILABLE = 4011;
    public static final int MIGRATION_NOT_CANCELLABLE = 4012;
    public static final int NO_MIGRATION_FOUND_TO_CANCEL = 4013;
    public static final int FEATURE_DISABLED = 4014;

    private WearableStatusCodes() {
    }

    public static String getStatusCodeString(int statusCode) {
        switch (statusCode) {
            case TARGET_NODE_NOT_CONNECTED:
                return "TARGET_NODE_NOT_CONNECTED";
            case DUPLICATE_LISTENER:
                return "DUPLICATE_LISTENER";
            case UNKNOWN_LISTENER:
                return "UNKNOWN_LISTENER";
            case DATA_ITEM_TOO_LARGE:
                return "DATA_ITEM_TOO_LARGE";
            case INVALID_TARGET_NODE:
                return "INVALID_TARGET_NODE";
            case ASSET_UNAVAILABLE:
                return "ASSET_UNAVAILABLE";
            case DUPLICATE_CAPABILITY:
                return "DUPLICATE_CAPABILITY";
            case UNKNOWN_CAPABILITY:
                return "UNKNOWN_CAPABILITY";
            case WIFI_CREDENTIAL_SYNC_NO_CREDENTIAL_FETCHED:
                return "WIFI_CREDENTIAL_SYNC_NO_CREDENTIAL_FETCHED";
            case UNSUPPORTED_BY_TARGET_NODE:
                return "UNSUPPORTED_BY_TARGET_NODE";
            case ACCOUNT_KEY_CREATION_FAILED:
                return "ACCOUNT_KEY_CREATION_FAILED";
            case MODEL_ID_UNAVAILABLE:
                return "MODEL_ID_UNAVAILABLE";
            case MIGRATION_NOT_CANCELLABLE:
                return "MIGRATION_NOT_CANCELLABLE";
            case NO_MIGRATION_FOUND_TO_CANCEL:
                return "NO_MIGRATION_FOUND_TO_CANCEL";
            case FEATURE_DISABLED:
                return "FEATURE_DISABLED";
            default:
                return CommonStatusCodes.getStatusCodeString(statusCode);
        }
    }
}
