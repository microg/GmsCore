/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.sharing;

import com.google.android.gms.common.api.CommonStatusCodes;

public class SharingStatusCodes extends CommonStatusCodes {
    public static final int STATUS_NETWORK_ERROR = 35500;
    public static final int STATUS_UNKNOWN_DISCOVERY_MODE = 35501;
    public static final int STATUS_ALREADY_REGISTERED = 35502;
    public static final int STATUS_MISSING_SETTING_DATA = 35503;
    public static final int STATUS_MULTIPLE_SEND_SURFACES_NOT_ALLOWED = 35504;
    public static final int STATUS_MISSING_PAYLOAD = 35505;
    public static final int STATUS_MISSING_FAST_INITIALIZATION_NOTIFICATION = 35506;
    public static final int STATUS_INVALID_ARGUMENT = 35507;
    public static final int STATUS_RESOURCE_EXHAUSTED = 35508;

    public static String getStatusCodeString(int statusCode) {
        switch (statusCode) {
            case STATUS_NETWORK_ERROR:
                return "STATUS_NETWORK_ERROR";
            case STATUS_UNKNOWN_DISCOVERY_MODE:
                return "STATUS_UNKNOWN_DISCOVERY_MODE";
            case STATUS_ALREADY_REGISTERED:
                return "STATUS_ALREADY_REGISTERED";
            case STATUS_MISSING_SETTING_DATA:
                return "STATUS_MISSING_SETTING_DATA";
            case STATUS_MULTIPLE_SEND_SURFACES_NOT_ALLOWED:
                return "STATUS_MULTIPLE_SEND_SURFACES_NOT_ALLOWED";
            case STATUS_MISSING_PAYLOAD:
                return "STATUS_MISSING_PAYLOAD";
            case STATUS_MISSING_FAST_INITIALIZATION_NOTIFICATION:
                return "STATUS_MISSING_FAST_INITIALIZATION_NOTIFICATION";
            case STATUS_INVALID_ARGUMENT:
                return "STATUS_INVALID_ARGUMENT";
            case STATUS_RESOURCE_EXHAUSTED:
                return "STATUS_RESOURCE_EXHAUSTED";
            default:
                return CommonStatusCodes.getStatusCodeString(statusCode);
        }
    }
}
