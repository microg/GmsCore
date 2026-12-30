/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.cast;

import com.google.android.gms.cast.ApplicationMetadata;
import com.google.android.gms.cast.ApplicationStatus;
import com.google.android.gms.cast.CastDeviceStatus;
import com.google.android.gms.cast.JoinOptions;
import com.google.android.gms.cast.LaunchOptions;

public interface CastReceiverBackend {

    interface Callback {
        void onConnected(int statusCode);
        void onDisconnected(int statusCode);
        void onApplicationConnectionSuccess(ApplicationMetadata metadata, String applicationStatus, String sessionId, boolean wasLaunched);
        void onApplicationConnectionFailure(int statusCode);
        void onApplicationDisconnected(int statusCode);
        void onApplicationStatusChanged(ApplicationStatus status);
        void onDeviceStatusChanged(CastDeviceStatus status);
        void onTextMessageReceived(String namespace, String message);
        void onBinaryMessageReceived(String namespace, byte[] payload);
        void onSendMessageSuccess(String namespace, long requestId);
        void onSendMessageFailure(String namespace, long requestId, int statusCode);
    }

    void connect();
    void disconnect();
    void launchApplication(String applicationId, LaunchOptions launchOptions);
    void joinApplication(String applicationId, String sessionId, JoinOptions joinOptions);
    void leaveApplication();
    void stopApplication(String sessionId);
    void requestStatus();
    void setVolume(double volume);
    void setMute(boolean muted);
    void sendMessage(String namespace, String message, long requestId);
    void registerNamespace(String namespace);
    void unregisterNamespace(String namespace);
}
