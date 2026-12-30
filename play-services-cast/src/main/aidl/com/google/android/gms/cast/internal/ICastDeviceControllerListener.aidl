/*
 * SPDX-FileCopyrightText: 2015 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.internal;

import com.google.android.gms.cast.ApplicationMetadata;
import com.google.android.gms.cast.ApplicationStatus;
import com.google.android.gms.cast.CastDeviceStatus;

interface ICastDeviceControllerListener {
    oneway void onDisconnected(int statusCode) = 0;
    oneway void onApplicationConnectionSuccess(in ApplicationMetadata applicationMetadata, String applicationStatus, String sessionId, boolean wasLaunched) = 1;
    oneway void onApplicationConnectionFailure(int statusCode) = 2;
    oneway void onStatusReceived(String status, double volume, boolean isMute) = 3;
    oneway void onTextMessageReceived(String namespace, String message) = 4;
    oneway void onBinaryMessageReceived(String namespace, in byte[] data) = 5;
    oneway void onApplicationDisconnectFailed(int statusCode) = 6;
    oneway void onStopApplicationFailed(int statusCode) = 7;
    oneway void onApplicationDisconnected(int statusCode) = 8;
    oneway void onSendMessageFailure(String namespace, long requestId, int statusCode) = 9;
    oneway void onSendMessageSuccess(String namespace, long requestId) = 10;
    oneway void onApplicationStatusChanged(in ApplicationStatus applicationStatus) = 11;
    oneway void onDeviceStatusChanged(in CastDeviceStatus deviceStatus) = 12;
    oneway void onConnectedWithResult(int statusCode) = 13;
    oneway void onConnectionSuspended(int cause) = 14;
}
