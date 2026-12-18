/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.nearby.connection;

import com.google.android.gms.common.api.CommonStatusCodes;

public final class ConnectionsStatusCodes extends CommonStatusCodes {
    public static final int STATUS_OK = 0;
    public static final int STATUS_ERROR = 13;
    public static final int STATUS_NETWORK_NOT_CONNECTED = 8000;
    public static final int STATUS_ALREADY_ADVERTISING = 8001;
    public static final int STATUS_ALREADY_DISCOVERING = 8002;
    public static final int STATUS_ALREADY_CONNECTED_TO_ENDPOINT = 8003;
    public static final int STATUS_CONNECTION_REJECTED = 8004;
    public static final int STATUS_NOT_CONNECTED_TO_ENDPOINT = 8005;
    public static final int STATUS_BLUETOOTH_ERROR = 8007;
    public static final int STATUS_ALREADY_HAVE_ACTIVE_STRATEGY = 8008;
    public static final int STATUS_OUT_OF_ORDER_API_CALL = 8009;
    public static final int STATUS_UNSUPPORTED_PAYLOAD_TYPE_FOR_STRATEGY = 8010;
    public static final int STATUS_ENDPOINT_UNKNOWN = 8011;
    public static final int STATUS_ENDPOINT_IO_ERROR = 8012;
    public static final int STATUS_PAYLOAD_IO_ERROR = 8013;
    public static final int STATUS_PAYLOAD_UNKNOWN = 8014;
    public static final int MISSING_PERMISSION_ACCESS_COARSE_LOCATION = 8030;
    public static final int MISSING_PERMISSION_BLUETOOTH = 8031;
    public static final int MISSING_PERMISSION_BLUETOOTH_ADMIN = 8032;
    public static final int MISSING_PERMISSION_ACCESS_WIFI_STATE = 8033;
    public static final int MISSING_PERMISSION_CHANGE_WIFI_STATE = 8034;
    public static final int MISSING_PERMISSION_ACCESS_FINE_LOCATION = 8036;
    public static final int MISSING_PERMISSION_NEARBY_WIFI_DEVICES = 8039;
    public static final int API_CONNECTION_FAILED_ALREADY_IN_USE = 8050;

    private ConnectionsStatusCodes() {
    }

    public static String getStatusCodeString(int statusCode) {
        switch (statusCode) {
            case STATUS_NETWORK_NOT_CONNECTED:
                return "STATUS_NETWORK_NOT_CONNECTED";
            case STATUS_ALREADY_ADVERTISING:
                return "STATUS_ALREADY_ADVERTISING";
            case STATUS_ALREADY_DISCOVERING:
                return "STATUS_ALREADY_DISCOVERING";
            case STATUS_ALREADY_CONNECTED_TO_ENDPOINT:
                return "STATUS_ALREADY_CONNECTED_TO_ENDPOINT";
            case STATUS_CONNECTION_REJECTED:
                return "STATUS_CONNECTION_REJECTED";
            case STATUS_NOT_CONNECTED_TO_ENDPOINT:
                return "STATUS_NOT_CONNECTED_TO_ENDPOINT";
            case STATUS_BLUETOOTH_ERROR:
                return "STATUS_BLUETOOTH_ERROR";
            case STATUS_ALREADY_HAVE_ACTIVE_STRATEGY:
                return "STATUS_ALREADY_HAVE_ACTIVE_STRATEGY";
            case STATUS_OUT_OF_ORDER_API_CALL:
                return "STATUS_OUT_OF_ORDER_API_CALL";
            case STATUS_UNSUPPORTED_PAYLOAD_TYPE_FOR_STRATEGY:
                return "STATUS_UNSUPPORTED_PAYLOAD_TYPE_FOR_STRATEGY";
            case STATUS_ENDPOINT_UNKNOWN:
                return "STATUS_ENDPOINT_UNKNOWN";
            case STATUS_ENDPOINT_IO_ERROR:
                return "STATUS_ENDPOINT_IO_ERROR";
            case STATUS_PAYLOAD_IO_ERROR:
                return "STATUS_PAYLOAD_IO_ERROR";
            case STATUS_PAYLOAD_UNKNOWN:
                return "STATUS_PAYLOAD_UNKNOWN";
            default:
                return CommonStatusCodes.getStatusCodeString(statusCode);
        }
    }
}
