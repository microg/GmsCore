/*
 * SPDX-FileCopyrightText: 2015 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.cast.internal;

import com.google.android.gms.cast.LaunchOptions;
import com.google.android.gms.cast.JoinOptions;
import com.google.android.gms.cast.internal.ICastDeviceControllerListener;

interface ICastDeviceController {
    oneway void disconnect() = 0;
    oneway void leaveApplication() = 3;
    oneway void stopApplication(String sessionId) = 4;
    oneway void requestStatus() = 5;
    oneway void setVolume(double volume, double expectedVolume, boolean expectedMute) = 6;
    oneway void setMute(boolean mute, double expectedVolume, boolean expectedMute) = 7;
    oneway void sendMessage(String namespace, String message, long requestId) = 8;
    oneway void registerNamespace(String namespace) = 10;
    oneway void unregisterNamespace(String namespace) = 11;
    oneway void launchApplication(String applicationId, in LaunchOptions launchOptions) = 12;
    oneway void joinApplication(String applicationId, String sessionId, in JoinOptions joinOptions) = 13;
    oneway void connect() = 16;
    oneway void registerListener(ICastDeviceControllerListener listener) = 17;
    oneway void unregisterListener() = 18;
}
